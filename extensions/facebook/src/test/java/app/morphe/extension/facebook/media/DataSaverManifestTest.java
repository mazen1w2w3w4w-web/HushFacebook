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
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Unit tests for {@link DataSaverManifest}, {@link PlaybackQuality} fallback rules,
 * {@link VideoCodecChoice}, {@link AudioCodecChoice}, and {@link ActiveCodecTracker}.
 */
public class DataSaverManifestTest {
    private static final Pattern REP_ID = Pattern.compile("<Representation\\b[^>]*\\bid=\"([^\"]+)\"");

    private static final String MULTI_CODEC_MPD =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
            + "<MPD FBManifestIdentifier=\"multi-codec-test\"><Period id=\"0\">"
            + "<AdaptationSet id=\"0\" contentType=\"video\" frameRate=\"30/1\">"
            + "<Representation id=\"v1080_avc\" bandwidth=\"2500000\" codecs=\"avc1.640028\" width=\"1080\" height=\"1920\" FBQualityLabel=\"1080p\"/>"
            + "<Representation id=\"v720_vp9\" bandwidth=\"1200000\" codecs=\"vp09.00.31.08\" width=\"720\" height=\"1280\" FBQualityLabel=\"720p\"/>"
            + "<Representation id=\"v360_vp8\" bandwidth=\"520000\" codecs=\"vp08\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\"/>"
            + "<Representation id=\"v360_avc\" bandwidth=\"480000\" codecs=\"avc1.4d401e\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\"/>"
            + "<Representation id=\"v360_hevc\" bandwidth=\"390000\" codecs=\"hvc1.1.6.L93.B0\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\"/>"
            + "<Representation id=\"v360_vp9\" bandwidth=\"310000\" codecs=\"vp09.00.21.08\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\"/>"
            + "<Representation id=\"v360_av1_hi\" bandwidth=\"280000\" codecs=\"av01.0.01M.08\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\"/>"
            + "<Representation id=\"v360_av1_lo\" bandwidth=\"210000\" codecs=\"av01.0.01M.08\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\"/>"
            + "<Representation id=\"v240_av1\" bandwidth=\"130000\" codecs=\"av01.0.00M.08\" width=\"240\" height=\"426\" FBQualityLabel=\"240p\"/>"
            + "</AdaptationSet>"
            + "<AdaptationSet id=\"1\" contentType=\"audio\" lang=\"ar\">"
            + "<Representation id=\"a_ar_aac_128\" bandwidth=\"128000\" codecs=\"mp4a.40.2\" audioSamplingRate=\"48000\"/>"
            + "<Representation id=\"a_ar_heaac1_64\" bandwidth=\"64000\" codecs=\"mp4a.40.5\" audioSamplingRate=\"44100\"/>"
            + "<Representation id=\"a_ar_heaac2_40\" bandwidth=\"40000\" codecs=\"mp4a.40.29\" audioSamplingRate=\"48000\"/>"
            + "<Representation id=\"a_ar_xheaac_36\" bandwidth=\"36000\" codecs=\"mp4a.40.42\" audioSamplingRate=\"48000\"/>"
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
        ActiveCodecTracker.resetForTests();
    }

    @After
    public void cleanup() {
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

    @Test
    public void realMetaDashManifestEnforces360pAv1ByQualityLabel() throws Exception {
        String mpd = realMetaManifest();
        DataSaverManifest.Config cfg = new DataSaverManifest.Config(
                true, PlaybackQuality.P360, QualityFallback.PREFER_LOWER,
                VideoCodecChoice.AV1_FIRST, AudioCodecChoice.OPUS_FIRST, AudioBitrateCap.KBPS_64);
        DataSaverManifest.Result result = DataSaverManifest.filter(mpd, cfg);
        assertEquals(Arrays.asList("3v", "9a"), ids(result.manifest));
        assertEquals(8, result.originalVideoCount);
        assertEquals(1, result.keptVideoCount);
        assertTrue("expected ~74% estimated saving", result.record.estimatedSavedPercent >= 70);
        assertTrue(result.record.exactVideo);
        assertEquals("AV1", result.record.videoCodecName);
        assertEquals(360, result.record.resolutionLabel);
        assertEquals("HE-AAC v1", result.record.audioCodecName);
    }

    @Test
    public void limitResolutionStandaloneStripsHigherQualitiesEvenWithAutoCodec() {
        DataSaverManifest.Config cfg = new DataSaverManifest.Config(
                true, PlaybackQuality.P360, QualityFallback.PREFER_LOWER,
                VideoCodecChoice.AUTO, AudioCodecChoice.AUTO, AudioBitrateCap.AUTO);
        DataSaverManifest.Result result = DataSaverManifest.filter(MULTI_CODEC_MPD, cfg);
        List<String> kept = ids(result.manifest);
        assertFalse("1080p must be stripped", kept.contains("v1080_avc"));
        assertFalse("720p must be stripped", kept.contains("v720_vp9"));
        assertFalse("240p must be stripped", kept.contains("v240_av1"));
        assertTrue("360p tracks stay available", kept.contains("v360_av1_lo") && kept.contains("v360_avc"));
        assertTrue("all kept tracks are 360p so resolution label is exact", result.record.exactVideo);
        assertEquals(360, result.record.resolutionLabel);
        assertEquals("360p", result.record.afterQualities);
    }

    @Test
    public void allNewVideoCodecChoicesSelectExpectedCodec() {
        assertEquals("v360_av1_lo", firstVideoId(VideoCodecChoice.AV1_FIRST));
        assertEquals("v360_av1_lo", firstVideoId(VideoCodecChoice.AV1_ONLY));
        assertEquals("v360_vp9", firstVideoId(VideoCodecChoice.VP9_FIRST));
        assertEquals("v360_vp9", firstVideoId(VideoCodecChoice.VP9_ONLY));
        assertEquals("v360_hevc", firstVideoId(VideoCodecChoice.HEVC_FIRST));
        assertEquals("v360_hevc", firstVideoId(VideoCodecChoice.HEVC_ONLY));
        assertEquals("v360_avc", firstVideoId(VideoCodecChoice.AVC_FIRST));
        assertEquals("v360_avc", firstVideoId(VideoCodecChoice.AVC_ONLY));
        assertEquals("v360_vp8", firstVideoId(VideoCodecChoice.VP8_FIRST));
        assertEquals("v360_av1_lo", firstVideoId(VideoCodecChoice.LOWEST_BANDWIDTH));
    }

    private static String firstVideoId(VideoCodecChoice choice) {
        DataSaverManifest.Config cfg = new DataSaverManifest.Config(
                true, PlaybackQuality.P360, QualityFallback.PREFER_LOWER,
                choice, AudioCodecChoice.AUTO, AudioBitrateCap.AUTO);
        return ids(DataSaverManifest.filter(MULTI_CODEC_MPD, cfg).manifest).get(0);
    }

    @Test
    public void vp9FallbackWorksWhenAv1Missing() {
        String noAv1 = MULTI_CODEC_MPD
                .replace("<Representation id=\"v360_av1_hi\" bandwidth=\"280000\" codecs=\"av01.0.01M.08\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\"/>", "")
                .replace("<Representation id=\"v360_av1_lo\" bandwidth=\"210000\" codecs=\"av01.0.01M.08\" width=\"360\" height=\"640\" FBQualityLabel=\"360p\"/>", "");
        DataSaverManifest.Config cfg = new DataSaverManifest.Config(
                true, PlaybackQuality.P360, QualityFallback.PREFER_LOWER,
                VideoCodecChoice.AV1_ONLY, AudioCodecChoice.AUTO, AudioBitrateCap.AUTO);
        List<String> kept = ids(DataSaverManifest.filter(noAv1, cfg).manifest);
        assertTrue(kept.contains("v360_vp9"));
        assertFalse(kept.contains("v360_avc"));
        assertFalse(kept.contains("v360_vp8"));
    }

    @Test
    public void allAudioCodecChoicesWorkIndependentlyOfVideo() {
        assertEquals("a_ar_xheaac_36", firstArabicAudioId(AudioCodecChoice.LOWEST_BITRATE, AudioBitrateCap.AUTO));
        assertEquals("a_ar_opus_48", firstArabicAudioId(AudioCodecChoice.OPUS_FIRST, AudioBitrateCap.AUTO));
        assertEquals("a_ar_opus_48", firstArabicAudioId(AudioCodecChoice.OPUS_ONLY, AudioBitrateCap.AUTO));
        assertEquals("a_ar_xheaac_36", firstArabicAudioId(AudioCodecChoice.XHE_AAC_FIRST, AudioBitrateCap.AUTO));
        assertEquals("a_ar_heaac2_40", firstArabicAudioId(AudioCodecChoice.HE_AAC_V2_FIRST, AudioBitrateCap.AUTO));
        assertEquals("a_ar_heaac1_64", firstArabicAudioId(AudioCodecChoice.HE_AAC_V1_FIRST, AudioBitrateCap.AUTO));
        assertEquals("a_ar_aac_128", firstArabicAudioId(AudioCodecChoice.AAC_FIRST, AudioBitrateCap.AUTO));
        assertEquals("a_ar_xheaac_36", firstArabicAudioId(AudioCodecChoice.AAC_ONLY, AudioBitrateCap.AUTO));
        // Video untouched when limitResolution=false and videoCodec=AUTO:
        DataSaverManifest.Config audioOnly = new DataSaverManifest.Config(
                false, PlaybackQuality.AUTO, QualityFallback.PREFER_LOWER,
                VideoCodecChoice.AUTO, AudioCodecChoice.OPUS_FIRST, AudioBitrateCap.KBPS_64);
        List<String> kept = ids(DataSaverManifest.filter(MULTI_CODEC_MPD, audioOnly).manifest);
        assertTrue(kept.contains("v1080_avc") && kept.contains("v240_av1"));
        assertTrue(kept.contains("a_ar_opus_48") && kept.contains("a_en_heaac_48"));
        assertFalse(kept.contains("a_ar_aac_128"));
    }

    private static String firstArabicAudioId(AudioCodecChoice choice, AudioBitrateCap cap) {
        DataSaverManifest.Config cfg = new DataSaverManifest.Config(
                false, PlaybackQuality.AUTO, QualityFallback.PREFER_LOWER,
                VideoCodecChoice.AUTO, choice, cap);
        for (String id : ids(DataSaverManifest.filter(MULTI_CODEC_MPD, cfg).manifest)) {
            if (id.startsWith("a_ar_")) return id;
        }
        return "";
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
    public void keepsAllResolutionsVisibleWhenLimitResolutionIsOff() {
        DataSaverManifest.Config codecOnly = new DataSaverManifest.Config(
                false, PlaybackQuality.P360, QualityFallback.PREFER_LOWER,
                VideoCodecChoice.AV1_FIRST, AudioCodecChoice.OPUS_FIRST, AudioBitrateCap.KBPS_64);
        DataSaverManifest.Result r = DataSaverManifest.filter(MULTI_CODEC_MPD, codecOnly);
        List<String> kept = ids(r.manifest);
        assertTrue(kept.contains("v240_av1"));
        assertTrue(kept.contains("v360_av1_lo") && kept.contains("v360_av1_hi"));
        assertTrue(kept.contains("v720_vp9"));
        assertTrue(kept.contains("v1080_avc"));
        assertFalse(kept.contains("v360_avc"));
        assertFalse(kept.contains("v360_vp8"));
    }

    @Test
    public void lowestBandwidthWithLimitAndAutoTargetPicksSmallestTrack() {
        DataSaverManifest.Config cfg = new DataSaverManifest.Config(
                true, PlaybackQuality.AUTO, QualityFallback.PREFER_LOWER,
                VideoCodecChoice.LOWEST_BANDWIDTH, AudioCodecChoice.LOWEST_BITRATE, AudioBitrateCap.AUTO);
        DataSaverManifest.Result r = DataSaverManifest.filter(MULTI_CODEC_MPD, cfg);
        assertEquals(Arrays.asList("v240_av1", "a_ar_xheaac_36", "a_en_heaac_48"), ids(r.manifest));
    }

    @Test
    public void audioBitrateCapAppliesBeforeCodecPreference() {
        String mpd = "<?xml version=\"1.0\"?><MPD><Period id=\"0\">"
                + "<AdaptationSet id=\"0\" contentType=\"audio\" lang=\"ar\">"
                + "<Representation id=\"a_opus_128\" bandwidth=\"128000\" codecs=\"opus\" audioSamplingRate=\"48000\"/>"
                + "<Representation id=\"a_heaac_48\" bandwidth=\"48000\" codecs=\"mp4a.40.5\" audioSamplingRate=\"44100\"/>"
                + "</AdaptationSet></Period></MPD>";
        DataSaverManifest.Config cfg = new DataSaverManifest.Config(
                false, PlaybackQuality.AUTO, QualityFallback.PREFER_LOWER,
                VideoCodecChoice.AUTO, AudioCodecChoice.OPUS_FIRST, AudioBitrateCap.KBPS_64);
        assertEquals(Collections.singletonList("a_heaac_48"), ids(DataSaverManifest.filter(mpd, cfg).manifest));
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
        assertEquals(AudioCodecChoice.Family.HE_AAC_V1, AudioCodecChoice.detect("mp4a.40.05", null));
        assertEquals(AudioCodecChoice.Family.AAC_LC, AudioCodecChoice.detect("mp4a.40.2", null));
    }

    @Test
    public void prefetchManifestNeverOverwritesLiveDecoderVideoOrAudio() {
        // Multi-track manifest alone must NOT invent a fake 240p/270p/360p resolution.
        DataSaverManifest.Result multi = DataSaverManifest.inspectOnly(MULTI_CODEC_MPD);
        ActiveCodecTracker.recordManifest(multi.record);
        ActiveCodecTracker.Snapshot beforePlay = ActiveCodecTracker.snapshot();
        assertFalse("multi-track manifest must not pretend a guessed resolution is playing", beforePlay.hasVideo());
        assertEquals(0, beforePlay.matchedQualityLabel);

        // Real decoder starts playing 720p portrait AV1 + Opus 48k audio.
        ActiveCodecTracker.onDecoderVideo("dav1d", "video/av01", 720, 1280, 1_150_000, 30.0, 0, true, true);
        ActiveCodecTracker.onDecoderAudio("c2.android.opus.decoder", "audio/opus", 48_000, 48_000, 2, true, true);

        // Background prefetch manifest arrives claiming 240p H.264 / AAC.
        ActiveCodecTracker.StreamRecord prefetch = new ActiveCodecTracker.StreamRecord(
                System.currentTimeMillis(), "H.264", "avc1", 240, 240, 426, 150, 30.0, true,
                "AAC-LC", "mp4a.40.2", 96, 44100, 2, true, false, 5, 1, 1200, 87,
                "240p, 360p, 720p", "240p",
                Collections.singletonList(new ActiveCodecTracker.ManifestRung(
                        240, 240, 426, 150_000, VideoCodecChoice.Family.AVC, "avc1")));
        ActiveCodecTracker.recordManifest(prefetch);

        ActiveCodecTracker.Snapshot after = ActiveCodecTracker.snapshot();
        assertTrue(after.videoFromDecoder);
        assertEquals("AV1", after.videoCodec);
        assertEquals(0, after.matchedQualityLabel);
        assertEquals(ActiveCodecTracker.MATCH_FRAME_ONLY, after.qualityMatchKind);
        assertEquals(720, after.width);
        assertEquals(1280, after.height);
        assertEquals(1150, after.videoBitrateKbps);
        assertEquals("dav1d", after.videoDecoder);
        assertTrue(after.audioFromDecoder);
        assertEquals("Opus", after.audioCodec);
        assertEquals(48, after.audioBitrateKbps);
        assertEquals("c2.android.opus.decoder", after.audioDecoder);
        assertEquals("AV1 (720x1280) 1150k | Opus 48k", after.compactLabel());
    }

    @Test
    public void metaShared720x1280ContainerNeverFakes720p() throws Exception {
        String mpd = realMetaManifest();
        // Case 1: Filter OFF (270p..720p all share 720x1280) & decoder omits bitrate -> ambiguous range, NEVER 720p!
        DataSaverManifest.Result unfiltered = DataSaverManifest.inspectOnly(mpd);
        ActiveCodecTracker.recordManifest(unfiltered.record);
        ActiveCodecTracker.onDecoderVideo("dav1d", "video/av01", 720, 1280, -1, 0, 0, true, true);
        ActiveCodecTracker.Snapshot amb = ActiveCodecTracker.snapshot();
        assertEquals(0, amb.matchedQualityLabel);
        assertEquals(ActiveCodecTracker.MATCH_AMBIGUOUS_RANGE, amb.qualityMatchKind);
        assertEquals("270p–720p", amb.matchedQualityRange);
        assertEquals("AV1 270p–720p", amb.compactVideoLabel());

        // Case 2: Decoder reports bitrate matching 360p (278 kbps) -> matched to real 360p!
        ActiveCodecTracker.onDecoderVideo("dav1d", "video/av01", 720, 1280, 278_000, 24.0, 0, false, true);
        ActiveCodecTracker.Snapshot byBr = ActiveCodecTracker.snapshot();
        assertEquals(360, byBr.matchedQualityLabel);
        assertEquals(ActiveCodecTracker.MATCH_BY_BITRATE, byBr.qualityMatchKind);

        // Case 3: Resolution limit ON at 360p -> confirmed single track 360p even on 720x1280 frame!
        DataSaverManifest.Config cap360 = new DataSaverManifest.Config(
                true, PlaybackQuality.P360, QualityFallback.PREFER_LOWER,
                VideoCodecChoice.AV1_FIRST, AudioCodecChoice.AUTO, AudioBitrateCap.AUTO);
        DataSaverManifest.Result filtered = DataSaverManifest.filter(mpd, cap360);
        ActiveCodecTracker.recordManifest(filtered.record);
        ActiveCodecTracker.onDecoderVideo("dav1d", "video/av01", 720, 1280, -1, 0, 0, true, true);
        ActiveCodecTracker.Snapshot confirmed = ActiveCodecTracker.snapshot();
        assertEquals(360, confirmed.matchedQualityLabel);
        assertEquals(ActiveCodecTracker.MATCH_CONFIRMED_SINGLE, confirmed.qualityMatchKind);
        assertEquals("360p", confirmed.afterQualities);
    }
}
