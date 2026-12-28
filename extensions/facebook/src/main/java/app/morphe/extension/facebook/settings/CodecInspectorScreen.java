/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.preference.Preference;
import android.util.TypedValue;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.facebook.media.ActiveCodecTracker;
import app.morphe.extension.facebook.media.CodecOverlay;
import app.morphe.extension.facebook.settings.SettingsRows.Row;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.ToastText;

/**
 * Settings screen row and dialog displaying the active video/audio codec plus the last 25 streams
 * processed by {@link app.morphe.extension.facebook.media.DataSaverManifest}.
 */
@SuppressWarnings("deprecation")
final class CodecInspectorScreen {
    static final String ROW_KEY = "action_codec_inspector";

    private CodecInspectorScreen() {
    }

    static Preference row(HushfacebookPreferenceFragment page, Context context) {
        Row row = new Row(context);
        row.setKey(ROW_KEY);
        row.setPersistent(false);
        row.setTitle(L10n.t("Recent video & audio codecs"));
        ActiveCodecTracker.Snapshot s = ActiveCodecTracker.snapshot();
        if (s.hasVideo() || !s.audioCodec.isEmpty()) {
            row.setSummary(L10n.f("Last: %1$s", L10n.isolate(s.compactLabel())));
        } else {
            row.setSummary(L10n.t("Shows the codec, resolution, bitrate and savings for the last 25 videos played."));
        }
        row.setOnPreferenceClickListener(ignored -> {
            showHistoryDialog(page, context);
            return true;
        });
        return row;
    }

    private static void showHistoryDialog(HushfacebookPreferenceFragment page, Context context) {
        Activity activity = page.getActivity();
        Context ui = activity != null ? activity : context;
        String text = buildHistoryReport();
        ScrollView scroll = new ScrollView(ui);
        TextView body = new TextView(ui);
        body.setText(text);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        body.setTextIsSelectable(true);
        int pad = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 16,
                ui.getResources().getDisplayMetrics()));
        body.setPadding(pad, pad, pad, pad);
        scroll.addView(body);

        AlertDialog.Builder builder = new AlertDialog.Builder(ui)
                .setTitle(L10n.t("Recent video & audio codecs"))
                .setView(scroll)
                .setPositiveButton(L10n.t("OK"), null)
                .setNeutralButton(L10n.t("Copy"), (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) ui.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("Recent codecs", text));
                        ToastText.show(ui, L10n.t("Codec details copied."), Toast.LENGTH_SHORT);
                    }
                })
                .setNegativeButton(L10n.t("Clear"), (d, w) -> {
                    ActiveCodecTracker.clearHistory();
                    ToastText.show(ui, L10n.t("Cleared."), Toast.LENGTH_SHORT);
                });
        page.show(builder);
    }

    static String buildHistoryReport() {
        StringBuilder out = new StringBuilder();
        out.append(CodecOverlay.buildReport(ActiveCodecTracker.snapshot()));
        List<ActiveCodecTracker.StreamRecord> list = ActiveCodecTracker.history();
        out.append("\n\n").append(L10n.t("Recent streams")).append(" (").append(list.size()).append("):\n");
        if (list.isEmpty()) {
            out.append(L10n.t("Play a video to inspect its codecs here."));
            return out.toString();
        }
        DateFormat tf = DateFormat.getTimeInstance(DateFormat.SHORT, L10n.locale());
        int idx = 1;
        for (ActiveCodecTracker.StreamRecord r : list) {
            out.append('\n').append(idx++).append(". [").append(tf.format(new Date(r.timestampMs))).append("] ");
            if (!r.videoCodecName.isEmpty()) out.append(r.videoCodecName);
            if (r.resolutionLabel > 0) out.append(' ').append(r.resolutionLabel).append('p');
            if (r.videoBitrateKbps > 0) out.append(' ').append(r.videoBitrateKbps).append('k');
            if (r.fps > 0) out.append(String.format(Locale.ROOT, " %.0ffps", r.fps));
            if (!r.audioCodecName.isEmpty()) {
                out.append(" | ").append(r.audioCodecName);
                if (r.audioBitrateKbps > 0) out.append(' ').append(r.audioBitrateKbps).append('k');
            }
            if (r.originalVideoCount > r.keptVideoCount) {
                out.append(" (-").append(r.originalVideoCount - r.keptVideoCount).append(')');
            }
            if (r.estimatedSavedPercent > 0) {
                out.append(" ~").append(r.estimatedSavedPercent).append('%');
            }
            if (r.burstThrottled) out.append(" [burst]");
            if (!r.availableQualities.isEmpty()) {
                out.append("\n   ").append(r.availableQualities);
            }
        }
        return out.toString();
    }
}
