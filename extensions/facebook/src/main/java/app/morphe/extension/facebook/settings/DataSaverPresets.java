/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import app.morphe.extension.facebook.media.AudioBitrateCap;
import app.morphe.extension.facebook.media.AudioCodecChoice;
import app.morphe.extension.facebook.media.BufferSize;
import app.morphe.extension.facebook.media.CodecOverlay;
import app.morphe.extension.facebook.media.CodecSelectionMode;
import app.morphe.extension.facebook.media.DailyDataLimit;
import app.morphe.extension.facebook.media.FpsCap;
import app.morphe.extension.facebook.media.NetworkScope;
import app.morphe.extension.facebook.media.PlaybackQuality;
import app.morphe.extension.facebook.media.PrefetchBurstLimit;
import app.morphe.extension.facebook.media.QualityFallback;
import app.morphe.extension.facebook.media.SurfaceQuality;
import app.morphe.extension.facebook.media.VideoCodecChoice;
import app.morphe.extension.facebook.misc.BreakTimer;
import app.morphe.extension.facebook.misc.DailyOpensLimit;
import app.morphe.extension.facebook.misc.DailyReelsLimit;
import app.morphe.extension.facebook.misc.SessionReminder;

/**
 * One-tap smart profiles tuned for data saving and reducing addictive Facebook feeds.
 */
final class DataSaverPresets {
    private DataSaverPresets() {
    }

