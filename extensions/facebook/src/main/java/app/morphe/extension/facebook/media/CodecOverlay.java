/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Locale;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ToastText;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * Shared live Video/Audio report builders (honestly showing real decoder codec, frame size,
 * matched {@code FBQualityLabel}, and manifest filter before/after proof), plus optional overlay.
 */
public final class CodecOverlay {
    private static final String TAG = "hushfacebook_codec_overlay_pill";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static boolean watching;
    private static WeakReference<Application> watchedApp = new WeakReference<>(null);
    private static WeakReference<Activity> currentActivity = new WeakReference<>(null);
    private static WeakReference<TextView> currentPill = new WeakReference<>(null);
    private static float dragOffsetX;
    private static float dragOffsetY;
    private static boolean movedDuringTouch;
    private static final ActiveCodecTracker.Listener CODEC_LISTENER = snapshot ->
            MAIN.post(() -> refreshText(snapshot));

    private CodecOverlay() {
    }

    public static synchronized void watch(Context context) {
        try {
            if (!(context instanceof Application)) return;
            Application app = (Application) context;
            if (watchedApp.get() == app || watching) return;
            app.registerActivityLifecycleCallbacks(new Lifecycle());
            ActiveCodecTracker.addListener(CODEC_LISTENER);
            watchedApp = new WeakReference<>(app);
            watching = true;
        } catch (Throwable ex) {
            Logger.printException(() -> "CodecOverlay: could not start", ex);
        }
    }

    public static void refresh() {
        MAIN.post(() -> {
            Activity activity = currentActivity.get();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            syncOnActivity(activity);
        });
    }

    private static void syncOnActivity(Activity activity) {
        try {
            boolean show = Utils.settingsReady() && !HushfacebookPause.isPaused()
                    && Settings.SHOW_CODEC_OVERLAY.get()
                    && !isSettingsActivity(activity);
            ViewGroup decor = activity.getWindow() != null ? (ViewGroup) activity.getWindow().getDecorView() : null;
            if (decor == null) return;
            View existing = decor.findViewWithTag(TAG);
            if (!show) {
                if (existing != null) decor.removeView(existing);
                currentPill = new WeakReference<>(null);
                return;
            }
            TextView pill = existing instanceof TextView ? (TextView) existing : createPill(activity);
            if (existing == null) {
                decor.addView(pill, defaultLayoutParams(activity));
            }
            currentPill = new WeakReference<>(pill);
            refreshText(ActiveCodecTracker.snapshot());
        } catch (Throwable ignored) {
        }
    }

    private static boolean isSettingsActivity(Activity activity) {
        String name = activity.getClass().getName();
        return name.contains("SettingsFileActivity") || name.contains("Hushfacebook");
    }

    private static void refreshText(ActiveCodecTracker.Snapshot snapshot) {
        TextView pill = currentPill.get();
        if (pill == null) return;
        if (snapshot == null || (!snapshot.hasVideo() && !snapshot.hasAudio())) {
            pill.setText(L10n.t("Codec: waiting…"));
            return;
        }
        pill.setText(snapshot.compactLabel());
    }

