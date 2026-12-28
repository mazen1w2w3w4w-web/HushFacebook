/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.time.LocalDate;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ToastText;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * Mindful usage and anti-addiction guard tracking daily app opens, daily video/reel stream loads,
 * and continuous browsing session reminders. Persists per-day counters in
 * {@code hushfacebook_focus} so restarts don't reset them.
 */
public final class AntiAddictionGuard {
    static final String PREFS = "hushfacebook_focus";
    private static final String KEY_DAY = "day";
    private static final String KEY_OPENS = "opens";
    private static final String KEY_VIDEOS = "videos";
    private static final String KEY_MINUTES = "minutes";
    private static final String KEY_REELS_WARNED = "reels_warned";
    private static final String KEY_OPENS_WARNED = "opens_warned";

    /** Minimum time away before counting a resume as a fresh app open. */
    private static final long AWAY_MS_FOR_OPEN = 30_000L;

    private static final Object LOCK = new Object();
    private static boolean watching;
    private static WeakReference<Application> watchedApp = new WeakReference<>(null);
    private static WeakReference<Activity> topActivity = new WeakReference<>(null);
    @Nullable private static Context appContext;
    private static int startedActivities;
    private static long lastStoppedAtMs = -1L;
    private static long sessionStartedAtMs = -1L;
    private static int lastReminderBucket;
    private static String currentDay = "";
    private static int dayOpens;
    private static int dayVideos;
    private static int dayMinutes;
    private static boolean reelsLimitWarned;
    private static boolean opensLimitWarned;
    private static long lastTickAtMs = -1L;
    private static long pendingMs;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            tick();
            if (startedActivities > 0) MAIN.postDelayed(this, 15_000L);
        }
    };

    private AntiAddictionGuard() {
    }

    public static synchronized void watch(Context context) {
        try {
            if (context == null) return;
            Context app = context.getApplicationContext();
            appContext = app != null ? app : context;
            synchronized (LOCK) {
                loadLocked(appContext);
            }
            if (!(context instanceof Application)) return;
            Application application = (Application) context;
            if (watchedApp.get() == application || watching) return;
            application.registerActivityLifecycleCallbacks(new Lifecycle());
            watchedApp = new WeakReference<>(application);
            watching = true;
        } catch (Throwable ex) {
            Logger.printException(() -> "AntiAddictionGuard: could not start", ex);
        }
    }

    /** Called when a new distinct video/reel manifest is parsed. */
    public static void onVideoLoaded() {
        boolean showPrompt = false;
        int limitCount = 0;
        int seenNow;
        try {
            if (!Utils.settingsReady() || HushfacebookPause.isPaused()) return;
            DailyReelsLimit limit = Settings.DAILY_REELS_LIMIT.get();
            synchronized (LOCK) {
                rollDayLocked();
                dayVideos++;
                seenNow = dayVideos;
                if (limit != null && limit != DailyReelsLimit.OFF && !reelsLimitWarned && dayVideos >= limit.maxReels) {
                    reelsLimitWarned = true;
                    showPrompt = true;
                    limitCount = limit.maxReels;
                }
                flushLocked();
            }
        } catch (Throwable ignored) {
            return;
        }
        if (showPrompt) {
            final int limitFinal = limitCount;
            final int seenFinal = seenNow;
            MAIN.post(() -> showMindfulDialog(
                    L10n.t("Daily video & reel limit reached"),
                    L10n.f("You've loaded %1$d videos today (limit: %2$d). Consider taking a break to save time and mobile data.",
                            seenFinal, limitFinal)
            ));
        }
    }

    private static void onAppOpened() {
        boolean warn = false;
        int opensNow;
        int maxOpens = 0;
        try {
            if (!Utils.settingsReady() || HushfacebookPause.isPaused()) return;
            DailyOpensLimit limit = Settings.DAILY_OPENS_LIMIT.get();
            synchronized (LOCK) {
                rollDayLocked();
                dayOpens++;
                opensNow = dayOpens;
                sessionStartedAtMs = SystemClock.elapsedRealtime();
                lastReminderBucket = 0;
                if (limit != null && limit != DailyOpensLimit.OFF && !opensLimitWarned && dayOpens >= limit.maxOpens) {
                    opensLimitWarned = true;
                    warn = true;
                    maxOpens = limit.maxOpens;
                }
                flushLocked();
            }
        } catch (Throwable ignored) {
            return;
        }
        if (warn) {
            final int opensFinal = opensNow;
            final int maxFinal = maxOpens;
            MAIN.post(() -> showMindfulDialog(
                    L10n.t("Daily open limit reached"),
                    L10n.f("You've opened Facebook %1$d times today (limit: %2$d). Is there something specific you need right now?",
                            opensFinal, maxFinal)
            ));
        }
    }

    private static void tick() {
        try {
            if (!Utils.settingsReady() || HushfacebookPause.isPaused() || startedActivities <= 0) return;
            long now = SystemClock.elapsedRealtime();
            SessionReminder reminder = Settings.SESSION_REMINDER.get();
            boolean toast = false;
            int elapsedMinutes = 0;
            synchronized (LOCK) {
                rollDayLocked();
                if (lastTickAtMs >= 0 && now >= lastTickAtMs) {
                    long delta = Math.min(30_000L, now - lastTickAtMs);
                    pendingMs += delta;
                    if (pendingMs >= 60_000L) {
                        int add = (int) (pendingMs / 60_000L);
                        dayMinutes += add;
                        pendingMs %= 60_000L;
                        flushLocked();
                    }
                }
                lastTickAtMs = now;
                if (reminder != null && reminder != SessionReminder.OFF && sessionStartedAtMs >= 0) {
                    elapsedMinutes = (int) ((now - sessionStartedAtMs) / 60_000L);
                    int bucket = elapsedMinutes / reminder.minutes;
                    if (bucket > lastReminderBucket && bucket >= 1) {
                        lastReminderBucket = bucket;
                        toast = true;
                    }
                }
            }
            if (toast) {
                final int mins = elapsedMinutes;
                Context ctx = appContext;
                if (ctx != null) {
                    ToastText.show(ctx,
                            L10n.f("You've been browsing Facebook for %1$d minutes.", mins),
                            Toast.LENGTH_LONG);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void showMindfulDialog(String title, String message) {
        try {
            Activity activity = topActivity.get();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            String name = activity.getClass().getName();
            if (name.contains("SettingsFileActivity") || name.contains("Hushfacebook")) return;
            new AlertDialog.Builder(activity)
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton(L10n.t("Close Facebook"), (d, w) -> {
                        try {
                            activity.moveTaskToBack(true);
                        } catch (Throwable ignored) {
                        }
                    })
                    .setNegativeButton(L10n.t("Continue anyway"), null)
                    .show();
        } catch (Throwable ignored) {
        }
    }

    public static int todayOpens() {
        synchronized (LOCK) {
            rollDayLocked();
            return dayOpens;
        }
    }

    public static int todayVideos() {
        synchronized (LOCK) {
            rollDayLocked();
            return dayVideos;
        }
    }

    public static int todayMinutes() {
        synchronized (LOCK) {
            rollDayLocked();
            return dayMinutes;
        }
    }

    public static void resetToday() {
        synchronized (LOCK) {
            currentDay = todayKey();
            dayOpens = 0;
            dayVideos = 0;
            dayMinutes = 0;
            pendingMs = 0;
            reelsLimitWarned = false;
            opensLimitWarned = false;
            flushLocked();
        }
    }

    private static String todayKey() {
        try {
            return LocalDate.now().toString();
        } catch (Throwable ignored) {
            return "day_" + (System.currentTimeMillis() / 86_400_000L);
        }
    }

    private static void rollDayLocked() {
        String today = todayKey();
        if (!today.equals(currentDay)) {
            currentDay = today;
            dayOpens = 0;
            dayVideos = 0;
            dayMinutes = 0;
            pendingMs = 0;
            reelsLimitWarned = false;
            opensLimitWarned = false;
        }
    }

    private static void loadLocked(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String today = todayKey();
        currentDay = prefs.getString(KEY_DAY, today);
        if (today.equals(currentDay)) {
            dayOpens = prefs.getInt(KEY_OPENS, 0);
            dayVideos = prefs.getInt(KEY_VIDEOS, 0);
            dayMinutes = prefs.getInt(KEY_MINUTES, 0);
            reelsLimitWarned = prefs.getBoolean(KEY_REELS_WARNED, false);
            opensLimitWarned = prefs.getBoolean(KEY_OPENS_WARNED, false);
        } else {
            currentDay = today;
            dayOpens = 0;
            dayVideos = 0;
            dayMinutes = 0;
            reelsLimitWarned = false;
            opensLimitWarned = false;
        }
    }

    private static void flushLocked() {
        Context ctx = appContext;
        if (ctx == null) return;
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_DAY, currentDay)
                    .putInt(KEY_OPENS, dayOpens)
                    .putInt(KEY_VIDEOS, dayVideos)
                    .putInt(KEY_MINUTES, dayMinutes)
                    .putBoolean(KEY_REELS_WARNED, reelsLimitWarned)
                    .putBoolean(KEY_OPENS_WARNED, opensLimitWarned)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    public static void resetForTests() {
        synchronized (LOCK) {
            watching = false;
            watchedApp = new WeakReference<>(null);
            topActivity = new WeakReference<>(null);
            appContext = null;
            startedActivities = 0;
            lastStoppedAtMs = -1L;
            sessionStartedAtMs = -1L;
            lastReminderBucket = 0;
            lastTickAtMs = -1L;
            pendingMs = 0;
            currentDay = "";
            dayOpens = 0;
            dayVideos = 0;
            dayMinutes = 0;
            reelsLimitWarned = false;
            opensLimitWarned = false;
        }
        MAIN.removeCallbacks(TICK);
    }

    private static final class Lifecycle implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) { }
        @Override public void onActivityStarted(@NonNull Activity activity) {
            topActivity = new WeakReference<>(activity);
            long now = SystemClock.elapsedRealtime();
            boolean freshOpen = false;
            synchronized (LOCK) {
                if (startedActivities++ == 0) {
                    lastTickAtMs = now;
                    if (lastStoppedAtMs < 0 || now - lastStoppedAtMs >= AWAY_MS_FOR_OPEN) {
                        freshOpen = true;
                    }
                    MAIN.removeCallbacks(TICK);
                    MAIN.postDelayed(TICK, 15_000L);
                }
            }
            if (freshOpen && !activity.getClass().getName().contains("SettingsFileActivity")) {
                onAppOpened();
            }
        }
        @Override public void onActivityResumed(@NonNull Activity activity) {
            topActivity = new WeakReference<>(activity);
        }
        @Override public void onActivityPaused(@NonNull Activity activity) { }
        @Override public void onActivityStopped(@NonNull Activity activity) {
            synchronized (LOCK) {
                if (startedActivities > 0) startedActivities--;
                if (startedActivities == 0) {
                    lastStoppedAtMs = SystemClock.elapsedRealtime();
                    lastTickAtMs = -1L;
                    MAIN.removeCallbacks(TICK);
                    flushLocked();
                }
            }
        }
        @Override public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle state) { }
        @Override public void onActivityDestroyed(@NonNull Activity activity) { }
    }
}
