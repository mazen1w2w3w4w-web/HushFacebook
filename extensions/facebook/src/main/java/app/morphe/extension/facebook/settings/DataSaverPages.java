/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.category;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.subheading;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.toggle;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceScreen;
import android.widget.Toast;

import java.util.Set;
import java.util.function.Function;

import app.morphe.extension.facebook.media.AudioBitrateCap;
import app.morphe.extension.facebook.media.AudioCodecChoice;
import app.morphe.extension.facebook.media.CodecOverlay;
import app.morphe.extension.facebook.media.DataBudgetTracker;
import app.morphe.extension.facebook.media.PlaybackQuality;
import app.morphe.extension.facebook.media.QualityFallback;
import app.morphe.extension.facebook.media.VideoCodecChoice;
import app.morphe.extension.facebook.settings.SettingsRows.Row;
import app.morphe.extension.facebook.settings.SettingsRows.Toggle;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.ToastText;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.EnumSetting;

/**
 * Top-level "Your modifications" (تعديلاتك) page containing ONLY the requested features:
 * <ol>
 *   <li>Target video resolution + fallback rule + real manifest resolution enforcement.</li>
 *   <li>Video codecs (all systems + lowest bandwidth) + live real video type readout.</li>
 *   <li>Audio codecs (separate section: all systems + lowest bitrate) + live real audio type readout.</li>
 *   <li>Zero-battery 31-day data usage tracker &amp; live codec inspector toggles.</li>
 * </ol>
 */
@SuppressWarnings("deprecation")
final class DataSaverPages {
    private DataSaverPages() {
    }