    private static TextView createPill(Activity activity) {
        TextView pill = new TextView(activity);
        pill.setTag(TAG);
        pill.setTextColor(Color.WHITE);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        pill.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        int padH = dp(activity, 9);
        int padV = dp(activity, 4);
        pill.setPadding(padH, padV, padH, padV);
        pill.setElevation(dp(activity, 6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(205, 16, 24, 32));
        bg.setCornerRadius(dp(activity, 14));
        bg.setStroke(dp(activity, 1), Color.argb(120, 74, 222, 128));
        pill.setBackground(bg);

        pill.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragOffsetX = v.getX() - event.getRawX();
                    dragOffsetY = v.getY() - event.getRawY();
                    movedDuringTouch = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float newX = event.getRawX() + dragOffsetX;
                    float newY = event.getRawY() + dragOffsetY;
                    if (Math.abs(newX - v.getX()) > dp(activity, 4) || Math.abs(newY - v.getY()) > dp(activity, 4)) {
                        movedDuringTouch = true;
                    }
                    if (movedDuringTouch) {
                        View parent = (View) v.getParent();
                        if (parent != null) {
                            float maxX = Math.max(0, parent.getWidth() - v.getWidth());
                            float maxY = Math.max(0, parent.getHeight() - v.getHeight());
                            v.setX(Math.max(0, Math.min(maxX, newX)));
                            v.setY(Math.max(0, Math.min(maxY, newY)));
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!movedDuringTouch) {
                        showDetailsDialog(activity);
                    }
                    return true;
                default:
                    return false;
            }
        });
        return pill;
    }

    private static FrameLayout.LayoutParams defaultLayoutParams(Context context) {
        int sideMargin = dp(context, 10);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        params.setMarginStart(sideMargin);
        params.setMarginEnd(sideMargin);
        params.topMargin = dp(context, 42);
        return params;
    }

    public static void showDetailsDialog(Activity activity) {
        try {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            String report = buildReport(ActiveCodecTracker.snapshot());
            ScrollView scroll = new ScrollView(activity);
            TextView body = new TextView(activity);
            body.setText(report);
            body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            body.setLineSpacing(dp(activity, 3), 1f);
            int pad = dp(activity, 18);
            body.setPadding(pad, dp(activity, 12), pad, dp(activity, 12));
            body.setTextIsSelectable(true);
            scroll.addView(body);

            new AlertDialog.Builder(activity)
                    .setTitle(L10n.t("Active video & audio codec"))
                    .setView(scroll)
                    .setPositiveButton(L10n.t("OK"), null)
                    .setNeutralButton(L10n.t("Copy"), (d, w) -> {
                        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("Codec info", report));
                            ToastText.show(activity, L10n.t("Codec details copied."), Toast.LENGTH_SHORT);
                        }
                    })
                    .setNegativeButton(L10n.t("Hide overlay"), (d, w) -> {
                        Settings.SHOW_CODEC_OVERLAY.save(false);
                        refresh();
                    })
                    .show();
        } catch (Throwable ignored) {
        }
    }

    /** Video-only report with real decoder codec, frame size, honest quality label & manifest proof. */
    public static String buildVideoReport(ActiveCodecTracker.Snapshot s) {
        StringBuilder out = new StringBuilder();
        out.append(L10n.t("Video")).append('\n');
        out.append(L10n.f("Source: %1$s", videoSourceLabel(s)));
        if (!s.hasVideo()) {
            out.append('\n').append(L10n.t("Play a video to read its real codec and resolution from the decoder."));
        } else {
            out.append('\n').append(L10n.f("Video codec: %1$s",
                    s.videoCodec.isEmpty() ? L10n.t("Unknown") : L10n.isolate(s.videoCodec)));
            if (!s.videoCodecRaw.isEmpty()) out.append("\n  (").append(s.videoCodecRaw).append(')');
            if (!s.videoDecoder.isEmpty()) {
                out.append('\n').append(L10n.f("Video decoder: %1$s", L10n.isolate(s.videoDecoder)));
            }
            out.append('\n').append(L10n.f("Real quality: %1$s", realQualityLine(s)));
            if (s.width > 0 && s.height > 0) {
                out.append('\n').append(L10n.f("Frame size: %1$s", L10n.isolate(s.width + "x" + s.height)));
            }
            if (s.videoBitrateKbps > 0) {
                out.append('\n').append(L10n.f("Video bitrate: %1$s", L10n.isolate(s.videoBitrateKbps + " kbps")));
            }
            if (s.fps > 0) {
                out.append('\n').append(L10n.f("Frame rate: %1$s",
                        L10n.isolate(String.format(Locale.ROOT, "%.1f fps", s.fps))));
            }
            if (!s.transfer.isEmpty()) {
                out.append('\n').append(L10n.f("Color range: %1$s", L10n.isolate(s.transfer)));
            }
        }

        // Manifest proof section — shows immediately whether DashManifestHelper2 ran and stripped HD.
        out.append("\n\n").append(L10n.t("Quality filter status")).append('\n');
        if (Utils.settingsReady()) {
            PlaybackQuality q = Settings.PLAYBACK_QUALITY.get();
            boolean cap = Settings.LIMIT_MANIFEST_RESOLUTION.get();
            boolean vcOn = Settings.DATA_SAVER_MANIFEST.get();
            VideoCodecChoice vc = Settings.PREFERRED_VIDEO_CODEC.get();
            out.append(L10n.f("Target quality: %1$s (%2$s)",
                    L10n.isolate(q.fileValue),
                    cap ? L10n.t("Enforced") : L10n.t("Menu unlocked")));
            out.append('\n').append(L10n.f("Video codec rule: %1$s",
                    vcOn ? L10n.isolate(vc.fileValue) : L10n.t("Off")));
        }
        out.append('\n').append(L10n.f("Streams seen: %1$d | Filtered: %2$d | Stripped: %3$d",
                s.manifestCalls, s.manifestFilteredCalls, s.totalRenditionsSkipped));
        if (!s.manifestLastError.isEmpty()) {
            out.append('\n').append(L10n.f("Filter error: %1$s", L10n.isolate(s.manifestLastError)));
        }
        out.append('\n').append(L10n.f("Before filter: %1$s",
                s.availableQualities.isEmpty() ? L10n.t("Unknown") : L10n.isolate(s.availableQualities)));
        out.append('\n').append(L10n.f("Kept after filter: %1$s",
                s.afterQualities.isEmpty() ? L10n.t("Unknown") : L10n.isolate(s.afterQualities)));
        if (s.estimatedSavedPercent > 0) {
            out.append('\n').append(L10n.f("Estimated savings on this video: %1$d%%", s.estimatedSavedPercent));
        }
        return out.toString();
    }

    /** Audio-only report section clearly labelling real decoder vs manifest. */
    public static String buildAudioReport(ActiveCodecTracker.Snapshot s) {
        StringBuilder out = new StringBuilder();
        out.append(L10n.t("Audio")).append('\n');
        out.append(L10n.f("Source: %1$s", audioSourceLabel(s)));
        if (!s.hasAudio()) {
            out.append('\n').append(L10n.t("Play a video with sound to read its real audio codec from the decoder."));
        } else {
            out.append('\n').append(L10n.f("Audio codec: %1$s",
                    s.audioCodec.isEmpty() ? L10n.t("Unknown") : L10n.isolate(s.audioCodec)));
            if (!s.audioCodecRaw.isEmpty()) out.append("\n  (").append(s.audioCodecRaw).append(')');
            if (!s.audioDecoder.isEmpty()) {
                out.append('\n').append(L10n.f("Audio decoder: %1$s", L10n.isolate(s.audioDecoder)));
            }
            if (s.audioBitrateKbps > 0) {
                out.append('\n').append(L10n.f("Audio bitrate: %1$s", L10n.isolate(s.audioBitrateKbps + " kbps")));
            }
            if (s.audioSampleRate > 0) {
                String audioSpec = s.audioSampleRate + " Hz" + (s.audioChannels > 0 ? (", " + s.audioChannels + " ch") : "");
                out.append('\n').append(L10n.f("Audio format: %1$s", L10n.isolate(audioSpec)));
            }
        }
        return out.toString();
    }

    public static String buildReport(ActiveCodecTracker.Snapshot s) {
        return buildVideoReport(s) + "\n\n" + buildAudioReport(s)
                + "\n\n" + L10n.f("Data used today: %1$s",
                L10n.isolate(DataBudgetTracker.formatBytes(DataBudgetTracker.todayTotalBytes())))
                + "\n" + L10n.f("Data used this session: %1$s",
                L10n.isolate(DataBudgetTracker.formatBytes(DataBudgetTracker.sessionTotalBytes())));
    }

    static String realQualityLine(ActiveCodecTracker.Snapshot s) {
        switch (s.qualityMatchKind) {
            case ActiveCodecTracker.MATCH_CONFIRMED_SINGLE:
                return L10n.f("%1$s (confirmed single track)", L10n.isolate(s.matchedQualityLabel + "p"));
            case ActiveCodecTracker.MATCH_BY_BITRATE:
                return L10n.f("%1$s (matched by bitrate)", L10n.isolate(s.matchedQualityLabel + "p"));
            case ActiveCodecTracker.MATCH_AMBIGUOUS_RANGE:
                return L10n.f("Shared frame size (%1$s — Facebook hides label from decoder)",
                        L10n.isolate(s.matchedQualityRange));
            case ActiveCodecTracker.MATCH_MANIFEST_ONLY:
                return L10n.f("%1$s (locked in manifest)", L10n.isolate(s.matchedQualityLabel + "p"));
            case ActiveCodecTracker.MATCH_FRAME_ONLY:
            default:
                return L10n.t("Not reported by decoder (check Frame size below)");
        }
    }

    static String videoSourceLabel(ActiveCodecTracker.Snapshot s) {
        if (s.videoFromDecoder) return L10n.t("Real live decoder");
        if (s.videoExactManifest) return L10n.t("Locked single manifest track (decoder not started)");
        return L10n.t("Waiting for video decoder");
    }

    static String audioSourceLabel(ActiveCodecTracker.Snapshot s) {
        if (s.audioFromDecoder) return L10n.t("Real live decoder");
        if (s.audioExactManifest) return L10n.t("Manifest audio track (decoder not started)");
        return L10n.t("Waiting for audio decoder");
    }

    private static int dp(Context context, int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }

    private static final class Lifecycle implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) { }
        @Override public void onActivityStarted(@NonNull Activity activity) { }
        @Override public void onActivityResumed(@NonNull Activity activity) {
            currentActivity = new WeakReference<>(activity);
            syncOnActivity(activity);
        }
        @Override public void onActivityPaused(@NonNull Activity activity) { }
        @Override public void onActivityStopped(@NonNull Activity activity) { }
        @Override public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle state) { }
        @Override public void onActivityDestroyed(@NonNull Activity activity) {
            if (currentActivity.get() == activity) {
                currentActivity = new WeakReference<>(null);
                currentPill = new WeakReference<>(null);
            }
        }
    }
}