    /** Recommended smart saver mode: 360p, AV1->VP9, Opus 64k, 5s buffer, mindful anti-addiction. */
    static void applyDadSaver() {
        Settings.DATA_SAVER_MANIFEST.save(true);
        Settings.DEFAULT_PLAYBACK_QUALITY.save(true);
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.P360);
        Settings.REELS_PLAYBACK_QUALITY.save(SurfaceQuality.SAME);
        Settings.STORIES_PLAYBACK_QUALITY.save(SurfaceQuality.SAME);
        Settings.QUALITY_FALLBACK.save(QualityFallback.PREFER_LOWER);
        Settings.PREFERRED_VIDEO_CODEC.save(VideoCodecChoice.AV1_FIRST);
        Settings.CODEC_SELECTION_MODE.save(CodecSelectionMode.QUALITY_FIRST);
        Settings.SKIP_VP8.save(true);
        Settings.FPS_CAP.save(FpsCap.FPS_30);
        Settings.PREFER_LOWEST_BITRATE.save(true);
        Settings.SINGLE_TRACK_MANIFEST.save(true);
        Settings.PREFERRED_AUDIO_CODEC.save(AudioCodecChoice.OPUS_FIRST);
        Settings.AUDIO_BITRATE_CAP.save(AudioBitrateCap.KBPS_64);
        Settings.PREFER_SDR_RENDITIONS.save(true);
        Settings.VIDEO_BUFFER.save(BufferSize.FIVE_SECONDS);
        Settings.PREFETCH_BURST_LIMIT.save(PrefetchBurstLimit.AFTER_2);
        Settings.PREFETCH_BURST_QUALITY.save(PlaybackQuality.DATA_SAVER);
        Settings.NETWORK_SCOPE.save(NetworkScope.ALL_NETWORKS);
        Settings.TAP_TO_PLAY.save(true);
        Settings.TAP_TO_PLAY_STORIES.save(true);
        Settings.TAP_TO_PLAY_SEARCH.save(true);
        Settings.KEEP_FEED_VIDEOS_MUTED.save(true);
        Settings.HIDE_FEED_REELS.save(true);
        Settings.HIDE_REELS_TAB_DOT.save(true);
        Settings.HIDE_REEL_PROMPTS.save(true);
        Settings.HIDE_REEL_THREADS_CARDS.save(true);
        Settings.HIDE_REEL_POST_CARDS.save(true);
        Settings.HIDE_REEL_SEARCH_PILL.save(true);
        Settings.PLAY_REELS_ONCE.save(true);
        Settings.HIDE_UP_NEXT.save(true);
        Settings.FEED_VIDEOS_ALONE.save(true);
        Settings.SHARED_REELS_ALONE.save(true);
        Settings.DONT_SEND_REEL_WATCH_HISTORY.save(true);
        Settings.BLOCK_RETURN_REFRESH.save(true);
        Settings.HIDE_TAB_SPARKLES.save(true);
        Settings.REELS_MINUTES.save(true);
        Settings.TAKE_BREAKS.save(true);
        Settings.BREAK_AFTER.save(BreakTimer.Use.THIRTY_MINUTES);
        Settings.BREAK_LENGTH.save(BreakTimer.Length.FIVE_MINUTES);
        Settings.FULL_SIZE_PHOTOS.save(false);
        CodecOverlay.refresh();
    }

    /** Extreme saver mode for tight mobile data caps: lowest/240p, 2s buffer, 32k audio, strict limits. */
    static void applyExtremeSaver() {
        applyDadSaver();
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.P240);
        Settings.CODEC_SELECTION_MODE.save(CodecSelectionMode.LOWEST_BITRATE);
        Settings.FPS_CAP.save(FpsCap.FPS_25);
        Settings.AUDIO_BITRATE_CAP.save(AudioBitrateCap.KBPS_32);
        Settings.VIDEO_BUFFER.save(BufferSize.TWO_SECONDS);
        Settings.PREFETCH_BURST_LIMIT.save(PrefetchBurstLimit.AFTER_1);
        Settings.PREFETCH_BURST_QUALITY.save(PlaybackQuality.P144);
        Settings.DAILY_DATA_LIMIT.save(DailyDataLimit.MB_200);
        Settings.DAILY_DATA_AUTO_EXTREME.save(true);
        Settings.DAILY_REELS_LIMIT.save(DailyReelsLimit.REELS_20);
        Settings.DAILY_OPENS_LIMIT.save(DailyOpensLimit.OPENS_15);
        Settings.SESSION_REMINDER.save(SessionReminder.MIN_15);
        Settings.GRAY_REELS.save(true);
        Settings.HIDE_REEL_COUNTS.save(true);
        Settings.BREAK_AFTER.save(BreakTimer.Use.FIFTEEN_MINUTES);
        CodecOverlay.refresh();
    }

    /** Balanced saver: 480p, AV1->VP9, Opus 96k, 10s buffer, keeps Reels color & tab visible. */
    static void applyBalancedSaver() {
        Settings.DATA_SAVER_MANIFEST.save(true);
        Settings.DEFAULT_PLAYBACK_QUALITY.save(true);
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.P480);
        Settings.QUALITY_FALLBACK.save(QualityFallback.PREFER_LOWER);
        Settings.PREFERRED_VIDEO_CODEC.save(VideoCodecChoice.AV1_FIRST);
        Settings.CODEC_SELECTION_MODE.save(CodecSelectionMode.QUALITY_FIRST);
        Settings.SKIP_VP8.save(true);
        Settings.FPS_CAP.save(FpsCap.FPS_30);
        Settings.PREFER_LOWEST_BITRATE.save(true);
        Settings.SINGLE_TRACK_MANIFEST.save(true);
        Settings.PREFERRED_AUDIO_CODEC.save(AudioCodecChoice.OPUS_FIRST);
        Settings.AUDIO_BITRATE_CAP.save(AudioBitrateCap.KBPS_96);
        Settings.PREFER_SDR_RENDITIONS.save(true);
        Settings.VIDEO_BUFFER.save(BufferSize.LOW);
        Settings.PREFETCH_BURST_LIMIT.save(PrefetchBurstLimit.AFTER_3);
        Settings.PREFETCH_BURST_QUALITY.save(PlaybackQuality.P240);
        Settings.NETWORK_SCOPE.save(NetworkScope.ALL_NETWORKS);
        Settings.PLAY_REELS_ONCE.save(true);
        Settings.HIDE_REEL_PROMPTS.save(true);
        Settings.BLOCK_RETURN_REFRESH.save(true);
        Settings.GRAY_REELS.save(false);
        Settings.HIDE_REEL_COUNTS.save(false);
        Settings.DAILY_REELS_LIMIT.save(DailyReelsLimit.OFF);
        Settings.DAILY_OPENS_LIMIT.save(DailyOpensLimit.OFF);
        Settings.SESSION_REMINDER.save(SessionReminder.OFF);
        CodecOverlay.refresh();
    }

    /** Restores standard stock-like Facebook playback and disables data-saver manifest filtering. */
    static void restoreStockLike() {
        Settings.DATA_SAVER_MANIFEST.save(false);
        Settings.DEFAULT_PLAYBACK_QUALITY.save(false);
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.AUTO);
        Settings.REELS_PLAYBACK_QUALITY.save(SurfaceQuality.SAME);
        Settings.STORIES_PLAYBACK_QUALITY.save(SurfaceQuality.SAME);
        Settings.PREFERRED_VIDEO_CODEC.save(VideoCodecChoice.AUTO);
        Settings.PREFERRED_AUDIO_CODEC.save(AudioCodecChoice.AUTO);
        Settings.AUDIO_BITRATE_CAP.save(AudioBitrateCap.AUTO);
        Settings.FPS_CAP.save(FpsCap.AUTO);
        Settings.SKIP_VP8.save(false);
        Settings.PREFER_LOWEST_BITRATE.save(false);
        Settings.SINGLE_TRACK_MANIFEST.save(false);
        Settings.PREFER_SDR_RENDITIONS.save(false);
        Settings.VIDEO_BUFFER.save(BufferSize.FACEBOOK);
        Settings.PREFETCH_BURST_LIMIT.save(PrefetchBurstLimit.OFF);
        Settings.DAILY_DATA_LIMIT.save(DailyDataLimit.OFF);
        Settings.DAILY_DATA_AUTO_EXTREME.save(false);
        Settings.DAILY_REELS_LIMIT.save(DailyReelsLimit.OFF);
        Settings.DAILY_OPENS_LIMIT.save(DailyOpensLimit.OFF);
        Settings.SESSION_REMINDER.save(SessionReminder.OFF);
        Settings.TAP_TO_PLAY.save(false);
        Settings.TAP_TO_PLAY_STORIES.save(false);
        Settings.TAP_TO_PLAY_SEARCH.save(false);
        Settings.HIDE_FEED_REELS.save(false);
        Settings.PLAY_REELS_ONCE.save(false);
        Settings.HIDE_UP_NEXT.save(false);
        Settings.FEED_VIDEOS_ALONE.save(false);
        Settings.SHARED_REELS_ALONE.save(false);
        Settings.DONT_SEND_REEL_WATCH_HISTORY.save(false);
        Settings.BLOCK_RETURN_REFRESH.save(false);
        Settings.GRAY_REELS.save(false);
        Settings.HIDE_REEL_COUNTS.save(false);
        Settings.TAKE_BREAKS.save(false);
        Settings.SHOW_CODEC_OVERLAY.save(false);
        CodecOverlay.refresh();
    }
}
