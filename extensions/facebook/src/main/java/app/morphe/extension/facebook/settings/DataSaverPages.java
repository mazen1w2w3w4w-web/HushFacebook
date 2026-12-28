/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.category;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.info;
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
import app.morphe.extension.facebook.media.BufferSize;
import app.morphe.extension.facebook.media.CodecOverlay;
import app.morphe.extension.facebook.media.CodecSelectionMode;
import app.morphe.extension.facebook.media.DailyDataLimit;
import app.morphe.extension.facebook.media.DataBudgetTracker;
import app.morphe.extension.facebook.media.FpsCap;
import app.morphe.extension.facebook.media.NetworkScope;
import app.morphe.extension.facebook.media.OverlayPosition;
import app.morphe.extension.facebook.media.PlaybackQuality;
import app.morphe.extension.facebook.media.PrefetchBurstLimit;
import app.morphe.extension.facebook.media.PrefetchGuard;
import app.morphe.extension.facebook.media.QualityFallback;
import app.morphe.extension.facebook.media.SurfaceQuality;
import app.morphe.extension.facebook.media.VideoCodecChoice;
import app.morphe.extension.facebook.misc.AntiAddictionGuard;
import app.morphe.extension.facebook.misc.DailyOpensLimit;
import app.morphe.extension.facebook.misc.DailyReelsLimit;
import app.morphe.extension.facebook.misc.SessionReminder;
import app.morphe.extension.facebook.settings.SettingsRows.Row;
import app.morphe.extension.facebook.settings.SettingsRows.Toggle;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.ToastText;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.EnumSetting;

/**
 * Top-level "Your modifications" (تعديلاتك) page: collects every custom setting in one place with
 * individual ON/OFF switches and inline quality/codec pickers (no bundled Dad profile).
 */
@SuppressWarnings("deprecation")
final class DataSaverPages {
    private DataSaverPages() {
    }

