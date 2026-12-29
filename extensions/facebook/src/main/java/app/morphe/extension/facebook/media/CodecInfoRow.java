/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.ToastText;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * Live codec &amp; real quality row inside a playing video/reel's More sheet, with an in-place
 * Refresh button so the user can re-read the live decoder and data counter immediately.
 */
public final class CodecInfoRow {
    private final WeakReference<Context> contextRef;

    private CodecInfoRow(Context context) {
        this.contextRef = new WeakReference<>(context);
    }

    @Nullable
    public static CodecInfoRow forSheet(@Nullable Context context) {
        try {
            if (context == null || !Utils.settingsReady() || HushfacebookPause.isPaused()) return null;
            if (!Settings.SHOW_CODEC_IN_VIDEO_MENU.get()) return null;
            return new CodecInfoRow(context);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static String label() {
        try {
            ActiveCodecTracker.Snapshot s = ActiveCodecTracker.snapshot();
            if (s != null && (s.hasVideo() || s.hasAudio())) {
                return L10n.f("Codec: %1$s", L10n.isolate(s.compactLabel()));
            }
            return L10n.t("Codec: tap for details");
        } catch (Throwable ignored) {
            return "Codec info";
        }
    }

    public void run() {
        try {
            Context ctx = contextRef.get();
            Utils.runOnMainThread(() -> showDetails(ctx));
        } catch (Throwable ignored) {
        }
    }

    private static void showDetails(@Nullable Context context) {
        try {
            Activity activity = activityOf(context);
            Context ui = activity != null ? activity : (context != null ? context : Utils.getContext());
            if (ui == null) return;
            if (activity != null && (activity.isFinishing() || activity.isDestroyed())) return;

            String[] currentReport = {CodecOverlay.buildReport(ActiveCodecTracker.snapshot())};
            ScrollView scroll = new ScrollView(ui);
            TextView body = new TextView(ui);
            body.setText(currentReport[0]);
            body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            body.setTextIsSelectable(true);
            int pad = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 16,
                    ui.getResources().getDisplayMetrics()));
            body.setPadding(pad, pad, pad, pad);
            scroll.addView(body);

            AlertDialog dialog = new AlertDialog.Builder(ui)
                    .setTitle(L10n.t("Active video & audio codec"))
                    .setView(scroll)
                    .setPositiveButton(L10n.t("OK"), null)
                    .setNeutralButton(L10n.t("Refresh"), null)
                    .setNegativeButton(L10n.t("Copy"), (d, w) -> {
                        ClipboardManager cm = (ClipboardManager) ui.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("Codec info", currentReport[0]));
                            ToastText.show(ui, L10n.t("Codec details copied."), Toast.LENGTH_SHORT);
                        }
                    })
                    .create();
            dialog.show();
            Button refreshBtn = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (refreshBtn != null) {
                refreshBtn.setOnClickListener(v -> {
                    currentReport[0] = CodecOverlay.buildReport(ActiveCodecTracker.snapshot());
                    body.setText(currentReport[0]);
                    ToastText.show(ui, L10n.t("Refreshed."), Toast.LENGTH_SHORT);
                });
            }
        } catch (Throwable ignored) {
        }
    }

    @Nullable
    private static Activity activityOf(@Nullable Context context) {
        for (int depth = 0; context != null && depth < 20; depth++) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof ContextWrapper)) return null;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }
}
