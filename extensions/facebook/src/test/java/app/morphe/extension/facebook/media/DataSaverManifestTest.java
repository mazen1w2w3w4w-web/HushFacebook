/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Unit tests for {@link DataSaverManifest}, {@link PlaybackQuality} fallback rules,
 * {@link VideoCodecChoice}, {@link AudioCodecChoice}, and {@link PrefetchGuard}.
 */
public class DataSaverManifestTest {
    private static final Pattern REP_ID = Pattern.compile("<Representation\\b[^>]*\\bid=\"([^\"]+)\"");

    private static final String MULTI_CODEC_MPD =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
            + "<MPD FBManifestIdentifier=\"multi-codec-test\"><Period id=\"0\">"
            + "<AdaptationSet id=\"0\" contentType=\"video\" frameRate=\"60/1\">"
            + "<Representation id=\"v1080_avc_60\" bandwidth=\"2500000\" codecs=\"avc1.640028\" width=\"1080\" height=\"1920\" FBQualityLabel=\"1080p\"/>"
            + "<Representation id=\"v720_vp9_60\" bandwidth=\"1200000\" codecs=\"vp09.00.31.08\" width=\"720\" height=\"1280\" FBQualityLabel=\"720p\"/>"
            + "<Representation id=\"v360_vp8\" bandwidth=\"520000\" codecs=\"vp08\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\" frameRate=\"30/1\"/>"
            + "<Representation id=\"v360_avc\" bandwidth=\"480000\" codecs=\"avc1.4d401e\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\" frameRate=\"30/1\"/>"
            + "<Representation id=\"v360_hevc\" bandwidth=\"390000\" codecs=\"hvc1.1.6.L93.B0\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\" frameRate=\"30/1\"/>"
            + "<Representation id=\"v360_vp9\" bandwidth=\"310000\" codecs=\"vp09.00.21.08\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\" frameRate=\"30/1\"/>"
            + "<Representation id=\"v360_av1_hi\" bandwidth=\"280000\" codecs=\"av01.0.01M.08\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\" frameRate=\"30/1\"/>"
            + "<Representation id=\"v360_av1_lo\" bandwidth=\"210000\" codecs=\"av01.0.01M.08\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\" frameRate=\"30/1\"/>"
            + "<Representation id=\"v240_av1\" bandwidth=\"130000\" codecs=\"av01.0.00M.08\" width=\"240\" height=\"426\" FBQualityLabel=\"240p\" frameRate=\"30/1\"/>"
            + "</AdaptationSet>"
            + "<AdaptationSet id=\"1\" contentType=\"audio\" lang=\"ar\">"
            + "<Representation id=\"a_ar_aac_128\" bandwidth=\"128000\" codecs=\"mp4a.40.2\" audioSamplingRate=\"48000\"/>"
            + "<Representation id=\"a_ar_heaac_64\" bandwidth=\"64000\" codecs=\"mp4a.40.5\" audioSamplingRate=\"44100\"/>"
            + "<Representation id=\"a_ar_opus_48\" bandwidth=\"48000\" codecs=\"opus\" audioSamplingRate=\"48000\"/>"
            + "<Representation id=\"a_ar_opus_96\" bandwidth=\"96000\" codecs=\"opus\" audioSamplingRate=\"48000\"/>"
            + "</AdaptationSet>"
            + "<AdaptationSet id=\"2\" contentType=\"audio\" lang=\"en\">"
            + "<Representation id=\"a_en_aac_128\" bandwidth=\"128000\" codecs=\"mp4a.40.2\" audioSamplingRate=\"48000\"/>"
            + "<Representation id=\"a_en_heaac_48\" bandwidth=\"48000\" codecs=\"mp4a.40.5\" audioSamplingRate=\"44100\"/>"
            + "</AdaptationSet>"
            + "</Period></MPD>";

    @Before
    public void reset() {
        PrefetchGuard.resetForTests();
        ActiveCodecTracker.resetForTests();
    }

    @After
    public void cleanup() {
        PrefetchGuard.resetForTests();
        ActiveCodecTracker.resetForTests();
    }