    static void dataSaver(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
                          Set<PatchFamily> build) {
        PreferenceCategory section = category(screen, L10n.t("Your modifications"));

        // ---------------------------------------------------------------- 1. Video resolution & real cap
        subheading(section, L10n.t("Video resolution"));
        if (build.contains(PatchFamily.PLAYBACK_QUALITY)) {
            section.addPreference(linkedToggle(page, context, Settings.DEFAULT_PLAYBACK_QUALITY,
                    L10n.t("Starts videos at your chosen default quality while keeping every quality visible in Facebook's Quality menu.")));
        }
        section.addPreference(toggle(context, Settings.LIMIT_MANIFEST_RESOLUTION,
                L10n.t("Works standalone: removes higher/other video qualities from Facebook's stream list so Facebook cannot burn data on HD. Turn off to see every quality in the menu again.")));
        section.addPreference(inlineEnumRow(page, context, Settings.PLAYBACK_QUALITY,
                L10n.t("Default quality"),
                PlaybackQuality.values(),
                HushfacebookPreferenceFragment::playbackQualityLabel,
                HushfacebookPreferenceFragment::playbackQualitySummary));
        section.addPreference(enumRow(page, context, Settings.QUALITY_FALLBACK,
                L10n.t("Missing resolution fallback"),
                QualityFallback.values(),
                DataSaverPages::fallbackLabel,
                DataSaverPages::fallbackSummary,
                null));

        // ---------------------------------------------------------------- 2. Video codec (separate)
        subheading(section, L10n.t("Video codec"));
        Toggle videoCodecToggle = toggle(context, Settings.DATA_SAVER_MANIFEST,
                L10n.t("Enables video codec selection on videos. Picking a codec below turns this on automatically."));
        section.addPreference(videoCodecToggle);
        section.addPreference(enumRow(page, context, Settings.PREFERRED_VIDEO_CODEC,
                L10n.t("Preferred video codec"),
                VideoCodecChoice.values(),
                DataSaverPages::videoCodecLabel,
                DataSaverPages::videoCodecSummary,
                value -> {
                    if (value != VideoCodecChoice.AUTO && !Settings.DATA_SAVER_MANIFEST.savedValue()) {
                        Settings.DATA_SAVER_MANIFEST.save(true);
                        videoCodecToggle.setChecked(true);
                    }
                }));
        section.addPreference(CodecInspectorScreen.liveVideoRow(page, context));

        // ---------------------------------------------------------------- 3. Audio codec (separate)
        subheading(section, L10n.t("Audio codec"));
        Toggle audioCodecToggle = toggle(context, Settings.AUDIO_CODEC_FILTER,
                L10n.t("Enables audio codec and bitrate selection independently from video. Picking an option below turns this on automatically."));
        section.addPreference(audioCodecToggle);
        section.addPreference(enumRow(page, context, Settings.PREFERRED_AUDIO_CODEC,
                L10n.t("Preferred audio codec"),
                AudioCodecChoice.values(),
                DataSaverPages::audioCodecLabel,
                DataSaverPages::audioCodecSummary,
                value -> {
                    if (value != AudioCodecChoice.AUTO && !Settings.AUDIO_CODEC_FILTER.savedValue()) {
                        Settings.AUDIO_CODEC_FILTER.save(true);
                        audioCodecToggle.setChecked(true);
                    }
                }));
        section.addPreference(enumRow(page, context, Settings.AUDIO_BITRATE_CAP,
                L10n.t("Maximum audio bitrate"),
                AudioBitrateCap.values(),
                DataSaverPages::audioBitrateLabel,
                DataSaverPages::audioBitrateSummary,
                value -> {
                    if (value != AudioBitrateCap.AUTO && !Settings.AUDIO_CODEC_FILTER.savedValue()) {
                        Settings.AUDIO_CODEC_FILTER.save(true);
                        audioCodecToggle.setChecked(true);
                    }
                }));
        section.addPreference(CodecInspectorScreen.liveAudioRow(page, context));

        // ---------------------------------------------------------------- 4. Data usage & codec inspector
        subheading(section, L10n.t("Data usage and codec inspector"));
        section.addPreference(DataUsageScreen.row(page, context));
        section.addPreference(toggle(context, Settings.DATA_USAGE_MENU_ROW,
                L10n.t("Shows today's data usage row right beside Hushfacebook settings in Facebook's Menu.")));
        section.addPreference(toggle(context, Settings.SHOW_HEADER_DATA_USAGE,
                L10n.t("Shows a clickable today's usage pill at the top of Hushfacebook's settings screen.")));
        section.addPreference(toggle(context, Settings.SHOW_CODEC_IN_VIDEO_MENU,
                L10n.t("Adds a live Codec row inside the video's More menu showing AV1/VP9/H.264 and audio codec. Tap it for full details.")));
        Toggle overlayToggle = toggle(context, Settings.SHOW_CODEC_OVERLAY,
                L10n.t("Shows a small draggable badge over Facebook displaying the active video codec, resolution, bitrate, and audio codec. Tap it for full details."));
        overlayToggle.setOnPreferenceChangeListener((pref, newVal) -> {
            if (newVal instanceof Boolean) {
                Settings.SHOW_CODEC_OVERLAY.save((Boolean) newVal);
                CodecOverlay.refresh();
            }
            return true;
        });
        section.addPreference(overlayToggle);
        section.addPreference(toggle(context, Settings.TRACK_CODEC_HISTORY,
                L10n.t("Keeps the last 25 played video and audio codec entries in memory so you can inspect them below.")));
        section.addPreference(CodecInspectorScreen.row(page, context));
        section.addPreference(actionRow(context, "action_preset_restore",
                L10n.t("Restore defaults"),
                L10n.t("Turns off resolution lock, video/audio codec filters, and resets choices in Your modifications."),
                () -> page.show(new AlertDialog.Builder(context)
                        .setTitle(L10n.t("Restore defaults"))
                        .setMessage(L10n.t("Reset all resolution and codec settings in Your modifications back to default?"))
                        .setPositiveButton(L10n.t("Restore"), (d, w) -> {
                            Settings.DEFAULT_PLAYBACK_QUALITY.save(false);
                            Settings.LIMIT_MANIFEST_RESOLUTION.save(false);
                            Settings.PLAYBACK_QUALITY.save(PlaybackQuality.AUTO);
                            Settings.QUALITY_FALLBACK.save(QualityFallback.PREFER_LOWER);
                            Settings.DATA_SAVER_MANIFEST.save(false);
                            Settings.PREFERRED_VIDEO_CODEC.save(VideoCodecChoice.AUTO);
                            Settings.AUDIO_CODEC_FILTER.save(false);
                            Settings.PREFERRED_AUDIO_CODEC.save(AudioCodecChoice.AUTO);
                            Settings.AUDIO_BITRATE_CAP.save(AudioBitrateCap.AUTO);
                            Settings.SHOW_CODEC_OVERLAY.save(false);
                            Settings.SHOW_CODEC_IN_VIDEO_MENU.save(true);
                            Settings.TRACK_CODEC_HISTORY.save(true);
                            Settings.DATA_USAGE_MENU_ROW.save(true);
                            Settings.SHOW_HEADER_DATA_USAGE.save(true);
                            DataBudgetTracker.resetToday();
                            CodecOverlay.refresh();
                            page.refreshSwitches();
                            Preference qToggle = page.findPreference("ym_quick_" + Settings.DEFAULT_PLAYBACK_QUALITY.key);
                            if (qToggle instanceof android.preference.TwoStatePreference) {
                                ((android.preference.TwoStatePreference) qToggle).setChecked(false);
                            }
                            Preference qEnum = page.findPreference("ym_enum_" + Settings.PLAYBACK_QUALITY.key);
                            if (qEnum instanceof InlineEnumRow) {
                                ((InlineEnumRow<?>) qEnum).showSummary();
                            }
                            ToastText.show(context, L10n.t("Defaults restored. Restart Facebook."), Toast.LENGTH_LONG);
                        })
                        .setNegativeButton(L10n.t("Cancel"), null))));
    }

