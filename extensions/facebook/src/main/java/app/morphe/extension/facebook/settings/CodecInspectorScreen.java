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
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.Supplier;

import app.morphe.extension.facebook.media.ActiveCodecTracker;
import app.morphe.extension.facebook.media.CodecOverlay;
import app.morphe.extension.facebook.settings.SettingsRows.Row;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.ToastText;

/**
 * Live Video codec row and separate live Audio codec row inside "Your modifications",
 * both refreshed on resume and with an in-place Refresh button inside their dialogs.
 */
@SuppressWarnings("deprecation")
final class CodecInspectorScreen {
    static final String VIDEO_ROW_KEY = "action_live_video_codec";
    static final String AUDIO_ROW_KEY = "action_live_audio_codec";

    private CodecInspectorScreen() {
    }

    static Preference liveVideoRow(HushfacebookPreferenceFragment page, Context context) {
        Row row = new Row(context);
        row.setKey(VIDEO_ROW_KEY);
        row.setPersistent(false);
        row.setTitle(L10n.t("Current video type"));
        applyVideoSummary(row);
        row.setOnPreferenceClickListener(ignored -> {
            showTextDialog(page, context, L10n.t("Current video type"),
                    () -> CodecOverlay.buildVideoReport(ActiveCodecTracker.snapshot()));
            return true;
        });
        return row;
    }

    static Preference liveAudioRow(HushfacebookPreferenceFragment page, Context context) {
        Row row = new Row(context);
        row.setKey(AUDIO_ROW_KEY);
        row.setPersistent(false);
        row.setTitle(L10n.t("Current audio type"));
        applyAudioSummary(row);
        row.setOnPreferenceClickListener(ignored -> {
            showTextDialog(page, context, L10n.t("Current audio type"),
                    () -> CodecOverlay.buildAudioReport(ActiveCodecTracker.snapshot()));
            return true;
        });
        return row;
    }

    static void refreshRows(HushfacebookPreferenceFragment page) {
        Preference video = page.findPreference(VIDEO_ROW_KEY);
        if (video != null) applyVideoSummary(video);
        Preference audio = page.findPreference(AUDIO_ROW_KEY);
        if (audio != null) applyAudioSummary(audio);
    }

    private static void applyVideoSummary(Preference row) {
        ActiveCodecTracker.Snapshot s = ActiveCodecTracker.snapshot();
        if (s.hasVideo()) {
            String src = s.videoFromDecoder ? L10n.t("Real live decoder")
                    : L10n.t("Locked single manifest track (decoder not started)");
            String kept = s.afterQualities.isEmpty() ? "" : (" | " + L10n.f("Kept after filter: %1$s", L10n.isolate(s.afterQualities)));
            row.setSummary(L10n.isolate(s.compactVideoLabel()) + " — " + src + kept);
        } else {
            row.setSummary(L10n.t("Play a video to read its real codec and resolution from the decoder."));
        }
    }

    private static void applyAudioSummary(Preference row) {
        ActiveCodecTracker.Snapshot s = ActiveCodecTracker.snapshot();
        if (s.hasAudio()) {
            String src = s.audioFromDecoder ? L10n.t("Real live decoder")
                    : L10n.t("Manifest audio track (decoder not started)");
            row.setSummary(L10n.isolate(s.compactAudioLabel()) + " — " + src);
        } else {
            row.setSummary(L10n.t("Play a video with sound to read its real audio codec from the decoder."));
        }
    }

    private static void showTextDialog(HushfacebookPreferenceFragment page, Context context,
                                       String title, Supplier<String> reportFn) {
        Activity activity = page.getActivity();
        Context ui = activity != null ? activity : context;
        String[] currentText = {reportFn.get()};
        ScrollView scroll = new ScrollView(ui);
        TextView body = new TextView(ui);
        body.setText(currentText[0]);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        body.setTextIsSelectable(true);
        int pad = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 16,
                ui.getResources().getDisplayMetrics()));
        body.setPadding(pad, pad, pad, pad);
        scroll.addView(body);

        AlertDialog dialog = new AlertDialog.Builder(ui)
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton(L10n.t("OK"), null)
                .setNeutralButton(L10n.t("Refresh"), null)
                .setNegativeButton(L10n.t("Copy"), (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) ui.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText(title, currentText[0]));
                        ToastText.show(ui, L10n.t("Codec details copied."), Toast.LENGTH_SHORT);
                    }
                })
                .create();
        dialog.show();
        Button refreshBtn = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (refreshBtn != null) {
            refreshBtn.setOnClickListener(v -> {
                currentText[0] = reportFn.get();
                body.setText(currentText[0]);
                refreshRows(page);
                ToastText.show(ui, L10n.t("Refreshed."), Toast.LENGTH_SHORT);
            });
        }
    }
}