    private static List<String> ids(String manifest) {
        List<String> out = new ArrayList<>();
        Matcher m = REP_ID.matcher(manifest);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    private static String realMetaManifest() throws Exception {
        try (InputStream in = DataSaverManifestTest.class.getResourceAsStream(
                "/app/morphe/extension/facebook/download/meta-public-dash.mpd")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static DataSaverManifest.Config dadDefault() {
        return new DataSaverManifest.Config(
                PlaybackQuality.P360,
                PlaybackQuality.P720,
                QualityFallback.PREFER_LOWER,
                VideoCodecChoice.AV1_FIRST,
                CodecSelectionMode.QUALITY_FIRST,
                true,
                FpsCap.FPS_30,
                true,
                true,
                AudioCodecChoice.OPUS_FIRST,
                AudioBitrateCap.KBPS_64,
                NetworkScope.ALL_NETWORKS,
                PrefetchBurstLimit.AFTER_2,
                PlaybackQuality.DATA_SAVER,
                true,
                false
        );
    }

    @Test
    public void realMetaDashManifestSelectsExact360pAv1ByQualityLabel() throws Exception {
        String mpd = realMetaManifest();
        DataSaverManifest.Result result = DataSaverManifest.filter(mpd, dadDefault(), false);
        assertEquals(Arrays.asList("3v", "9a"), ids(result.manifest));
        assertEquals(8, result.originalVideoCount);
        assertEquals(1, result.keptVideoCount);
        assertTrue("expected ~74% estimated saving", result.record.estimatedSavedPercent >= 70);
        assertEquals("AV1", result.record.videoCodecName);
        assertEquals(360, result.record.resolutionLabel);
        assertEquals("HE-AAC", result.record.audioCodecName);
    }

    @Test
    public void videoCodecCascadePrefersAv1ThenLowestBitrateAndKeepsBothAudioLanguages() {
        DataSaverManifest.Result result = DataSaverManifest.filter(MULTI_CODEC_MPD, dadDefault(), false);
        // Should pick 360p AV1 lowest bitrate, Arabic Opus 48k (<=64k), English HE-AAC 48k (<=64k).
        assertEquals(Arrays.asList("v360_av1_lo", "a_ar_opus_48", "a_en_heaac_48"), ids(result.manifest));
    }

    @Test
    public void vp9FallbackWorksWhenAv1Missing() {
        String noAv1 = MULTI_CODEC_MPD
                .replace("<Representation id=\"v360_av1_hi\" bandwidth=\"280000\" codecs=\"av01.0.01M.08\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\" frameRate=\"30/1\"/>", "")
                .replace("<Representation id=\"v360_av1_lo\" bandwidth=\"210000\" codecs=\"av01.0.01M.08\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\" frameRate=\"30/1\"/>", "");
        DataSaverManifest.Result result = DataSaverManifest.filter(noAv1, dadDefault(), false);
        assertTrue(ids(result.manifest).contains("v360_vp9"));
        assertFalse(ids(result.manifest).contains("v360_avc"));
        assertFalse(ids(result.manifest).contains("v360_vp8"));
    }

    @Test
    public void qualityFallbackHandlesMissing360pLowerAndHigher() {
        List<String> labels = Arrays.asList("240p", "270p", "480p", "720p");
        assertEquals("270p", PlaybackQuality.P360.pick(labels, QualityFallback.PREFER_LOWER));
        assertEquals("480p", PlaybackQuality.P360.pick(labels, QualityFallback.PREFER_HIGHER));
        assertEquals("270p", PlaybackQuality.P360.pick(labels, QualityFallback.NEAREST_LOWER_TIE));

        List<String> tie = Arrays.asList("240p", "480p");
        assertEquals("240p", PlaybackQuality.P360.pick(tie, QualityFallback.NEAREST_LOWER_TIE));
        assertEquals("480p", PlaybackQuality.P360.pick(tie, QualityFallback.NEAREST_HIGHER_TIE));
        assertEquals("240p", PlaybackQuality.P360.pick(tie, QualityFallback.CAP_ONLY));
        assertEquals("480p", PlaybackQuality.P360.pick(Arrays.asList("480p", "720p"), QualityFallback.CAP_ONLY));
    }

    @Test
    public void allFacebookResolutionsParseCorrectly() {
        assertEquals(144, PlaybackQuality.qualityOf("144p"));
        assertEquals(240, PlaybackQuality.qualityOf("240p"));
        assertEquals(270, PlaybackQuality.qualityOf("270p"));
        assertEquals(360, PlaybackQuality.qualityOf("360p"));
        assertEquals(480, PlaybackQuality.qualityOf("480p"));
        assertEquals(540, PlaybackQuality.qualityOf("540p"));
        assertEquals(640, PlaybackQuality.qualityOf("640p"));
        assertEquals(720, PlaybackQuality.qualityOf("720p60"));
        assertEquals(1080, PlaybackQuality.qualityOf("1080p"));
        assertEquals(1440, PlaybackQuality.qualityOf("2K"));
        assertEquals(2160, PlaybackQuality.qualityOf("4K"));
    }

    @Test
    public void separateWifiQualityAndMobileOnlyScopeWork() {
        DataSaverManifest.Config wifiSeparate = new DataSaverManifest.Config(
                PlaybackQuality.P360, PlaybackQuality.P720, QualityFallback.PREFER_LOWER,
                VideoCodecChoice.AV1_FIRST, CodecSelectionMode.QUALITY_FIRST, true, FpsCap.AUTO,
                true, true, AudioCodecChoice.OPUS_FIRST, AudioBitrateCap.KBPS_64,
                NetworkScope.SEPARATE_WIFI_QUALITY, PrefetchBurstLimit.OFF, PlaybackQuality.DATA_SAVER,
                false, false);
        assertTrue(ids(DataSaverManifest.filter(MULTI_CODEC_MPD, wifiSeparate, false).manifest).contains("v720_vp9_60"));

        DataSaverManifest.Config mobileOnly = new DataSaverManifest.Config(
                PlaybackQuality.P360, PlaybackQuality.P720, QualityFallback.PREFER_LOWER,
                VideoCodecChoice.AV1_FIRST, CodecSelectionMode.QUALITY_FIRST, true, FpsCap.AUTO,
                true, true, AudioCodecChoice.OPUS_FIRST, AudioBitrateCap.KBPS_64,
                NetworkScope.MOBILE_DATA_ONLY, PrefetchBurstLimit.OFF, PlaybackQuality.DATA_SAVER,
                false, false);
        assertFalse(DataSaverManifest.shouldApplyForNetwork(mobileOnly));
    }

    @Test
    public void burstPrefetchGuardThrottlesThirdDistinctManifestAndTightensQuality() {
        final long[] now = {1000L};
        PrefetchGuard.clock = () -> now[0];
        assertFalse(PrefetchGuard.checkAndRecord("vid1", PrefetchBurstLimit.AFTER_2));
        assertFalse(PrefetchGuard.checkAndRecord("vid2", PrefetchBurstLimit.AFTER_2));
        // Re-parsing vid1 does not trigger burst.
        assertFalse(PrefetchGuard.checkAndRecord("vid1", PrefetchBurstLimit.AFTER_2));
        // Third distinct video inside 10s triggers burst throttle!
        assertTrue(PrefetchGuard.checkAndRecord("vid3", PrefetchBurstLimit.AFTER_2));
        DataSaverManifest.Result throttled = DataSaverManifest.filter(MULTI_CODEC_MPD, dadDefault(), true);
        assertTrue(ids(throttled.manifest).contains("v240_av1"));
        assertTrue(throttled.burstThrottled);

        // After 11 seconds window clears.
        now[0] += 11_000L;
        assertFalse(PrefetchGuard.checkAndRecord("vid4", PrefetchBurstLimit.AFTER_2));
    }

    @Test
    public void codecDetectionHandlesAllMajorVideoAndAudioCodecs() {
        assertEquals(VideoCodecChoice.Family.AV1, VideoCodecChoice.detect("av01.0.05M.08", null));
        assertEquals(VideoCodecChoice.Family.VP9, VideoCodecChoice.detect("vp09.00.31.08", null));
        assertEquals(VideoCodecChoice.Family.HEVC, VideoCodecChoice.detect("hvc1.1.6.L93.B0", null));
        assertEquals(VideoCodecChoice.Family.AVC, VideoCodecChoice.detect("avc1.4d401f", null));
        assertEquals(VideoCodecChoice.Family.VP8, VideoCodecChoice.detect("vp08", null));
        assertEquals(AudioCodecChoice.Family.OPUS, AudioCodecChoice.detect("opus", null));
        assertEquals(AudioCodecChoice.Family.XHE_AAC, AudioCodecChoice.detect("mp4a.40.42", null));
        assertEquals(AudioCodecChoice.Family.HE_AAC_V2, AudioCodecChoice.detect("mp4a.40.29", null));
        assertEquals(AudioCodecChoice.Family.HE_AAC_V1, AudioCodecChoice.detect("mp4a.40.5", null));
        assertEquals(AudioCodecChoice.Family.AAC_LC, AudioCodecChoice.detect("mp4a.40.2", null));
    }

    @Test
    public void overBudgetAutoExtremeDropsToLowestQualityAnd32kAudio() {
        DataSaverManifest.Config over = new DataSaverManifest.Config(
                PlaybackQuality.P720, PlaybackQuality.P1080, QualityFallback.PREFER_HIGHER,
                VideoCodecChoice.AVC_FIRST, CodecSelectionMode.QUALITY_FIRST, false, FpsCap.AUTO,
                false, false, AudioCodecChoice.AAC_FIRST, AudioBitrateCap.KBPS_128,
                NetworkScope.MOBILE_DATA_ONLY, PrefetchBurstLimit.OFF, PlaybackQuality.P360,
                false, true);
        assertTrue(DataSaverManifest.shouldApplyForNetwork(over));
        DataSaverManifest.Result r = DataSaverManifest.filter(MULTI_CODEC_MPD, over, false);
        assertTrue(ids(r.manifest).contains("v240_av1"));
        assertTrue(ids(r.manifest).contains("a_ar_opus_48")); // lowest available > 32k fallback
    }

    @Test
    public void audioBitrateCapAppliesBeforeCodecPreference() {
        String mpd = "<?xml version=\"1.0\"?><MPD><Period id=\"0\">"
                + "<AdaptationSet id=\"0\" contentType=\"audio\" lang=\"ar\">"
                + "<Representation id=\"a_opus_128\" bandwidth=\"128000\" codecs=\"opus\" audioSamplingRate=\"48000\"/>"
                + "<Representation id=\"a_heaac_48\" bandwidth=\"48000\" codecs=\"mp4a.40.5\" audioSamplingRate=\"44100\"/>"
                + "</AdaptationSet></Period></MPD>";
        DataSaverManifest.Result r = DataSaverManifest.filter(mpd, dadDefault(), false);
        assertEquals(java.util.Collections.singletonList("a_heaac_48"), ids(r.manifest));
    }

    @Test
    public void keepsAllResolutionsVisibleWhenLimitResolutionIsOff() {
        DataSaverManifest.Config codecOnly = new DataSaverManifest.Config(
                PlaybackQuality.P360, PlaybackQuality.P720, QualityFallback.PREFER_LOWER,
                VideoCodecChoice.AV1_FIRST, CodecSelectionMode.QUALITY_FIRST, true, FpsCap.AUTO,
                false, false, AudioCodecChoice.OPUS_FIRST, AudioBitrateCap.KBPS_64,
                NetworkScope.ALL_NETWORKS, PrefetchBurstLimit.OFF, PlaybackQuality.DATA_SAVER,
                true, false, false);
        DataSaverManifest.Result r = DataSaverManifest.filter(MULTI_CODEC_MPD, codecOnly, false);
        List<String> kept = ids(r.manifest);
        assertTrue("240p must remain visible: " + kept, kept.contains("v240_av1"));
        assertTrue("360p AV1 must remain visible: " + kept, kept.contains("v360_av1_lo") && kept.contains("v360_av1_hi"));
        assertTrue("720p must remain visible: " + kept, kept.contains("v720_vp9_60"));
        assertTrue("1080p must remain visible: " + kept, kept.contains("v1080_avc_60"));
        assertTrue("lower-priority 360p H.264 should be replaced by AV1: " + kept, !kept.contains("v360_avc"));
        assertTrue("VP8 should be skipped: " + kept, !kept.contains("v360_vp8"));
    }
}