    static void dataSaver(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
                          Set<PatchFamily> build) {
        PreferenceCategory section = category(screen, L10n.t("Your modifications"));

        // ---------------------------------------------------------------- 1. Data usage & budget
        subheading(section, L10n.t("Today's usage and savings"));
        String statsSummary = L10n.f(
                "Data today: %1$s (this session: %2$s). Estimated savings: %3$d%% (%4$d skipped tracks). "
                        + "Opens today: %5$d. Videos loaded today: %6$d. Burst throttled: %7$d.",
                L10n.isolate(DataBudgetTracker.formatBytes(DataBudgetTracker.todayTotalBytes())),
                L10n.isolate(DataBudgetTracker.formatBytes(DataBudgetTracker.sessionTotalBytes())),
                DataBudgetTracker.todayAverageSavedPercent(),
                DataBudgetTracker.todaySkippedRenditions(),
                AntiAddictionGuard.todayOpens(),
                AntiAddictionGuard.todayVideos(),
                PrefetchGuard.throttledCount());
        section.addPreference(info(context, L10n.t("Data and focus summary"), statsSummary));
        section.addPreference(DataUsageScreen.row(page, context));
        section.addPreference(toggle(context, Settings.DATA_USAGE_MENU_ROW,
                L10n.t("Shows today's data usage row right beside Hushfacebook settings in Facebook's Menu.")));
        section.addPreference(toggle(context, Settings.SHOW_HEADER_DATA_USAGE,
                L10n.t("Shows a clickable today's usage pill at the top of Hushfacebook's settings screen.")));
        section.addPreference(enumRow(context, Settings.DAILY_DATA_LIMIT,
                L10n.t("Daily data budget warning"),
                DailyDataLimit.values(),
                DataSaverPages::dataLimitLabel,
                DataSaverPages::dataLimitSummary));
        section.addPreference(toggle(context, Settings.DAILY_DATA_AUTO_EXTREME,
                L10n.t("When the daily data budget is hit, automatically switch videos to lowest quality, 32 kbps audio, and single-track mode.")));
        section.addPreference(actionRow(context, "action_data_reset_counters",
                L10n.t("Reset today's counters"),
                L10n.t("Clears today's data, video, open, and savings counters."),
                () -> {
                    DataBudgetTracker.resetToday();
                    AntiAddictionGuard.resetToday();
                    ToastText.show(context, L10n.t("Today's counters cleared."), Toast.LENGTH_SHORT);
                }));

        // ---------------------------------------------------------------- 2. Codec inspection
        subheading(section, L10n.t("Codec inspector"));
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
        section.addPreference(toggle(context, Settings.CODEC_OVERLAY_SHOW_DATA,
                L10n.t("Includes today's Facebook data usage inside the live codec badge.")));
        section.addPreference(enumRow(context, Settings.CODEC_OVERLAY_POSITION,
                L10n.t("Codec badge position"),
                OverlayPosition.values(),
                DataSaverPages::overlayPosLabel,
                DataSaverPages::overlayPosSummary));
        section.addPreference(toggle(context, Settings.TRACK_CODEC_HISTORY,
                L10n.t("Keeps the last 25 played video and audio codec entries in memory so you can inspect them below.")));
        section.addPreference(CodecInspectorScreen.row(page, context));

        // ---------------------------------------------------------------- 3. Video quality (keeps all qualities visible)
        subheading(section, L10n.t("Video quality"));
        if (build.contains(PatchFamily.PLAYBACK_QUALITY)) {
            section.addPreference(linkedToggle(page, context, Settings.DEFAULT_PLAYBACK_QUALITY,
                    L10n.t("Starts videos at your chosen default quality while keeping every quality visible in Facebook's Quality menu.")));
            section.addPreference(inlineEnumRow(page, context, Settings.PLAYBACK_QUALITY,
                    L10n.t("Default quality"),
                    PlaybackQuality.values(),
                    HushfacebookPreferenceFragment::playbackQualityLabel,
                    HushfacebookPreferenceFragment::playbackQualitySummary));
            section.addPreference(enumRow(context, Settings.QUALITY_FALLBACK,
                    L10n.t("Missing resolution fallback"),
                    QualityFallback.values(),
                    DataSaverPages::fallbackLabel,
                    DataSaverPages::fallbackSummary));
            section.addPreference(enumRow(context, Settings.NETWORK_SCOPE,
                    L10n.t("When to enforce Data Saver"),
                    NetworkScope.values(),
                    DataSaverPages::networkScopeLabel,
                    DataSaverPages::networkScopeSummary));
            section.addPreference(inlineEnumRow(page, context, Settings.WIFI_PLAYBACK_QUALITY,
                    L10n.t("Wi-Fi target quality"),
                    PlaybackQuality.values(),
                    HushfacebookPreferenceFragment::playbackQualityLabel,
                    HushfacebookPreferenceFragment::playbackQualitySummary));
            section.addPreference(inlineEnumRow(page, context, Settings.REELS_PLAYBACK_QUALITY,
                    L10n.t("Reels quality"),
                    SurfaceQuality.values(),
                    c -> c.quality == null ? L10n.t("Same as default")
                            : HushfacebookPreferenceFragment.playbackQualityLabel(c.quality),
                    c -> HushfacebookPreferenceFragment.surfaceQualitySummary(c, true)));
            section.addPreference(inlineEnumRow(page, context, Settings.STORIES_PLAYBACK_QUALITY,
                    L10n.t("Stories quality"),
                    SurfaceQuality.values(),
                    c -> c.quality == null ? L10n.t("Same as default")
                            : HushfacebookPreferenceFragment.playbackQualityLabel(c.quality),
                    c -> HushfacebookPreferenceFragment.surfaceQualitySummary(c, false)));
        }

        // ---------------------------------------------------------------- 4. Video & audio codecs and manifest filter
        subheading(section, L10n.t("Video and audio codecs"));
        section.addPreference(toggle(context, Settings.DATA_SAVER_MANIFEST,
                L10n.t("Enables codec, FPS, and bitrate filtering on DASH manifests. Keeps every resolution visible unless resolution limiting or single-track lock is turned on below.")));
        section.addPreference(enumRow(context, Settings.PREFERRED_VIDEO_CODEC,
                L10n.t("Preferred video codec"),
                VideoCodecChoice.values(),
                DataSaverPages::videoCodecLabel,
                DataSaverPages::videoCodecSummary));
        section.addPreference(enumRow(context, Settings.CODEC_SELECTION_MODE,
                L10n.t("Quality vs codec priority"),
                CodecSelectionMode.values(),
                DataSaverPages::selectionModeLabel,
                DataSaverPages::selectionModeSummary));
        section.addPreference(toggle(context, Settings.SKIP_VP8,
                L10n.t("Skips inefficient VP8 streams whenever AV1, VP9, H.265, or H.264 is available.")));
        section.addPreference(enumRow(context, Settings.FPS_CAP,
                L10n.t("Maximum frame rate"),
                FpsCap.values(),
                DataSaverPages::fpsCapLabel,
                DataSaverPages::fpsCapSummary));
        section.addPreference(toggle(context, Settings.PREFER_LOWEST_BITRATE,
                L10n.t("When a video offers multiple bitrates at the same resolution and codec, pick the smallest one.")));
        section.addPreference(toggle(context, Settings.LIMIT_MANIFEST_RESOLUTION,
                L10n.t("Also strips other resolutions out of the manifest to match your target quality. Warning: removes other qualities from Facebook's Quality menu.")));
        section.addPreference(toggle(context, Settings.SINGLE_TRACK_MANIFEST,
                L10n.t("Locks each filtered manifest to one video track (and one audio track per language). Warning: hides other qualities from Facebook's Quality menu.")));
        if (build.contains(PatchFamily.HDR_BRIGHTNESS)) {
            section.addPreference(linkedToggle(page, context, Settings.PREFER_SDR_RENDITIONS,
                    L10n.t("Skips heavier HDR streams when an SDR version exists at the same size.")));
        }
        section.addPreference(enumRow(context, Settings.PREFERRED_AUDIO_CODEC,
                L10n.t("Preferred audio codec"),
                AudioCodecChoice.values(),
                DataSaverPages::audioCodecLabel,
                DataSaverPages::audioCodecSummary));
        section.addPreference(enumRow(context, Settings.AUDIO_BITRATE_CAP,
                L10n.t("Maximum audio bitrate"),
                AudioBitrateCap.values(),
                DataSaverPages::audioBitrateLabel,
                DataSaverPages::audioBitrateSummary));

        // ---------------------------------------------------------------- 5. Buffer & prefetch limits
        subheading(section, L10n.t("Buffering and prefetch control"));
        if (build.contains(PatchFamily.VIDEO_BUFFER)) {
            section.addPreference(inlineEnumRow(page, context, Settings.VIDEO_BUFFER,
                    L10n.t("Video buffer"),
                    BufferSize.values(),
                    HushfacebookPreferenceFragment::videoBufferLabel,
                    HushfacebookPreferenceFragment::videoBufferSummary));
        }
        section.addPreference(enumRow(context, Settings.PREFETCH_BURST_LIMIT,
                L10n.t("Preload burst guard"),
                PrefetchBurstLimit.values(),
                DataSaverPages::prefetchLimitLabel,
                DataSaverPages::prefetchLimitSummary));
        section.addPreference(enumRow(context, Settings.PREFETCH_BURST_QUALITY,
                L10n.t("Burst-prefetched video quality"),
                PlaybackQuality.values(),
                HushfacebookPreferenceFragment::playbackQualityLabel,
                q -> L10n.f("Extra prefetched videos inside a burst drop to %1$s and 1 track.",
                        L10n.isolate(HushfacebookPreferenceFragment.playbackQualityLabel(q)))));
        if (build.contains(PatchFamily.RETURN_REFRESH)) {
            section.addPreference(linkedToggle(page, context, Settings.BLOCK_RETURN_REFRESH,
                    L10n.t("Stops Facebook from re-downloading the feed automatically whenever you return to the app.")));
        }
        if (build.contains(PatchFamily.PHOTO_DOWNLOAD)) {
            section.addPreference(linkedToggle(page, context, Settings.FULL_SIZE_PHOTOS,
                    L10n.t("Loads photos at maximum size. Leave off to save mobile data.")));
        }

        // ---------------------------------------------------------------- 6. Focus & anti-addiction (all individual switches)
        subheading(section, L10n.t("Anti-addiction and calmer feed"));
        section.addPreference(enumRow(context, Settings.DAILY_REELS_LIMIT,
                L10n.t("Daily video & reel limit"),
                DailyReelsLimit.values(),
                DataSaverPages::reelsLimitLabel,
                DataSaverPages::reelsLimitSummary));
        section.addPreference(enumRow(context, Settings.DAILY_OPENS_LIMIT,
                L10n.t("Daily app open limit"),
                DailyOpensLimit.values(),
                DataSaverPages::opensLimitLabel,
                DataSaverPages::opensLimitSummary));
        section.addPreference(enumRow(context, Settings.SESSION_REMINDER,
                L10n.t("Session time reminder"),
                SessionReminder.values(),
                DataSaverPages::reminderLabel,
                DataSaverPages::reminderSummary));
        addIfBuilt(page, section, context, build, PatchFamily.TAP_TO_PLAY, Settings.TAP_TO_PLAY,
                L10n.t("Stops videos and reels from playing automatically while scrolling. Huge data and attention saver."));
        addIfBuilt(page, section, context, build, PatchFamily.TAP_TO_PLAY, Settings.TAP_TO_PLAY_STORIES,
                L10n.t("Video stories wait until you hold them to play."));
        addIfBuilt(page, section, context, build, PatchFamily.TAP_TO_PLAY, Settings.TAP_TO_PLAY_SEARCH,
                L10n.t("Search result videos wait for your tap before loading."));
        addIfBuilt(page, section, context, build, PatchFamily.FEED_REELS, Settings.HIDE_FEED_REELS,
                L10n.t("Removes addictive Reels carousels from the Home news feed."));
        addIfBuilt(page, section, context, build, PatchFamily.REELS_TAB, Settings.HIDE_REELS_TAB,
                L10n.t("Removes the Reels/Video tab from the navigation bar after a restart."));
        addIfBuilt(page, section, context, build, PatchFamily.REELS_TAB_DOT, Settings.HIDE_REELS_TAB_DOT,
                L10n.t("Removes the attention-grabbing dot and badge from the Reels tab."));
        addIfBuilt(page, section, context, build, PatchFamily.TAB_BADGES, Settings.HIDE_TAB_SPARKLES,
                L10n.t("Removes glowing blue sparkles from navigation tabs."));
        addIfBuilt(page, section, context, build, PatchFamily.REEL_DECLUTTER, Settings.PLAY_REELS_ONCE,
                L10n.t("Stops reels from looping endlessly and wasting data."));
        addIfBuilt(page, section, context, build, PatchFamily.REEL_DECLUTTER, Settings.HIDE_UP_NEXT,
                L10n.t("Removes the Up Next autoplay bar under opened videos."));
        addIfBuilt(page, section, context, build, PatchFamily.REEL_DECLUTTER, Settings.FEED_VIDEOS_ALONE,
                L10n.t("Videos tapped in the feed open by themselves with no swipe feed after them."));
        addIfBuilt(page, section, context, build, PatchFamily.REEL_DECLUTTER, Settings.SHARED_REELS_ALONE,
                L10n.t("Shared reel links play one video only, with nothing to swipe to after."));
        addIfBuilt(page, section, context, build, PatchFamily.REEL_DECLUTTER, Settings.FOLLOWED_REELS_ONLY,
                L10n.t("Shows only reels from people and Pages you follow."));
        addIfBuilt(page, section, context, build, PatchFamily.REEL_DECLUTTER, Settings.HIDE_REEL_THREADS_CARDS,
                L10n.t("Hides Threads and Meta promo cards between reels."));
        addIfBuilt(page, section, context, build, PatchFamily.REEL_DECLUTTER, Settings.HIDE_REEL_POST_CARDS,
                L10n.t("Hides suggested post carousels between reels."));
        addIfBuilt(page, section, context, build, PatchFamily.REEL_DECLUTTER, Settings.HIDE_REEL_SEARCH_PILL,
                L10n.t("Hides search suggestion pills under reel captions."));
        addIfBuilt(page, section, context, build, PatchFamily.REEL_DECLUTTER, Settings.HIDE_REEL_COUNTS,
                L10n.t("Hides like, comment, and share numbers on reels."));
        addIfBuilt(page, section, context, build, PatchFamily.REEL_PROMPTS, Settings.HIDE_REEL_PROMPTS,
                L10n.t("Hides \"Are you interested?\" prompts and interest surveys on reels."));
        addIfBuilt(page, section, context, build, PatchFamily.HDR_BRIGHTNESS, Settings.GRAY_REELS,
                L10n.t("Shows reels in black and white to make endless scrolling less tempting."));
        addIfBuilt(page, section, context, build, PatchFamily.HDR_BRIGHTNESS, Settings.REELS_MINUTES,
                L10n.t("Displays a small timer at the top of Reels showing minutes watched."));
        addIfBuilt(page, section, context, build, PatchFamily.REEL_WATCH_HISTORY, Settings.DONT_SEND_REEL_WATCH_HISTORY,
                L10n.t("Stops sending Facebook your reel watch duration and history so the algorithm profiles you less."));
        addIfBuilt(page, section, context, build, PatchFamily.KEEP_FEED_VIDEOS_MUTED, Settings.KEEP_FEED_VIDEOS_MUTED,
                L10n.t("Starts feed videos muted every time Facebook opens."));
        section.addPreference(linkedToggle(page, context, Settings.TAKE_BREAKS,
                L10n.t("Covers Home, Feeds, Video and Reels after your chosen browsing time so you take a break.")));
        section.addPreference(linkedToggle(page, context, Settings.OPENING_PAUSE,
                L10n.t("Shows a brief calming countdown before opening Facebook so you pause before scrolling.")));
        addIfBuilt(page, section, context, build, PatchFamily.SPONSORED_POSTS, Settings.HIDE_SPONSORED_POSTS,
                L10n.t("Hides sponsored ads in the news feed."));
        addIfBuilt(page, section, context, build, PatchFamily.SUGGESTED_POSTS, Settings.HIDE_SUGGESTED_POSTS,
                L10n.t("Hides suggested pages and promotional posts in the news feed."));
        addIfBuilt(page, section, context, build, PatchFamily.SPONSORED_REELS, Settings.HIDE_SPONSORED_REELS,
                L10n.t("Hides sponsored ads inside Reels."));
        if (build.contains(PatchFamily.START_TAB)) {
            addIfBuilt(page, section, context, build, PatchFamily.START_TAB, Settings.FOLLOWING_FEED_HOME,
                    L10n.t("Replaces the algorithmic Home feed with chronological posts from people you follow."));
        }

        // ---------------------------------------------------------------- 7. Language & reset
        subheading(section, L10n.t("Language and reset"));
        section.addPreference(HushfacebookPreferenceFragment.settingsLanguageRow(context));
        section.addPreference(actionRow(context, "action_preset_restore",
                L10n.t("Restore Facebook defaults"),
                L10n.t("Turns off all custom filters, codec locks, autoplay blocks, and daily limits."),
                () -> page.show(new AlertDialog.Builder(context)
                        .setTitle(L10n.t("Restore Facebook defaults"))
                        .setMessage(L10n.t("Turn off all data saver and focus overrides and return to Facebook's default playback?"))
                        .setPositiveButton(L10n.t("Restore"), (d, w) -> {
                            DataSaverPresets.restoreStockLike();
                            Settings.LIMIT_MANIFEST_RESOLUTION.save(false);
                            page.refreshSwitches();
                            ToastText.show(context, L10n.t("Facebook defaults restored. Restart Facebook."), Toast.LENGTH_LONG);
                        })
                        .setNegativeButton(L10n.t("Cancel"), null))));
    }