    private static Preference linkedToggle(HushfacebookPreferenceFragment page, Context context,
                                           BooleanSetting setting, String summary) {
        Toggle sw = new Toggle(context);
        sw.setKey("ym_quick_" + setting.key);
        sw.setPersistent(false);
        sw.setTitle(SwitchLabels.title(setting));
        sw.setSummary(summary);
        sw.setChecked(setting.savedValue());
        sw.setOnPreferenceChangeListener((pref, newVal) -> {
            if (newVal instanceof Boolean) {
                boolean enabled = (Boolean) newVal;
                setting.save(enabled);
                Preference original = page.findPreference(setting.key);
                if (original instanceof android.preference.TwoStatePreference) {
                    ((android.preference.TwoStatePreference) original).setChecked(enabled);
                }
            }
            return true;
        });
        return sw;
    }

    private static Preference actionRow(Context context, String key, String title, String summary, Runnable onClick) {
        Row row = new Row(context);
        row.setKey(key);
        row.setPersistent(false);
        row.setTitle(title);
        row.setSummary(summary);
        row.setOnPreferenceClickListener(ignored -> {
            onClick.run();
            return true;
        });
        return row;
    }

    private static <E extends Enum<E>> ListPreference inlineEnumRow(HushfacebookPreferenceFragment page,
                                                                    Context context,
                                                                    EnumSetting<E> setting,
                                                                    String title,
                                                                    E[] values,
                                                                    Function<E, String> labelFn,
                                                                    Function<E, String> summaryFn) {
        InlineEnumRow<E> row = new InlineEnumRow<>(page, context, setting, values, labelFn, summaryFn);
        row.setKey("ym_enum_" + setting.key);
        row.setPersistent(false);
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setNegativeButtonText(L10n.t("Cancel"));
        CharSequence[] entries = new CharSequence[values.length];
        CharSequence[] entryValues = new CharSequence[values.length];
        for (int i = 0; i < values.length; i++) {
            entries[i] = labelFn.apply(values[i]);
            entryValues[i] = values[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(entryValues);
        row.setValue(setting.savedValue().name());
        row.showSummary();
        return row;
    }

    private static <E extends Enum<E>> ListPreference enumRow(HushfacebookPreferenceFragment page,
                                                              Context context,
                                                              EnumSetting<E> setting,
                                                              String title,
                                                              E[] values,
                                                              Function<E, String> labelFn,
                                                              Function<E, String> summaryFn,
                                                              @androidx.annotation.Nullable java.util.function.Consumer<E> onSelected) {
        DataEnumRow<E> row = new DataEnumRow<>(context, setting, values, labelFn, summaryFn, onSelected);
        row.setKey(setting.key);
        row.setTitle(title);
        row.setDialogTitle(title);
        row.setNegativeButtonText(L10n.t("Cancel"));
        CharSequence[] entries = new CharSequence[values.length];
        CharSequence[] entryValues = new CharSequence[values.length];
        for (int i = 0; i < values.length; i++) {
            entries[i] = labelFn.apply(values[i]);
            entryValues[i] = values[i].name();
        }
        row.setEntries(entries);
        row.setEntryValues(entryValues);
        row.setValue(setting.savedValue().name());
        row.showSummary();
        return row;
    }

    static final class InlineEnumRow<E extends Enum<E>> extends ListPreference {
        private final EnumSetting<E> setting;
        private final Function<E, String> labelFn;
        private final Function<E, String> summaryFn;

        InlineEnumRow(HushfacebookPreferenceFragment page, Context context, EnumSetting<E> setting, E[] values,
                      Function<E, String> labelFn, Function<E, String> summaryFn) {
            super(context);
            this.setting = setting;
            this.labelFn = labelFn;
            this.summaryFn = summaryFn;
            setOnPreferenceChangeListener((pref, newValue) -> {
                if (newValue instanceof String) {
                    for (E v : values) {
                        if (v.name().equals(newValue)) {
                            setting.save(v);
                            setValue(v.name());
                            setSummary(formatWithCurrent(labelFn.apply(v), summaryFn.apply(v)));
                            Preference original = page.findPreference(setting.key);
                            if (original instanceof ListPreference) {
                                ((ListPreference) original).setValue(v.name());
                            }
                            return true;
                        }
                    }
                }
                return false;
            });
        }

        void showSummary() {
            E current = setting.savedValue();
            setValue(current.name());
            setSummary(formatWithCurrent(labelFn.apply(current), summaryFn.apply(current)));
        }
    }

    static final class DataEnumRow<E extends Enum<E>> extends ListPreference {
        private final EnumSetting<E> setting;
        private final Function<E, String> labelFn;
        private final Function<E, String> summaryFn;

        DataEnumRow(Context context, EnumSetting<E> setting, E[] values,
                    Function<E, String> labelFn, Function<E, String> summaryFn,
                    @androidx.annotation.Nullable java.util.function.Consumer<E> onSelected) {
            super(context);
            this.setting = setting;
            this.labelFn = labelFn;
            this.summaryFn = summaryFn;
            setOnPreferenceChangeListener((pref, newValue) -> {
                if (newValue instanceof String) {
                    for (E v : values) {
                        if (v.name().equals(newValue)) {
                            setting.save(v);
                            setValue(v.name());
                            setSummary(formatWithCurrent(labelFn.apply(v), summaryFn.apply(v)));
                            if (onSelected != null) onSelected.accept(v);
                            return true;
                        }
                    }
                }
                return false;
            });
        }

        void showSummary() {
            E current = setting.savedValue();
            setValue(current.name());
            setSummary(formatWithCurrent(labelFn.apply(current), summaryFn.apply(current)));
        }
    }

    private static String formatWithCurrent(String label, String detail) {
        return L10n.f("Current: %1$s", label) + " — " + detail;
    }

    // ---------------------------------------------------------------- Labels & summaries

    static String fallbackLabel(QualityFallback rule) {
        switch (rule) {
            case PREFER_LOWER: return L10n.t("Prefer slightly lower (saves data)");
            case NEAREST_LOWER_TIE: return L10n.t("Nearest (prefer lower on tie)");
            case PREFER_HIGHER: return L10n.t("Prefer slightly higher");
            case NEAREST_HIGHER_TIE: return L10n.t("Nearest (prefer higher on tie)");
            case CAP_ONLY: return L10n.t("Strict cap (never higher if lower exists)");
            default: return L10n.t("Prefer slightly lower (saves data)");
        }
    }

    static String fallbackSummary(QualityFallback rule) {
        switch (rule) {
            case PREFER_LOWER: return L10n.t("If 360p is missing, picks the closest quality below it (e.g. 270p or 240p), otherwise the lowest above.");
            case NEAREST_LOWER_TIE: return L10n.t("Picks whichever quality is numerically closest to your target, choosing the lower one on a tie.");
            case PREFER_HIGHER: return L10n.t("If the exact quality is missing, picks the closest one above it first, otherwise the highest below.");
            case NEAREST_HIGHER_TIE: return L10n.t("Picks whichever quality is numerically closest to your target, choosing the higher one on a tie.");
            case CAP_ONLY: return L10n.t("Never exceeds your target quality whenever any lower resolution is offered.");
            default: return L10n.t("If 360p is missing, picks the closest quality below it (e.g. 270p or 240p), otherwise the lowest above.");
        }
    }

    static String videoCodecLabel(VideoCodecChoice choice) {
        switch (choice) {
            case LOWEST_BANDWIDTH: return L10n.t("Most data-saving (lowest bitrate)");
            case AV1_FIRST: return L10n.f("%1$s (best saving)", L10n.isolate("AV1 → VP9 → H.265 → H.264"));
            case VP9_FIRST: return L10n.isolate("VP9 → AV1 → H.265 → H.264");
            case HEVC_FIRST: return L10n.isolate("H.265 → AV1 → VP9 → H.264");
            case AVC_FIRST: return L10n.f("%1$s (most compatible)", L10n.isolate("H.264 → VP9 → H.265 → AV1"));
            case VP8_FIRST: return L10n.isolate("VP8 → H.264 → VP9 → H.265 → AV1");
            case MODERN_ONLY: return L10n.f("%1$s (modern first)", L10n.isolate("AV1 / VP9"));
            case AV1_ONLY: return L10n.f("%1$s only (safe fallback)", L10n.isolate("AV1"));
            case VP9_ONLY: return L10n.f("%1$s only (safe fallback)", L10n.isolate("VP9"));
            case HEVC_ONLY: return L10n.f("%1$s only (safe fallback)", L10n.isolate("H.265"));
            case AVC_ONLY: return L10n.f("%1$s only (safe fallback)", L10n.isolate("H.264"));
            case AUTO:
            default: return L10n.t("Facebook's choice");
        }
    }

    static String videoCodecSummary(VideoCodecChoice choice) {
        switch (choice) {
            case LOWEST_BANDWIDTH: return L10n.t("Ignores codec name and picks whichever stream uses the fewest kilobits per second.");
            case AV1_FIRST: return L10n.f("Prefers %1$s first, then falls back to %2$s, %3$s, and %4$s.",
                    L10n.isolate("AV1"), L10n.isolate("VP9"), L10n.isolate("H.265"), L10n.isolate("H.264"));
            case VP9_FIRST: return L10n.f("Prefers %1$s first, then falls back to %2$s, %3$s, and %4$s.",
                    L10n.isolate("VP9"), L10n.isolate("AV1"), L10n.isolate("H.265"), L10n.isolate("H.264"));
            case HEVC_FIRST: return L10n.f("Prefers %1$s first, then falls back to %2$s, %3$s, and %4$s.",
                    L10n.isolate("H.265"), L10n.isolate("AV1"), L10n.isolate("VP9"), L10n.isolate("H.264"));
            case AVC_FIRST: return L10n.f("Prefers %1$s first for older phones and lower battery use.", L10n.isolate("H.264"));
            case VP8_FIRST: return L10n.f("Prefers %1$s first, then falls back safely to %2$s, %3$s, %4$s, and %5$s.",
                    L10n.isolate("VP8"), L10n.isolate("H.264"), L10n.isolate("VP9"), L10n.isolate("H.265"), L10n.isolate("AV1"));
            case MODERN_ONLY: return L10n.f("Uses %1$s or %2$s whenever available, falling back safely if missing.",
                    L10n.isolate("AV1"), L10n.isolate("VP9"));
            case AV1_ONLY: return L10n.f("Picks %1$s whenever offered, falling back safely only if missing.", L10n.isolate("AV1"));
            case VP9_ONLY: return L10n.f("Picks %1$s whenever offered, falling back safely only if missing.", L10n.isolate("VP9"));
            case HEVC_ONLY: return L10n.f("Picks %1$s whenever offered, falling back safely only if missing.", L10n.isolate("H.265"));
            case AVC_ONLY: return L10n.f("Picks %1$s whenever offered, falling back safely only if missing.", L10n.isolate("H.264"));
            case AUTO:
            default: return L10n.t("Lets Facebook pick the video codec.");
        }
    }

    static String audioCodecLabel(AudioCodecChoice choice) {
        switch (choice) {
            case LOWEST_BITRATE: return L10n.t("Most data-saving (lowest audio bitrate)");
            case OPUS_FIRST: return L10n.f("%1$s (best saving)", L10n.isolate("Opus → xHE-AAC → HE-AAC → AAC-LC"));
            case XHE_AAC_FIRST: return L10n.isolate("xHE-AAC → HE-AAC → Opus → AAC-LC");
            case HE_AAC_V2_FIRST: return L10n.isolate("HE-AAC v2 → HE-AAC v1 → xHE-AAC → Opus");
            case HE_AAC_V1_FIRST: return L10n.isolate("HE-AAC v1 → HE-AAC v2 → xHE-AAC → Opus");
            case AAC_FIRST: return L10n.f("%1$s (most compatible)", L10n.isolate("AAC-LC → HE-AAC → Opus"));
            case OPUS_ONLY: return L10n.f("%1$s only (safe fallback)", L10n.isolate("Opus"));
            case AAC_ONLY: return L10n.f("%1$s only (safe fallback)", L10n.isolate("AAC"));
            case AUTO:
            default: return L10n.t("Facebook's choice");
        }
    }

    static String audioCodecSummary(AudioCodecChoice choice) {
        switch (choice) {
            case LOWEST_BITRATE: return L10n.t("Picks the smallest audio track available per language.");
            case OPUS_FIRST: return L10n.f("Prefers %1$s for crisp voice at the lowest data usage, then %2$s and %3$s.",
                    L10n.isolate("Opus"), L10n.isolate("HE-AAC"), L10n.isolate("AAC-LC"));
            case XHE_AAC_FIRST: return L10n.f("Prefers %1$s first, then %2$s, %3$s, and %4$s.",
                    L10n.isolate("xHE-AAC"), L10n.isolate("HE-AAC"), L10n.isolate("Opus"), L10n.isolate("AAC-LC"));
            case HE_AAC_V2_FIRST: return L10n.f("Prefers %1$s first, then %2$s, %3$s, and %4$s.",
                    L10n.isolate("HE-AAC v2"), L10n.isolate("HE-AAC v1"), L10n.isolate("xHE-AAC"), L10n.isolate("Opus"));
            case HE_AAC_V1_FIRST: return L10n.f("Prefers %1$s first, then %2$s, %3$s, and %4$s.",
                    L10n.isolate("HE-AAC v1"), L10n.isolate("HE-AAC v2"), L10n.isolate("xHE-AAC"), L10n.isolate("Opus"));
            case AAC_FIRST: return L10n.f("Prefers %1$s first for maximum device compatibility.", L10n.isolate("AAC-LC"));
            case OPUS_ONLY: return L10n.f("Picks %1$s whenever offered, falling back safely only if missing.", L10n.isolate("Opus"));
            case AAC_ONLY: return L10n.f("Picks %1$s whenever offered, falling back safely only if missing.", L10n.isolate("AAC"));
            case AUTO:
            default: return L10n.t("Lets Facebook pick the audio codec.");
        }
    }

    static String audioBitrateLabel(AudioBitrateCap cap) {
        switch (cap) {
            case LOWEST: return L10n.t("Lowest available");
            case KBPS_32: return L10n.isolate("32 kbps");
            case KBPS_48: return L10n.isolate("48 kbps");
            case KBPS_64: return L10n.isolate("64 kbps");
            case KBPS_96: return L10n.isolate("96 kbps");
            case KBPS_128: return L10n.isolate("128 kbps");
            case AUTO:
            default: return L10n.t("No limit");
        }
    }

    static String audioBitrateSummary(AudioBitrateCap cap) {
        if (cap == AudioBitrateCap.AUTO) return L10n.t("Keeps any audio bitrate Facebook provides.");
        if (cap == AudioBitrateCap.LOWEST) return L10n.t("Always keeps the smallest audio bitrate per language.");
        return L10n.f("Caps audio tracks at %1$s (or the lowest available if all are higher).", L10n.isolate(cap.fileValue));
    }
}
