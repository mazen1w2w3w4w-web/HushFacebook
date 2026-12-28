/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.TrafficStats;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.time.LocalDate;
import java.util.Locale;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ToastText;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * Tracks daily app data usage (via Android {@link TrafficStats#getUidRxBytes}), daily skipped
 * renditions, and estimated percentage saved. Also triggers optional 80% warning and 100%
 * auto-extreme-saver throttling when a {@link DailyDataLimit} is configured.
 *
 * <p>Stored in its own SharedPreferences file ({@code hushfacebook_data_saver}) so settings
 * backups stay clean and counters survive restarts.
 */
public final class DataBudgetTracker {
    static final String PREFS = "hushfacebook_data_saver";
    private static final String KEY_DAY = "day";
    private static final String KEY_DAY_BYTES = "day_bytes";
    private static final String KEY_DAY_SKIPPED = "day_skipped";
    private static final String KEY_DAY_SAVED_RATIO_SUM = "day_saved_pct_sum";
    private static final String KEY_DAY_SAVED_SAMPLES = "day_saved_samples";
    private static final String KEY_WARNED_80 = "warned_80";
    private static final String KEY_WARNED_100 = "warned_100";

    private static final Object LOCK = new Object();
    private static boolean watching;
    private static WeakReference<Application> watchedApp = new WeakReference<>(null);
    private static long lastRxBytes = -1L;
    private static long sessionStartRxBytes = -1L;
    private static long dayBytes;
    private static long daySkippedRenditions;
    private static long daySavedPctSum;
    private static long daySavedSamples;
    private static String currentDay = "";
    private static boolean warned80;
    private static boolean warned100;
    private static long lastFlushMs;
    @Nullable private static Context appContext;

    interface RxCounter {
        long uidRxBytes();
    }

    static volatile RxCounter rxCounter = () -> {
        try {
            return TrafficStats.getUidRxBytes(Process.myUid());
        } catch (Throwable ignored) {
            return -1L;
        }
    };

    private DataBudgetTracker() {
    }

    public static synchronized void watch(Context context) {
        try {
            if (context == null) return;
            Context app = context.getApplicationContext();
            appContext = app != null ? app : context;
            synchronized (LOCK) {
                loadLocked(appContext);
                long rx = rxCounter.uidRxBytes();
                if (rx >= 0) {
                    if (sessionStartRxBytes < 0) sessionStartRxBytes = rx;
                    if (lastRxBytes < 0) lastRxBytes = rx;
                }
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
            daySkippedRenditions += Math.max(0, skippedRenditions);
            if (savedPercent > 0) {
                daySavedPctSum += Math.min(99, savedPercent);
                daySavedSamples++;
            }
            maybeFlushLocked(false);
        }
    }

    /** Refreshes daily bytes from TrafficStats and checks budget alert thresholds. */
    public static void sample() {
        boolean toast80 = false;
        boolean toast100 = false;
        DailyDataLimit limit;
        try {
            if (!Utils.settingsReady() || HushfacebookPause.isPaused()) return;
            limit = Settings.DAILY_DATA_LIMIT.get();
        } catch (Throwable ignored) {
            return;
        }
        synchronized (LOCK) {
            rollDayIfNeededLocked();
            long rx = rxCounter.uidRxBytes();
            if (rx >= 0) {
                if (sessionStartRxBytes < 0) sessionStartRxBytes = rx;
                if (lastRxBytes >= 0 && rx >= lastRxBytes) {
                    dayBytes += (rx - lastRxBytes);
                }
                lastRxBytes = rx;
            }
            if (limit != null && limit != DailyDataLimit.OFF) {
                long cap = limit.bytes();
                if (!warned100 && dayBytes >= cap) {
                    warned100 = true;
                    warned80 = true;
                    toast100 = true;
                } else if (!warned80 && dayBytes >= (cap * 8L) / 10L) {
                    warned80 = true;
                    toast80 = true;
                }
            }
            maybeFlushLocked(toast80 || toast100);
        }
        if (toast100 && limit != null) {
            showToast(L10n.f("Daily data budget reached (%1$s). Extreme saver active if enabled.",
                    formatBytes(limit.bytes())));
        } else if (toast80 && limit != null) {
            showToast(L10n.f("You've used 80%% of today's %1$s Facebook data budget.",
                    formatBytes(limit.bytes())));
        }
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

    public static long todayBytes() {
        sample();
        synchronized (LOCK) {
            return dayBytes;
        }
    }

    public static long sessionBytes() {
        long rx = rxCounter.uidRxBytes();
        synchronized (LOCK) {
            if (rx < 0 || sessionStartRxBytes < 0 || rx < sessionStartRxBytes) return 0;
            return rx - sessionStartRxBytes;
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

    public static void resetToday() {
        synchronized (LOCK) {
            currentDay = todayKey();
            dayBytes = 0;
            daySkippedRenditions = 0;
            daySavedPctSum = 0;
            daySavedSamples = 0;
            warned80 = false;
            warned100 = false;
            long rx = rxCounter.uidRxBytes();
            if (rx >= 0) {
                lastRxBytes = rx;
                sessionStartRxBytes = rx;
            }
            maybeFlushLocked(true);
        }
    }

    public static String formatBytes(long bytes) {
        if (bytes < 999_500L) return Math.round(bytes / 1000.0) + " KB";
        if (bytes < 999_500_000L) return String.format(Locale.ROOT, "%.1f MB", bytes / 1_000_000.0);
        return String.format(Locale.ROOT, "%.2f GB", bytes / 1_000_000_000.0);
    }

    private static String todayKey() {
        try {
            return LocalDate.now().toString();
        } catch (Throwable ignored) {
            return "day_" + (System.currentTimeMillis() / 86_400_000L);
        }
    }

    private static void rollDayIfNeededLocked() {
        String today = todayKey();
        if (!today.equals(currentDay)) {
            currentDay = today;
            dayBytes = 0;
            daySkippedRenditions = 0;
            daySavedPctSum = 0;
            daySavedSamples = 0;
            warned80 = false;
            warned100 = false;
        }
    }

    private static void loadLocked(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String today = todayKey();
        currentDay = prefs.getString(KEY_DAY, today);
        if (today.equals(currentDay)) {
            dayBytes = prefs.getLong(KEY_DAY_BYTES, 0L);
            daySkippedRenditions = prefs.getLong(KEY_DAY_SKIPPED, 0L);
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
        }
    }

    private static void maybeFlushLocked(boolean force) {
        Context ctx = appContext;
        if (ctx == null) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastFlushMs < 15_000L) return;
        lastFlushMs = now;
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_DAY, currentDay)
                    .putLong(KEY_DAY_BYTES, dayBytes)
                    .putLong(KEY_DAY_SKIPPED, daySkippedRenditions)
                    .putLong(KEY_DAY_SAVED_RATIO_SUM, daySavedPctSum)
                    .putLong(KEY_DAY_SAVED_SAMPLES, daySavedSamples)
                    .putBoolean(KEY_WARNED_80, warned80)
                    .putBoolean(KEY_WARNED_100, warned100)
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
            lastRxBytes = -1L;
            sessionStartRxBytes = -1L;
            dayBytes = 0L;
            daySkippedRenditions = 0L;
            daySavedPctSum = 0L;
            daySavedSamples = 0L;
            currentDay = "";
            warned80 = false;
            warned100 = false;
            lastFlushMs = 0L;
            appContext = null;
        }
    }

    private static final class Lifecycle implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) { }
        @Override public void onActivityStarted(@NonNull Activity activity) { }
        @Override public void onActivityResumed(@NonNull Activity activity) { sample(); }
        @Override public void onActivityPaused(@NonNull Activity activity) {
            sample();
            synchronized (LOCK) { maybeFlushLocked(true); }
        }
        @Override public void onActivityStopped(@NonNull Activity activity) {
            synchronized (LOCK) { maybeFlushLocked(true); }
        }
        @Override public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle state) { }
        @Override public void onActivityDestroyed(@NonNull Activity activity) { }
    }
}
