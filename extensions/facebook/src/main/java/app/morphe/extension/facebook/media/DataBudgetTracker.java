/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.TrafficStats;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings.Global;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ToastText;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * Battery-friendly daily data usage tracker (today + last 30 days / full month).
 *
 * <p>Uses Android's kernel-level {@link TrafficStats#getUidRxBytes} and
 * {@link TrafficStats#getUidTxBytes} counters with <b>no background threads, no polling timers,
 * no wake locks, and no extra permissions</b>. Samples only on lightweight lifecycle events (app
 * start, leaving Facebook, throttled pause) and on demand when opening the usage screen or menu.
 * Tracks device boot count to avoid negative deltas or double-counting across reboots, splits
 * mobile-data (metered) vs Wi-Fi (unmetered) deltas, and keeps up to 35 daily buckets in its own
 * SharedPreferences file ({@code hushfacebook_data_saver}).
 */
public final class DataBudgetTracker {
    static final String PREFS = "hushfacebook_data_saver";
    public static final int HISTORY_DAYS = 31;
    private static final int RETAIN_DAYS = 35;

    private static final String KEY_DAY = "day";
    private static final String KEY_DAY_BYTES = "day_bytes";
    private static final String KEY_DAY_SKIPPED = "day_skipped";
    private static final String KEY_DAY_SAVED_RATIO_SUM = "day_saved_pct_sum";
    private static final String KEY_DAY_SAVED_SAMPLES = "day_saved_samples";
    private static final String KEY_WARNED_80 = "warned_80";
    private static final String KEY_WARNED_100 = "warned_100";

    private static final String KEY_LAST_RX = "last_rx";
    private static final String KEY_LAST_TX = "last_tx";
    private static final String KEY_LAST_BOOT = "last_boot";
    private static final String PREFIX_RX = "rx_";
    private static final String PREFIX_TX = "tx_";
    private static final String PREFIX_MOBILE = "mob_";
    private static final String PREFIX_WIFI = "wifi_";
    private static final String PREFIX_SKIPPED = "skip_";

    /** Minimum interval between automatic pause samples to keep disk I/O negligible. */
    private static final long PAUSE_SAMPLE_THROTTLE_MS = 30_000L;

    /** Immutable per-day consumption record. */
    public static final class DayUsage {
        public final String dayKey;
        public final long rxBytes;
        public final long txBytes;
        public final long mobileBytes;
        public final long wifiBytes;
        public final long skippedRenditions;

        public DayUsage(String dayKey, long rxBytes, long txBytes,
                        long mobileBytes, long wifiBytes, long skippedRenditions) {
            this.dayKey = dayKey;
            this.rxBytes = Math.max(0L, rxBytes);
            this.txBytes = Math.max(0L, txBytes);
            this.mobileBytes = Math.max(0L, mobileBytes);
            this.wifiBytes = Math.max(0L, wifiBytes);
            this.skippedRenditions = Math.max(0L, skippedRenditions);
        }

        public long totalBytes() {
            return rxBytes + txBytes;
        }
    }

    private static final Object LOCK = new Object();
    private static boolean watching;
    private static WeakReference<Application> watchedApp = new WeakReference<>(null);
    private static int startedActivities;
    private static long lastRxBytes = -1L;
    private static long lastTxBytes = -1L;
    private static int lastBootCount = -1;
    private static long sessionStartRxBytes = -1L;
    private static long sessionStartTxBytes = -1L;
    private static long dayBytes;
    private static long daySkippedRenditions;
    private static long daySavedPctSum;
    private static long daySavedSamples;
    private static String currentDay = "";
    private static boolean warned80;
    private static boolean warned100;
    private static long lastFlushMs;
    private static long lastSampleMs;
    @Nullable private static Context appContext;
    @Nullable static volatile SharedPreferences testPrefs;

    interface Counters {
        long uidRxBytes();
        long uidTxBytes();
        int bootCount(@Nullable Context context);
        boolean isMetered(@Nullable Context context);
        LocalDate today();
    }

    static volatile Counters counters = new Counters() {
        @Override public long uidRxBytes() {
            try {
                return TrafficStats.getUidRxBytes(Process.myUid());
            } catch (Throwable ignored) {
                return -1L;
            }
        }

        @Override public long uidTxBytes() {
            try {
                return TrafficStats.getUidTxBytes(Process.myUid());
            } catch (Throwable ignored) {
                return -1L;
            }
        }

        @Override public int bootCount(@Nullable Context context) {
            if (context == null) return -1;
            try {
                return Global.getInt(context.getContentResolver(), Global.BOOT_COUNT, -1);
            } catch (Throwable ignored) {
                return -1;
            }
        }

        @Override public boolean isMetered(@Nullable Context context) {
            if (context == null) return true;
            try {
                ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
                return cm == null || cm.isActiveNetworkMetered();
            } catch (Throwable ignored) {
                return true;
            }
        }

        @Override public LocalDate today() {
            return LocalDate.now();
        }
    };

    private DataBudgetTracker() {
    }

    static void startForTests(SharedPreferences prefs) {
        synchronized (LOCK) {
            testPrefs = prefs;
            loadLocked(prefs);
            sampleLocked(false);
            if (sessionStartRxBytes < 0 && lastRxBytes >= 0) sessionStartRxBytes = lastRxBytes;
            if (sessionStartTxBytes < 0 && lastTxBytes >= 0) sessionStartTxBytes = lastTxBytes;
        }
    }

    @Nullable
    private static SharedPreferences prefsLocked() {
        if (testPrefs != null) return testPrefs;
        Context ctx = appContext;
        return ctx != null ? ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE) : null;
    }

    public static synchronized void watch(Context context) {
        try {
            if (context == null) return;
            Context app = context.getApplicationContext();
            appContext = app != null ? app : context;
            synchronized (LOCK) {
                SharedPreferences prefs = prefsLocked();
                if (prefs != null) loadLocked(prefs);
                // Catch up any delta since the last process stop in the same boot session.
                sampleLocked(false);
                if (sessionStartRxBytes < 0 && lastRxBytes >= 0) sessionStartRxBytes = lastRxBytes;
                if (sessionStartTxBytes < 0 && lastTxBytes >= 0) sessionStartTxBytes = lastTxBytes;
            }
            if (!(context instanceof Application)) return;
            Application application = (Application) context;
            if (watchedApp.get() == application || watching) return;
            application.registerActivityLifecycleCallbacks(new Lifecycle());
            watchedApp = new WeakReference<>(application);
            watching = true;
        } catch (Throwable ex) {
            Logger.printException(() -> "DataBudgetTracker: could not start", ex);
        }
    }

    /** Called by {@link DataSaverManifest} whenever a manifest is filtered. */
    public static void recordFilterSaving(int skippedRenditions, int savedPercent) {
        if (skippedRenditions <= 0 && savedPercent <= 0) return;
        synchronized (LOCK) {
            rollDayIfNeededLocked();
            long add = Math.max(0, skippedRenditions);
            daySkippedRenditions += add;
            if (savedPercent > 0) {
                daySavedPctSum += Math.min(99, savedPercent);
                daySavedSamples++;
            }
            SharedPreferences prefs = prefsLocked();
            if (prefs != null && add > 0) {
                long prev = prefs.getLong(PREFIX_SKIPPED + currentDay, 0L);
                prefs.edit().putLong(PREFIX_SKIPPED + currentDay, prev + add).apply();
            }
            maybeFlushLocked(false);
        }
    }

    /** Reads kernel counters once (zero background polling) and updates today's bucket. */
    public static void sample() {
        sampleWithFlush(false);
    }

    private static void sampleWithFlush(boolean forceFlush) {
        boolean toast80 = false;
        boolean toast100 = false;
        DailyDataLimit limit = DailyDataLimit.OFF;
        try {
            if (Utils.settingsReady() && !HushfacebookPause.isPaused()) {
                DailyDataLimit configured = Settings.DAILY_DATA_LIMIT.get();
                if (configured != null) limit = configured;
            }
        } catch (Throwable ignored) {
        }
        synchronized (LOCK) {
            sampleLocked(forceFlush);
            if (limit != DailyDataLimit.OFF) {
                long cap = limit.bytes();
                if (!warned100 && dayBytes >= cap) {
                    warned100 = true;
                    warned80 = true;
                    toast100 = true;
                } else if (!warned80 && dayBytes >= (cap * 8L) / 10L) {
                    warned80 = true;
                    toast80 = true;
                }
                if (toast80 || toast100) maybeFlushLocked(true);
            }
        }
        if (toast100 && limit != DailyDataLimit.OFF) {
            showToast(L10n.f("Daily data budget reached (%1$s). Extreme saver active if enabled.",
                    formatBytes(limit.bytes())));
        } else if (toast80 && limit != DailyDataLimit.OFF) {
            showToast(L10n.f("You've used 80%% of today's %1$s Facebook data budget.",
                    formatBytes(limit.bytes())));
        }
    }

    /** Must hold {@link #LOCK}. Reads kernel rx/tx counters once and updates daily & network buckets. */
    private static void sampleLocked(boolean forceFlush) {
        ensureContextLocked();
        rollDayIfNeededLocked();
        long rx = counters.uidRxBytes();
        long tx = counters.uidTxBytes();
        if (rx < 0 && tx < 0) return;
        int boot = counters.bootCount(appContext);

        long oldRx = lastRxBytes;
        long oldTx = lastTxBytes;
        int oldBoot = lastBootCount;

        boolean rebooted = (lastBootCount >= 0 && boot >= 0 && boot != lastBootCount)
                || (lastRxBytes >= 0 && rx >= 0 && rx < lastRxBytes)
                || (lastTxBytes >= 0 && tx >= 0 && tx < lastTxBytes);

        long rxDelta = 0L;
        long txDelta = 0L;
        if (!rebooted) {
            if (lastRxBytes >= 0 && rx >= lastRxBytes) rxDelta = rx - lastRxBytes;
            if (lastTxBytes >= 0 && tx >= lastTxBytes) txDelta = tx - lastTxBytes;
        }
        if (rx >= 0) {
            if (sessionStartRxBytes < 0 || rebooted) sessionStartRxBytes = rx;
            lastRxBytes = rx;
        }
        if (tx >= 0) {
            if (sessionStartTxBytes < 0 || rebooted) sessionStartTxBytes = tx;
            lastTxBytes = tx;
        }
        if (boot >= 0) lastBootCount = boot;

        boolean baselineChanged = (oldRx < 0 && lastRxBytes >= 0)
                || (oldTx < 0 && lastTxBytes >= 0)
                || (oldBoot < 0 && lastBootCount >= 0);

        if (rxDelta > 0L || txDelta > 0L) {
            dayBytes += rxDelta;
            SharedPreferences prefs = prefsLocked();
            if (prefs != null) {
                boolean metered = counters.isMetered(appContext);
                long totalDelta = rxDelta + txDelta;
                SharedPreferences.Editor editor = prefs.edit();
                if (rxDelta > 0L) {
                    editor.putLong(PREFIX_RX + currentDay, prefs.getLong(PREFIX_RX + currentDay, 0L) + rxDelta);
                }
                if (txDelta > 0L) {
                    editor.putLong(PREFIX_TX + currentDay, prefs.getLong(PREFIX_TX + currentDay, 0L) + txDelta);
                }
                if (metered) {
                    editor.putLong(PREFIX_MOBILE + currentDay, prefs.getLong(PREFIX_MOBILE + currentDay, 0L) + totalDelta);
                } else {
                    editor.putLong(PREFIX_WIFI + currentDay, prefs.getLong(PREFIX_WIFI + currentDay, 0L) + totalDelta);
                }
                editor.putString(KEY_DAY, currentDay);
                editor.putLong(KEY_DAY_BYTES, dayBytes);
                editor.putLong(KEY_LAST_RX, lastRxBytes);
                editor.putLong(KEY_LAST_TX, lastTxBytes);
                editor.putInt(KEY_LAST_BOOT, lastBootCount);
                editor.apply();
            }
        } else if (forceFlush || rebooted || baselineChanged) {
            maybeFlushLocked(true);
        }
        lastSampleMs = System.currentTimeMillis();
        maybeFlushLocked(forceFlush);
    }

    /** True when a daily budget is configured, auto-extreme is enabled, and today's usage hit it. */
    public static boolean isOverBudgetAutoExtreme() {
        try {
            if (!Utils.settingsReady() || HushfacebookPause.isPaused()) return false;
            if (!Settings.DAILY_DATA_AUTO_EXTREME.get()) return false;
            DailyDataLimit limit = Settings.DAILY_DATA_LIMIT.get();
            if (limit == null || limit == DailyDataLimit.OFF) return false;
            synchronized (LOCK) {
                rollDayIfNeededLocked();
                return dayBytes >= limit.bytes();
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Today's received bytes (kept for compatibility with existing callers/budget warnings). */
    public static long todayBytes() {
        sample();
        synchronized (LOCK) {
            return dayBytes;
        }
    }

    /** Today's combined download + upload bytes across mobile data and Wi-Fi. */
    public static long todayTotalBytes() {
        sample();
        synchronized (LOCK) {
            ensureContextLocked();
            SharedPreferences prefs = prefsLocked();
            if (prefs == null) return dayBytes;
            return prefs.getLong(PREFIX_RX + currentDay, 0L) + prefs.getLong(PREFIX_TX + currentDay, 0L);
        }
    }

    public static long sessionBytes() {
        long rx = counters.uidRxBytes();
        synchronized (LOCK) {
            if (rx < 0 || sessionStartRxBytes < 0 || rx < sessionStartRxBytes) return 0;
            return rx - sessionStartRxBytes;
        }
    }

    public static long sessionTotalBytes() {
        long rx = counters.uidRxBytes();
        long tx = counters.uidTxBytes();
        synchronized (LOCK) {
            long r = (rx >= 0 && sessionStartRxBytes >= 0 && rx >= sessionStartRxBytes) ? (rx - sessionStartRxBytes) : 0L;
            long t = (tx >= 0 && sessionStartTxBytes >= 0 && tx >= sessionStartTxBytes) ? (tx - sessionStartTxBytes) : 0L;
            return r + t;
        }
    }

    public static long todaySkippedRenditions() {
        synchronized (LOCK) {
            rollDayIfNeededLocked();
            return daySkippedRenditions;
        }
    }

    public static int todayAverageSavedPercent() {
        synchronized (LOCK) {
            rollDayIfNeededLocked();
            if (daySavedSamples <= 0) return 0;
            return (int) Math.min(99, daySavedPctSum / daySavedSamples);
        }
    }

    /**
     * Returns daily usage records newest-first, starting with today and going back [days - 1] days
     * (capped at {@link #RETAIN_DAYS}). Calls {@link #sample()} once so today is fresh.
     */
    public static List<DayUsage> history(int days) {
        sample();
        int count = Math.max(1, Math.min(RETAIN_DAYS, days));
        List<DayUsage> list = new ArrayList<>(count);
        synchronized (LOCK) {
            ensureContextLocked();
            LocalDate today = safeToday();
            SharedPreferences prefs = prefsLocked();
            for (int i = 0; i < count; i++) {
                String key = today.minusDays(i).toString();
                if (prefs == null) {
                    long rx = (i == 0) ? dayBytes : 0L;
                    long skip = (i == 0) ? daySkippedRenditions : 0L;
                    list.add(new DayUsage(key, rx, 0L, 0L, 0L, skip));
                } else {
                    long rx = prefs.getLong(PREFIX_RX + key, i == 0 ? dayBytes : 0L);
                    long tx = prefs.getLong(PREFIX_TX + key, 0L);
                    long mob = prefs.getLong(PREFIX_MOBILE + key, 0L);
                    long wifi = prefs.getLong(PREFIX_WIFI + key, 0L);
                    long skip = prefs.getLong(PREFIX_SKIPPED + key, i == 0 ? daySkippedRenditions : 0L);
                    list.add(new DayUsage(key, rx, tx, mob, wifi, skip));
                }
            }
        }
        return list;
    }

    public static void resetToday() {
        synchronized (LOCK) {
            currentDay = todayKey();
            dayBytes = 0L;
            daySkippedRenditions = 0L;
            daySavedPctSum = 0L;
            daySavedSamples = 0L;
            warned80 = false;
            warned100 = false;
            long rx = counters.uidRxBytes();
            long tx = counters.uidTxBytes();
            if (rx >= 0) {
                lastRxBytes = rx;
                sessionStartRxBytes = rx;
            }
            if (tx >= 0) {
                lastTxBytes = tx;
                sessionStartTxBytes = tx;
            }
            SharedPreferences prefs = prefsLocked();
            if (prefs != null) {
                prefs.edit()
                        .remove(PREFIX_RX + currentDay)
                        .remove(PREFIX_TX + currentDay)
                        .remove(PREFIX_MOBILE + currentDay)
                        .remove(PREFIX_WIFI + currentDay)
                        .remove(PREFIX_SKIPPED + currentDay)
                        .apply();
            }
            maybeFlushLocked(true);
        }
    }

    /** Clears all stored daily history (up to 35 days) and resets baselines to current counters. */
    public static void resetAllHistory() {
        synchronized (LOCK) {
            currentDay = todayKey();
            dayBytes = 0L;
            daySkippedRenditions = 0L;
            daySavedPctSum = 0L;
            daySavedSamples = 0L;
            warned80 = false;
            warned100 = false;
            long rx = counters.uidRxBytes();
            long tx = counters.uidTxBytes();
            if (rx >= 0) {
                lastRxBytes = rx;
                sessionStartRxBytes = rx;
            }
            if (tx >= 0) {
                lastTxBytes = tx;
                sessionStartTxBytes = tx;
            }
            SharedPreferences prefs = prefsLocked();
            if (prefs != null) {
                lastBootCount = counters.bootCount(appContext);
                prefs.edit().clear()
                        .putString(KEY_DAY, currentDay)
                        .putLong(KEY_LAST_RX, lastRxBytes)
                        .putLong(KEY_LAST_TX, lastTxBytes)
                        .putInt(KEY_LAST_BOOT, lastBootCount)
                        .apply();
            }
        }
    }

    public static String formatBytes(long bytes) {
        long safe = Math.max(0L, bytes);
        if (safe < 999_500L) return Math.round(safe / 1000.0) + " KB";
        if (safe < 999_500_000L) return String.format(Locale.ROOT, "%.1f MB", safe / 1_000_000.0);
        return String.format(Locale.ROOT, "%.2f GB", safe / 1_000_000_000.0);
    }

    private static LocalDate safeToday() {
        try {
            return counters.today();
        } catch (Throwable ignored) {
            return LocalDate.ofEpochDay(System.currentTimeMillis() / 86_400_000L);
        }
    }

    private static String todayKey() {
        return safeToday().toString();
    }

    private static void rollDayIfNeededLocked() {
        String today = todayKey();
        if (!today.equals(currentDay)) {
            currentDay = today;
            dayBytes = 0L;
            daySkippedRenditions = 0L;
            daySavedPctSum = 0L;
            daySavedSamples = 0L;
            warned80 = false;
            warned100 = false;
            pruneOldDaysLocked();
        }
    }

    private static void pruneOldDaysLocked() {
        SharedPreferences prefs = prefsLocked();
        if (prefs == null) return;
        try {
            LocalDate cutoff = safeToday().minusDays(RETAIN_DAYS);
            Map<String, ?> all = prefs.getAll();
            Set<String> remove = new HashSet<>();
            for (String key : all.keySet()) {
                String datePart = extractDatePart(key);
                if (datePart == null) continue;
                try {
                    if (LocalDate.parse(datePart).isBefore(cutoff)) {
                        remove.add(key);
                    }
                } catch (RuntimeException ignored) {
                }
            }
            if (!remove.isEmpty()) {
                SharedPreferences.Editor editor = prefs.edit();
                for (String key : remove) editor.remove(key);
                editor.apply();
            }
        } catch (Throwable ignored) {
        }
    }

    @Nullable
    private static String extractDatePart(String key) {
        if (key.startsWith(PREFIX_RX)) return key.substring(PREFIX_RX.length());
        if (key.startsWith(PREFIX_TX)) return key.substring(PREFIX_TX.length());
        if (key.startsWith(PREFIX_MOBILE)) return key.substring(PREFIX_MOBILE.length());
        if (key.startsWith(PREFIX_WIFI)) return key.substring(PREFIX_WIFI.length());
        if (key.startsWith(PREFIX_SKIPPED)) return key.substring(PREFIX_SKIPPED.length());
        return null;
    }

    private static void ensureContextLocked() {
        if (appContext != null || testPrefs != null) return;
        try {
            Context ctx = Utils.getContext();
            if (ctx != null) {
                Context app = ctx.getApplicationContext();
                appContext = app != null ? app : ctx;
                SharedPreferences prefs = prefsLocked();
                if (prefs != null) loadLocked(prefs);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void loadLocked(SharedPreferences prefs) {
        lastRxBytes = prefs.getLong(KEY_LAST_RX, -1L);
        lastTxBytes = prefs.getLong(KEY_LAST_TX, -1L);
        lastBootCount = prefs.getInt(KEY_LAST_BOOT, -1);
        String today = todayKey();
        currentDay = prefs.getString(KEY_DAY, today);
        if (today.equals(currentDay)) {
            dayBytes = Math.max(prefs.getLong(KEY_DAY_BYTES, 0L), prefs.getLong(PREFIX_RX + today, 0L));
            daySkippedRenditions = Math.max(prefs.getLong(KEY_DAY_SKIPPED, 0L), prefs.getLong(PREFIX_SKIPPED + today, 0L));
            daySavedPctSum = prefs.getLong(KEY_DAY_SAVED_RATIO_SUM, 0L);
            daySavedSamples = prefs.getLong(KEY_DAY_SAVED_SAMPLES, 0L);
            warned80 = prefs.getBoolean(KEY_WARNED_80, false);
            warned100 = prefs.getBoolean(KEY_WARNED_100, false);
        } else {
            currentDay = today;
            dayBytes = 0L;
            daySkippedRenditions = 0L;
            daySavedPctSum = 0L;
            daySavedSamples = 0L;
            warned80 = false;
            warned100 = false;
            pruneOldDaysLocked();
        }
    }

    private static void maybeFlushLocked(boolean force) {
        SharedPreferences prefs = prefsLocked();
        if (prefs == null) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastFlushMs < 15_000L) return;
        lastFlushMs = now;
        try {
            prefs.edit()
                    .putString(KEY_DAY, currentDay)
                    .putLong(KEY_DAY_BYTES, dayBytes)
                    .putLong(KEY_DAY_SKIPPED, daySkippedRenditions)
                    .putLong(KEY_DAY_SAVED_RATIO_SUM, daySavedPctSum)
                    .putLong(KEY_DAY_SAVED_SAMPLES, daySavedSamples)
                    .putBoolean(KEY_WARNED_80, warned80)
                    .putBoolean(KEY_WARNED_100, warned100)
                    .putLong(KEY_LAST_RX, lastRxBytes)
                    .putLong(KEY_LAST_TX, lastTxBytes)
                    .putInt(KEY_LAST_BOOT, lastBootCount)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    private static void showToast(String message) {
        Context ctx = appContext;
        if (ctx == null) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                ToastText.show(ctx, message, Toast.LENGTH_LONG);
            } catch (Throwable ignored) {
            }
        });
    }

    public static void resetForTests() {
        synchronized (LOCK) {
            watching = false;
            watchedApp = new WeakReference<>(null);
            startedActivities = 0;
            lastRxBytes = -1L;
            lastTxBytes = -1L;
            lastBootCount = -1;
            sessionStartRxBytes = -1L;
            sessionStartTxBytes = -1L;
            dayBytes = 0L;
            daySkippedRenditions = 0L;
            daySavedPctSum = 0L;
            daySavedSamples = 0L;
            currentDay = "";
            warned80 = false;
            warned100 = false;
            lastFlushMs = 0L;
            lastSampleMs = 0L;
            appContext = null;
            testPrefs = null;
        }
    }

    private static final class Lifecycle implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) { }
        @Override public void onActivityStarted(@NonNull Activity activity) {
            synchronized (LOCK) {
                startedActivities++;
            }
        }
        @Override public void onActivityResumed(@NonNull Activity activity) { }
        @Override public void onActivityPaused(@NonNull Activity activity) {
            long now = System.currentTimeMillis();
            boolean shouldSample;
            synchronized (LOCK) {
                shouldSample = (now - lastSampleMs) >= PAUSE_SAMPLE_THROTTLE_MS;
            }
            if (shouldSample) sampleWithFlush(false);
        }
        @Override public void onActivityStopped(@NonNull Activity activity) {
            boolean leftForeground;
            synchronized (LOCK) {
                if (startedActivities > 0) startedActivities--;
                leftForeground = startedActivities == 0;
            }
            if (leftForeground) sampleWithFlush(true);
        }
        @Override public void onActivitySaveInstanceState(@NonNull Activity activity, @Nullable Bundle state) { }
        @Override public void onActivityDestroyed(@NonNull Activity activity) { }
    }
}