    private static void addIfBuilt(HushfacebookPreferenceFragment page, PreferenceCategory section, Context context,
                                   Set<PatchFamily> build, PatchFamily family, BooleanSetting setting, String summary) {
        if (build.contains(family)) {
            section.addPreference(linkedToggle(page, context, setting, summary));
        }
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

    /**
     * Inline non-persistent picker for settings owned by another page (avoids duplicate Preference
     * keys while letting the user pick quality/buffer directly inside Your modifications).
     */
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

    private static <E extends Enum<E>> ListPreference enumRow(Context context,
                                                              EnumSetting<E> setting,
                                                              String title,
                                                              E[] values,
                                                              Function<E, String> labelFn,
                                                              Function<E, String> summaryFn) {
        DataEnumRow<E> row = new DataEnumRow<>(context, setting, values, labelFn, summaryFn);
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
                            if (setting == Settings.CODEC_OVERLAY_POSITION) CodecOverlay.refresh();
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

    static String networkScopeLabel(NetworkScope scope) {
        switch (scope) {
            case ALL_NETWORKS: return L10n.t("All networks (Mobile data & Wi-Fi)");
            case MOBILE_DATA_ONLY: return L10n.t("Mobile data only");
            case SEPARATE_WIFI_QUALITY: return L10n.t("Separate quality on Wi-Fi");
            default: return L10n.t("All networks (Mobile data & Wi-Fi)");
        }
    }

    static String networkScopeSummary(NetworkScope scope) {
        switch (scope) {
            case ALL_NETWORKS: return L10n.t("Enforces your quality, codec, and buffer rules on both mobile data and Wi-Fi.");
            case MOBILE_DATA_ONLY: return L10n.t("Enforces Data Saver on metered mobile data and leaves Wi-Fi unrestricted.");
            case SEPARATE_WIFI_QUALITY: return L10n.t("Uses your main target quality on mobile data and Wi-Fi target quality on unmetered Wi-Fi.");
            default: return L10n.t("Enforces your quality, codec, and buffer rules on both mobile data and Wi-Fi.");
        }
    }

    static String videoCodecLabel(VideoCodecChoice choice) {
        switch (choice) {
            case AV1_FIRST: return L10n.f("%1$s (best saving)", L10n.isolate("AV1 → VP9 → H.265 → H.264"));
            case VP9_FIRST: return L10n.isolate("VP9 → AV1 → H.265 → H.264");
            case HEVC_FIRST: return L10n.isolate("H.265 → AV1 → VP9 → H.264");
            case AVC_FIRST: return L10n.f("%1$s (most compatible)", L10n.isolate("H.264 → VP9 → H.265 → AV1"));
            case MODERN_ONLY: return L10n.f("%1$s (modern first)", L10n.isolate("AV1 / VP9"));
            case LOWEST_BANDWIDTH: return L10n.t("Smallest file size (any codec)");
            case AUTO:
            default: return L10n.t("Facebook's choice");
        }
    }

    static String videoCodecSummary(VideoCodecChoice choice) {
        switch (choice) {
            case AV1_FIRST: return L10n.f("Prefers %1$s first, then falls back to %2$s, %3$s, and %4$s.",
                    L10n.isolate("AV1"), L10n.isolate("VP9"), L10n.isolate("H.265"), L10n.isolate("H.264"));
            case VP9_FIRST: return L10n.f("Prefers %1$s first, then falls back to %2$s, %3$s, and %4$s.",
                    L10n.isolate("VP9"), L10n.isolate("AV1"), L10n.isolate("H.265"), L10n.isolate("H.264"));
            case HEVC_FIRST: return L10n.f("Prefers %1$s first, then falls back to %2$s, %3$s, and %4$s.",
                    L10n.isolate("H.265"), L10n.isolate("AV1"), L10n.isolate("VP9"), L10n.isolate("H.264"));
            case AVC_FIRST: return L10n.f("Prefers %1$s first for older phones and lower battery use.", L10n.isolate("H.264"));
            case MODERN_ONLY: return L10n.f("Uses %1$s or %2$s whenever available, falling back safely if missing.",
                    L10n.isolate("AV1"), L10n.isolate("VP9"));
            case LOWEST_BANDWIDTH: return L10n.t("Ignores codec name and picks whichever stream uses the fewest kilobits per second.");
            case AUTO:
            default: return L10n.t("Lets Facebook pick the video codec.");
        }
    }

    static String selectionModeLabel(CodecSelectionMode mode) {
        switch (mode) {
            case QUALITY_FIRST: return L10n.t("Resolution first, then codec");
            case CODEC_FIRST: return L10n.t("Codec first, then resolution");
            case LOWEST_BITRATE: return L10n.t("Strictly lowest bitrate");
            default: return L10n.t("Resolution first, then codec");
        }
    }

    static String selectionModeSummary(CodecSelectionMode mode) {
        switch (mode) {
            case QUALITY_FIRST: return L10n.t("Matches your target resolution (e.g. 360p) first, then chooses the best codec inside it.");
            case CODEC_FIRST: return L10n.t("Picks AV1/VP9 first whenever available, then finds the closest resolution inside that codec.");
            case LOWEST_BITRATE: return L10n.t("Chooses the single smallest-bandwidth video stream at or below your target resolution.");
            default: return L10n.t("Matches your target resolution (e.g. 360p) first, then chooses the best codec inside it.");
        }
    }

    static String fpsCapLabel(FpsCap cap) {
        switch (cap) {
            case FPS_25: return L10n.isolate("25 fps");
            case FPS_30: return L10n.isolate("30 fps");
            case FPS_60: return L10n.isolate("60 fps");
            case AUTO:
            default: return L10n.t("No limit");
        }
    }

    static String fpsCapSummary(FpsCap cap) {
        if (cap == FpsCap.AUTO) return L10n.t("Allows any frame rate Facebook offers.");
        return L10n.f("Avoids higher frame rate streams above %1$s when a lower one exists.", L10n.isolate(cap.fileValue));
    }

    static String audioCodecLabel(AudioCodecChoice choice) {
        switch (choice) {
            case OPUS_FIRST: return L10n.f("%1$s (best saving)", L10n.isolate("Opus → xHE-AAC → HE-AAC → AAC-LC"));
            case HE_AAC_FIRST: return L10n.isolate("xHE-AAC → HE-AAC → Opus → AAC-LC");
            case AAC_FIRST: return L10n.f("%1$s (most compatible)", L10n.isolate("AAC-LC → HE-AAC → Opus"));
            case LOWEST_BITRATE: return L10n.t("Lowest audio bitrate (any codec)");
            case AUTO:
            default: return L10n.t("Facebook's choice");
        }
    }

    static String audioCodecSummary(AudioCodecChoice choice) {
        switch (choice) {
            case OPUS_FIRST: return L10n.f("Prefers %1$s for crisp voice at the lowest data usage, then %2$s and %3$s.",
                    L10n.isolate("Opus"), L10n.isolate("HE-AAC"), L10n.isolate("AAC-LC"));
            case HE_AAC_FIRST: return L10n.f("Prefers %1$s / %2$s first, then %3$s and %4$s.",
                    L10n.isolate("xHE-AAC"), L10n.isolate("HE-AAC"), L10n.isolate("Opus"), L10n.isolate("AAC-LC"));
            case AAC_FIRST: return L10n.f("Prefers %1$s first for maximum device compatibility.", L10n.isolate("AAC-LC"));
            case LOWEST_BITRATE: return L10n.t("Picks the smallest audio track available per language.");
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

    static String prefetchLimitLabel(PrefetchBurstLimit limit) {
        switch (limit) {
            case AFTER_1: return L10n.t("After 1 video in 10s");
            case AFTER_2: return L10n.t("After 2 videos in 10s");
            case AFTER_3: return L10n.t("After 3 videos in 10s");
            case AFTER_5: return L10n.t("After 5 videos in 10s");
            case OFF:
            default: return L10n.t("Off");
        }
    }

    static String prefetchLimitSummary(PrefetchBurstLimit limit) {
        if (limit == PrefetchBurstLimit.OFF) {
            return L10n.t("Facebook's burst preloading keeps your normal quality setting.");
        }
        return L10n.f("Throttles extra preloaded videos beyond %1$d in 10 seconds to minimum quality and tightens buffer to 2 seconds.",
                limit.maxFullManifests);
    }

    static String overlayPosLabel(OverlayPosition pos) {
        switch (pos) {
            case TOP_START: return L10n.t("Top start");
            case TOP_END: return L10n.t("Top end");
            case BOTTOM_START: return L10n.t("Bottom start");
            case BOTTOM_END: return L10n.t("Bottom end");
            default: return L10n.t("Top end");
        }
    }

    static String overlayPosSummary(OverlayPosition pos) {
        return L10n.f("Places the codec badge at %1$s. You can also drag it anywhere on screen.", overlayPosLabel(pos));
    }

    static String dataLimitLabel(DailyDataLimit limit) {
        if (limit == DailyDataLimit.OFF) return L10n.t("Off");
        return L10n.isolate(DataBudgetTracker.formatBytes(limit.bytes()));
    }

    static String dataLimitSummary(DailyDataLimit limit) {
        if (limit == DailyDataLimit.OFF) return L10n.t("Tracks today's usage without showing a budget warning.");
        return L10n.f("Warns at 80%% and 100%% of %1$s per day.", L10n.isolate(DataBudgetTracker.formatBytes(limit.bytes())));
    }

    static String reelsLimitLabel(DailyReelsLimit limit) {
        if (limit == DailyReelsLimit.OFF) return L10n.t("Off");
        return L10n.f("%1$d videos/day", limit.maxReels);
    }

    static String reelsLimitSummary(DailyReelsLimit limit) {
        if (limit == DailyReelsLimit.OFF) return L10n.t("No daily cap on videos and reels loaded.");
        return L10n.f("Shows a gentle break reminder after loading %1$d videos today.", limit.maxReels);
    }

    static String opensLimitLabel(DailyOpensLimit limit) {
        if (limit == DailyOpensLimit.OFF) return L10n.t("Off");
        return L10n.f("%1$d opens/day", limit.maxOpens);
    }

    static String opensLimitSummary(DailyOpensLimit limit) {
        if (limit == DailyOpensLimit.OFF) return L10n.t("No daily cap on opening Facebook.");
        return L10n.f("Shows a mindful reminder after opening Facebook %1$d times today.", limit.maxOpens);
    }

    static String reminderLabel(SessionReminder reminder) {
        if (reminder == SessionReminder.OFF) return L10n.t("Off");
        return L10n.f("Every %1$d min", reminder.minutes);
    }

    static String reminderSummary(SessionReminder reminder) {
        if (reminder == SessionReminder.OFF) return L10n.t("No periodic browsing timer toast.");
        return L10n.f("Shows a short toast every %1$d minutes while browsing.", reminder.minutes);
    }
}
