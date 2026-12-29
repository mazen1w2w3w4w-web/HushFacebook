/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Build;

import androidx.annotation.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;

/**
 * Tracks real video and audio decoder info separately from DASH manifest metadata.
 *
 * <p>Important Meta/Facebook detail: Meta encodes multiple quality labels (e.g. {@code 270p},
 * {@code 360p}, {@code 480p}, {@code 540p}, {@code 640p}, and {@code 720p}) inside the SAME
 * {@code 720x1280} frame size! Reading {@code min(width, height)} from {@code MediaCodec}/{@code dav1d}
 * therefore falsely prints {@code 720p} even while {@code 360p} is actually playing.
 *
 * <p>This tracker solves that honestly:
 * <ul>
 *   <li>Live decoder observations ({@code codec}, {@code decoder}, {@code width}, {@code height},
 *       {@code bitrate}, {@code fps}) are never overwritten by background manifest parses.</li>
 *   <li>Real quality label ({@code FBQualityLabel}) is resolved ONLY when unambiguously matched
 *       against the kept manifest rungs (single label left for that codec+frame size, or matched by
 *       live decoder bitrate). Otherwise it reports the real frame size and ambiguous label range
 *       rather than guessing {@code 720p}.</li>
 *   <li>Tracks exact manifest call/filter/strip counts and before/after quality lists so the user
 *       can verify directly on their phone whether manifest filtering ran and what remained.</li>
 * </ul>
 */
public final class ActiveCodecTracker {
    static final int MAX_HISTORY = 25;

    /** Quality match certainty kind reported in {@link Snapshot#qualityMatchKind}. */
    public static final String MATCH_CONFIRMED_SINGLE = "single";
    public static final String MATCH_BY_BITRATE = "bitrate";
    public static final String MATCH_AMBIGUOUS_RANGE = "range";
    public static final String MATCH_FRAME_ONLY = "frame";
    public static final String MATCH_MANIFEST_ONLY = "manifest";
    public static final String MATCH_NONE = "none";

    public interface Listener {
        void onCodecUpdated(Snapshot snapshot);
    }

    /** Minimal non-URL summary of one video rendition kept in a parsed DASH manifest. */
    public static final class ManifestRung {
        public final int resolutionLabel;
        public final int width;
        public final int height;
        public final int bandwidthBps;
        public final VideoCodecChoice.Family codecFamily;
        public final String codecsRaw;

        public ManifestRung(int resolutionLabel, int width, int height, int bandwidthBps,
                            VideoCodecChoice.Family codecFamily, @Nullable String codecsRaw) {
            this.resolutionLabel = resolutionLabel;
            this.width = width;
            this.height = height;
            this.bandwidthBps = bandwidthBps;
            this.codecFamily = codecFamily == null ? VideoCodecChoice.Family.OTHER : codecFamily;
            this.codecsRaw = codecsRaw == null ? "" : codecsRaw;
        }
    }

    /** Immutable record of one DASH manifest parse. */
    public static final class StreamRecord {
        public final long timestampMs;
        public final String videoCodecName;
        public final String videoCodecRaw;
        public final int resolutionLabel;
        public final int width;
        public final int height;
        public final int videoBitrateKbps;
        public final double fps;
        public final boolean exactVideo;
        public final String audioCodecName;
        public final String audioCodecRaw;
        public final int audioBitrateKbps;
        public final int audioSampleRate;
        public final int audioChannels;
        public final boolean exactAudio;
        public final boolean hdr;
        public final int originalVideoCount;
        public final int keptVideoCount;
        public final int highestAvailableKbps;
        public final int estimatedSavedPercent;
        public final String availableQualities;
        public final String afterQualities;
        public final List<ManifestRung> keptRungs;

        public StreamRecord(long timestampMs,
                            String videoCodecName,
                            String videoCodecRaw,
                            int resolutionLabel,
                            int width,
                            int height,
                            int videoBitrateKbps,
                            double fps,
                            boolean exactVideo,
                            String audioCodecName,
                            String audioCodecRaw,
                            int audioBitrateKbps,
                            int audioSampleRate,
                            int audioChannels,
                            boolean exactAudio,
                            boolean hdr,
                            int originalVideoCount,
                            int keptVideoCount,
                            int highestAvailableKbps,
                            int estimatedSavedPercent,
                            String availableQualities,
                            String afterQualities,
                            @Nullable List<ManifestRung> keptRungs) {
            this.timestampMs = timestampMs;
            this.videoCodecName = safe(videoCodecName);
            this.videoCodecRaw = safe(videoCodecRaw);
            this.resolutionLabel = resolutionLabel;
            this.width = width;
            this.height = height;
            this.videoBitrateKbps = videoBitrateKbps;
            this.fps = fps;
            this.exactVideo = exactVideo;
            this.audioCodecName = safe(audioCodecName);
            this.audioCodecRaw = safe(audioCodecRaw);
            this.audioBitrateKbps = audioBitrateKbps;
            this.audioSampleRate = audioSampleRate;
            this.audioChannels = audioChannels;
            this.exactAudio = exactAudio;
            this.hdr = hdr;
            this.originalVideoCount = originalVideoCount;
            this.keptVideoCount = keptVideoCount;
            this.highestAvailableKbps = highestAvailableKbps;
            this.estimatedSavedPercent = estimatedSavedPercent;
            this.availableQualities = safe(availableQualities);
            this.afterQualities = safe(afterQualities);
            this.keptRungs = keptRungs == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(keptRungs));
        }

        private static String safe(@Nullable String value) {
            return value == null ? "" : value;
        }
    }

    /** Current separated snapshot of real video/audio decoder state + manifest filter proof. */
    public static final class Snapshot {
        public final String videoCodec;
        public final String videoCodecRaw;
        public final String videoDecoder;
        public final int matchedQualityLabel;
        public final String matchedQualityRange;
        public final String qualityMatchKind;
        public final int width;
        public final int height;
        public final int videoBitrateKbps;
        public final double fps;
        public final String transfer;
        public final boolean videoFromDecoder;
        public final boolean videoExactManifest;

        public final String audioCodec;
        public final String audioCodecRaw;
        public final String audioDecoder;
        public final int audioBitrateKbps;
        public final int audioSampleRate;
        public final int audioChannels;
        public final boolean audioFromDecoder;
        public final boolean audioExactManifest;

        public final String availableQualities;
        public final String afterQualities;
        public final int skippedRenditions;
        public final int estimatedSavedPercent;
        public final long manifestCalls;
        public final long manifestFilteredCalls;
        public final long totalRenditionsSkipped;
        public final String manifestLastError;
        public final long updatedAtMs;

        Snapshot(String videoCodec, String videoCodecRaw, String videoDecoder,
                 int matchedQualityLabel, String matchedQualityRange, String qualityMatchKind,
                 int width, int height, int videoBitrateKbps, double fps,
                 String transfer, boolean videoFromDecoder, boolean videoExactManifest,
                 String audioCodec, String audioCodecRaw, String audioDecoder,
                 int audioBitrateKbps, int audioSampleRate, int audioChannels,
                 boolean audioFromDecoder, boolean audioExactManifest,
                 String availableQualities, String afterQualities,
                 int skippedRenditions, int estimatedSavedPercent,
                 long manifestCalls, long manifestFilteredCalls, long totalRenditionsSkipped,
                 String manifestLastError, long updatedAtMs) {
            this.videoCodec = videoCodec;
            this.videoCodecRaw = videoCodecRaw;
            this.videoDecoder = videoDecoder;
            this.matchedQualityLabel = matchedQualityLabel;
            this.matchedQualityRange = matchedQualityRange;
            this.qualityMatchKind = qualityMatchKind;
            this.width = width;
            this.height = height;
            this.videoBitrateKbps = videoBitrateKbps;
            this.fps = fps;
            this.transfer = transfer;
            this.videoFromDecoder = videoFromDecoder;
            this.videoExactManifest = videoExactManifest;
            this.audioCodec = audioCodec;
            this.audioCodecRaw = audioCodecRaw;
            this.audioDecoder = audioDecoder;
            this.audioBitrateKbps = audioBitrateKbps;
            this.audioSampleRate = audioSampleRate;
            this.audioChannels = audioChannels;
            this.audioFromDecoder = audioFromDecoder;
            this.audioExactManifest = audioExactManifest;
            this.availableQualities = availableQualities;
            this.afterQualities = afterQualities;
            this.skippedRenditions = skippedRenditions;
            this.estimatedSavedPercent = estimatedSavedPercent;
            this.manifestCalls = manifestCalls;
            this.manifestFilteredCalls = manifestFilteredCalls;
            this.totalRenditionsSkipped = totalRenditionsSkipped;
            this.manifestLastError = manifestLastError;
            this.updatedAtMs = updatedAtMs;
        }

        public boolean hasVideo() {
            return !videoCodec.isEmpty() || width > 0 || matchedQualityLabel > 0;
        }

        public boolean hasAudio() {
            return !audioCodec.isEmpty() || audioSampleRate > 0 || audioBitrateKbps > 0;
        }

        /** Compact video-only label — never fakes 720p when Meta shares 720x1280 across rungs! */
        public String compactVideoLabel() {
            if (!hasVideo()) return "";
            StringBuilder out = new StringBuilder();
            out.append(videoCodec.isEmpty() ? "—" : videoCodec);
            if (matchedQualityLabel > 0) {
                out.append(' ').append(matchedQualityLabel).append('p');
            } else if (!matchedQualityRange.isEmpty()) {
                out.append(' ').append(matchedQualityRange);
            } else if (width > 0 && height > 0) {
                out.append(" (").append(width).append('x').append(height).append(')');
            }
            if (videoBitrateKbps > 0) out.append(' ').append(videoBitrateKbps).append('k');
            return out.toString();
        }

        /** Compact audio-only label such as {@code Opus 48k}. */
        public String compactAudioLabel() {
            if (!hasAudio()) return "";
            StringBuilder out = new StringBuilder();
            out.append(audioCodec.isEmpty() ? "—" : audioCodec);
            if (audioBitrateKbps > 0) out.append(' ').append(audioBitrateKbps).append('k');
            return out.toString();
        }

        public String compactLabel() {
            String v = compactVideoLabel();
            String a = compactAudioLabel();
            if (!v.isEmpty() && !a.isEmpty()) return v + " | " + a;
            if (!v.isEmpty()) return v;
            if (!a.isEmpty()) return a;
            return "—";
        }
    }

    private static final class ResolvedQuality {
        final int label;
        final String range;
        final String kind;
        final int matchedBitrateKbps;

        ResolvedQuality(int label, String range, String kind, int matchedBitrateKbps) {
            this.label = label;
            this.range = range;
            this.kind = kind;
            this.matchedBitrateKbps = matchedBitrateKbps;
        }
    }

    private static final Object LOCK = new Object();
    private static final Deque<StreamRecord> HISTORY = new ArrayDeque<>(MAX_HISTORY);
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    // Live decoder video state (never overwritten by manifest parses / prefetches).
    private static boolean decVideoActive;
    private static String decVideoCodec = "";
    private static String decVideoMime = "";
    private static String decVideoDecoder = "";
    private static int decWidth;
    private static int decHeight;
    private static int decVideoBitrateKbps;
    private static double decFps;
    private static String decTransfer = "";

    // Live decoder audio state (never overwritten by manifest parses / prefetches).
    private static boolean decAudioActive;
    private static String decAudioCodec = "";
    private static String decAudioMime = "";
    private static String decAudioDecoder = "";
    private static int decAudioBitrateKbps;
    private static int decAudioSampleRate;
    private static int decAudioChannels;

    // Manifest-only metadata + proof counters.
    private static String manVideoCodec = "";
    private static String manVideoCodecRaw = "";
    private static int manResolutionLabel;
    private static int manWidth;
    private static int manHeight;
    private static int manVideoBitrateKbps;
    private static double manFps;
    private static String manTransfer = "";
    private static boolean manExactVideo;
    private static List<ManifestRung> manKeptRungs = Collections.emptyList();

    private static String manAudioCodec = "";
    private static String manAudioCodecRaw = "";
    private static int manAudioBitrateKbps;
    private static int manAudioSampleRate;
    private static int manAudioChannels;
    private static boolean manExactAudio;

    private static String availableQualities = "";
    private static String afterQualities = "";
    private static int skippedRenditions;
    private static int estimatedSavedPercent;
    private static long updatedAtMs;
    private static long totalRenditionsSkipped;
    private static long totalManifestCalls;
    private static long totalManifestFiltered;
    private static String manifestLastError = "";

    private ActiveCodecTracker() {
    }

    public static void addListener(Listener listener) {
        if (listener != null) LISTENERS.addIfAbsent(listener);
    }

    public static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    public static void recordManifestCall() {
        synchronized (LOCK) {
            totalManifestCalls++;
        }
    }

    public static void recordManifestError(@Nullable String errorName) {
        synchronized (LOCK) {
            manifestLastError = errorName == null ? "Unknown" : errorName;
        }
    }

    /** Records a DASH manifest parse result without touching live decoder observations. */
    public static void recordManifest(StreamRecord record) {
        if (record == null) return;
        Snapshot snapshot;
        synchronized (LOCK) {
            int skipped = Math.max(0, record.originalVideoCount - record.keptVideoCount);
            if (skipped > 0) totalManifestFiltered++;
            totalRenditionsSkipped += skipped;
            HISTORY.addFirst(record);
            while (HISTORY.size() > MAX_HISTORY) {
                HISTORY.removeLast();
            }

            manExactVideo = record.exactVideo;
            manKeptRungs = record.keptRungs;
            if (record.exactVideo) {
                manVideoCodec = record.videoCodecName;
                manVideoCodecRaw = record.videoCodecRaw;
                manResolutionLabel = record.resolutionLabel;
                manWidth = record.width;
                manHeight = record.height;
                manVideoBitrateKbps = record.videoBitrateKbps;
                manFps = record.fps;
                manTransfer = record.hdr ? "HDR" : "SDR";
            } else {
                manVideoCodec = "";
                manVideoCodecRaw = "";
                manResolutionLabel = 0;
                manWidth = 0;
                manHeight = 0;
                manVideoBitrateKbps = 0;
                manFps = 0;
                manTransfer = "";
            }

            manExactAudio = record.exactAudio;
            if (record.exactAudio) {
                manAudioCodec = record.audioCodecName;
                manAudioCodecRaw = record.audioCodecRaw;
                manAudioBitrateKbps = record.audioBitrateKbps;
                manAudioSampleRate = record.audioSampleRate;
                manAudioChannels = record.audioChannels;
            } else {
                manAudioCodec = "";
                manAudioCodecRaw = "";
                manAudioBitrateKbps = 0;
                manAudioSampleRate = 0;
                manAudioChannels = 0;
            }

            availableQualities = record.availableQualities;
            afterQualities = record.afterQualities;
            skippedRenditions = skipped;
            estimatedSavedPercent = record.estimatedSavedPercent;
            updatedAtMs = record.timestampMs;
            snapshot = buildSnapshotLocked();
        }
        notifyListeners(snapshot);
    }

    /** Records an observed format from {@link PlaybackFormatEvidence} (video or audio). */
    public static void onDecoderFormat(@Nullable MediaFormat format, String phase) {
        try {
            if (format == null || !shouldObserve()) return;
            String mime = safeString(format, MediaFormat.KEY_MIME);
            if (mime == null || mime.isEmpty()) return;
            boolean isInput = phase != null && phase.contains("input");
            String route = phase != null && phase.startsWith("dav1d") ? "dav1d" : "MediaCodec";
            if (mime.startsWith("video/")) {
                int w = safeInt(format, MediaFormat.KEY_WIDTH);
                int h = safeInt(format, MediaFormat.KEY_HEIGHT);
                int br = safeInt(format, MediaFormat.KEY_BIT_RATE);
                double fps = safeFrameRate(format);
                int ct = safeInt(format, MediaFormat.KEY_COLOR_TRANSFER);
                onDecoderVideo(route, mime, w, h, br, fps, ct, isInput, false);
            } else if (mime.startsWith("audio/")) {
                int br = safeInt(format, MediaFormat.KEY_BIT_RATE);
                int sr = safeInt(format, MediaFormat.KEY_SAMPLE_RATE);
                int ch = safeInt(format, MediaFormat.KEY_CHANNEL_COUNT);
                onDecoderAudio(route, mime, br, sr, ch, isInput, false);
            }
        } catch (Throwable ignored) {
        }
    }

    /** Records the real decoder name and format from {@link HdrBrightness#configure}. */
    public static void onMediaCodecConfigure(@Nullable MediaCodec codec, @Nullable MediaFormat format) {
        try {
            if (format == null || !shouldObserve()) return;
            String mime = safeString(format, MediaFormat.KEY_MIME);
            if (mime == null || mime.isEmpty()) return;
            String codecName = "";
            if (codec != null) {
                try {
                    String name = codec.getName();
                    if (name != null) codecName = name;
                } catch (Throwable ignored) {
                }
            }
            if (mime.startsWith("video/")) {
                int w = safeInt(format, MediaFormat.KEY_WIDTH);
                int h = safeInt(format, MediaFormat.KEY_HEIGHT);
                int br = safeInt(format, MediaFormat.KEY_BIT_RATE);
                double fps = safeFrameRate(format);
                int ct = safeInt(format, MediaFormat.KEY_COLOR_TRANSFER);
                onDecoderVideo(codecName.isEmpty() ? "MediaCodec" : codecName,
                        mime, w, h, br, fps, ct, true, !codecName.isEmpty());
            } else if (mime.startsWith("audio/")) {
                int br = safeInt(format, MediaFormat.KEY_BIT_RATE);
                int sr = safeInt(format, MediaFormat.KEY_SAMPLE_RATE);
                int ch = safeInt(format, MediaFormat.KEY_CHANNEL_COUNT);
                onDecoderAudio(codecName.isEmpty() ? "MediaCodec" : codecName,
                        mime, br, sr, ch, true, !codecName.isEmpty());
            }
        } catch (Throwable ignored) {
        }
    }

    static void onDecoderVideo(String decoderName, String mime, int w, int h,
                               int bitrateBps, double fps, int colorTransfer,
                               boolean isInput, boolean exactCodecName) {
        Snapshot snapshot;
        synchronized (LOCK) {
            boolean newMime = !decVideoMime.equalsIgnoreCase(mime);
            boolean newSize = w > 0 && h > 0 && w <= 16384 && h <= 16384
                    && (w != decWidth || h != decHeight);
            if (isInput && (newMime || newSize)) {
                decVideoBitrateKbps = 0;
                decFps = 0;
                decTransfer = "";
                if (newMime) {
                    decWidth = 0;
                    decHeight = 0;
                    decVideoDecoder = "";
                }
            }
            decVideoActive = true;
            decVideoCodec = VideoCodecChoice.friendlyMime(mime);
            decVideoMime = mime;
            if (exactCodecName || decVideoDecoder.isEmpty() || newMime
                    || ("dav1d".equals(decoderName) && "MediaCodec".equals(decVideoDecoder))) {
                decVideoDecoder = decoderName;
            }
            if (w > 0 && w <= 16384) decWidth = w;
            if (h > 0 && h <= 16384) decHeight = h;
            if (bitrateBps > 0) decVideoBitrateKbps = bitrateBps / 1000;
            else if (isInput && !newMime && !newSize && bitrateBps < 0) decVideoBitrateKbps = decVideoBitrateKbps;
            if (fps > 0 && fps <= 240) decFps = fps;
            if (colorTransfer == MediaFormat.COLOR_TRANSFER_ST2084) decTransfer = "PQ (HDR)";
            else if (colorTransfer == MediaFormat.COLOR_TRANSFER_HLG) decTransfer = "HLG (HDR)";
            else if (colorTransfer == MediaFormat.COLOR_TRANSFER_SDR_VIDEO) decTransfer = "SDR";
            updatedAtMs = System.currentTimeMillis();
            snapshot = buildSnapshotLocked();
        }
        notifyListeners(snapshot);
    }

    static void onDecoderAudio(String decoderName, String mime, int bitrateBps,
                               int sampleRate, int channels,
                               boolean isInput, boolean exactCodecName) {
        Snapshot snapshot;
        synchronized (LOCK) {
            boolean newMime = !decAudioMime.equalsIgnoreCase(mime);
            if (isInput && newMime) {
                decAudioBitrateKbps = 0;
                decAudioSampleRate = 0;
                decAudioChannels = 0;
                decAudioDecoder = "";
            }
            decAudioActive = true;
            decAudioCodec = AudioCodecChoice.friendlyMime(mime);
            decAudioMime = mime;
            if (exactCodecName || decAudioDecoder.isEmpty() || newMime) {
                decAudioDecoder = decoderName;
            }
            if (bitrateBps > 0) decAudioBitrateKbps = bitrateBps / 1000;
            if (sampleRate > 0) decAudioSampleRate = sampleRate;
            if (channels > 0) decAudioChannels = channels;
            updatedAtMs = System.currentTimeMillis();
            snapshot = buildSnapshotLocked();
        }
        notifyListeners(snapshot);
    }

    private static boolean shouldObserve() {
        return !Utils.settingsReady()
                || Settings.SHOW_CODEC_OVERLAY.get()
                || Settings.TRACK_CODEC_HISTORY.get()
                || Settings.SHOW_CODEC_IN_VIDEO_MENU.get();
    }

    public static Snapshot snapshot() {
        synchronized (LOCK) {
            return buildSnapshotLocked();
        }
    }

    public static List<StreamRecord> history() {
        synchronized (LOCK) {
            return new ArrayList<>(HISTORY);
        }
    }

    public static void clearHistory() {
        synchronized (LOCK) {
            HISTORY.clear();
        }
    }

    public static void resetForTests() {
        synchronized (LOCK) {
            HISTORY.clear();
            decVideoActive = false;
            decVideoCodec = "";
            decVideoMime = "";
            decVideoDecoder = "";
            decWidth = 0;
            decHeight = 0;
            decVideoBitrateKbps = 0;
            decFps = 0;
            decTransfer = "";
            decAudioActive = false;
            decAudioCodec = "";
            decAudioMime = "";
            decAudioDecoder = "";
            decAudioBitrateKbps = 0;
            decAudioSampleRate = 0;
            decAudioChannels = 0;
            manVideoCodec = "";
            manVideoCodecRaw = "";
            manResolutionLabel = 0;
            manWidth = 0;
            manHeight = 0;
            manVideoBitrateKbps = 0;
            manFps = 0;
            manTransfer = "";
            manExactVideo = false;
            manKeptRungs = Collections.emptyList();
            manAudioCodec = "";
            manAudioCodecRaw = "";
            manAudioBitrateKbps = 0;
            manAudioSampleRate = 0;
            manAudioChannels = 0;
            manExactAudio = false;
            availableQualities = "";
            afterQualities = "";
            skippedRenditions = 0;
            estimatedSavedPercent = 0;
            updatedAtMs = 0;
            totalRenditionsSkipped = 0;
            totalManifestCalls = 0;
            totalManifestFiltered = 0;
            manifestLastError = "";
        }
        LISTENERS.clear();
    }

    /**
     * Resolves the real {@code FBQualityLabel} honestly without assuming {@code min(width, height)}
     * equals the quality label (because Meta encodes 270p–720p all inside 720x1280!).
     */
    private static ResolvedQuality resolveQualityLocked() {
        if (!decVideoActive) {
            if (manExactVideo && manResolutionLabel > 0) {
                return new ResolvedQuality(manResolutionLabel, "", MATCH_MANIFEST_ONLY, manVideoBitrateKbps);
            }
            return new ResolvedQuality(0, "", MATCH_NONE, 0);
        }
        VideoCodecChoice.Family decFam = VideoCodecChoice.detect(null, decVideoMime);
        // 1. If the current manifest kept only ONE unique quality label (e.g. cap enforced at 360p),
        //    we know with certainty what Facebook can play — even on 720x1280 frames!
        if (manExactVideo && manResolutionLabel > 0) {
            boolean codecMatches = true;
            if (!manKeptRungs.isEmpty() && decFam != VideoCodecChoice.Family.OTHER) {
                codecMatches = false;
                for (ManifestRung r : manKeptRungs) {
                    if (r.codecFamily == decFam) {
                        codecMatches = true;
                        break;
                    }
                }
            }
            if (codecMatches) {
                int br = decVideoBitrateKbps > 0 ? decVideoBitrateKbps : manVideoBitrateKbps;
                return new ResolvedQuality(manResolutionLabel, "", MATCH_CONFIRMED_SINGLE, br);
            }
        }
        // 2. Match against kept manifest rungs sharing (codecFamily, width, height).
        List<ManifestRung> matching = new ArrayList<>();
        for (ManifestRung r : manKeptRungs) {
            boolean sizeOk = decWidth <= 0 || decHeight <= 0
                    || (r.width == decWidth && r.height == decHeight)
                    || (r.width == decHeight && r.height == decWidth);
            boolean codecOk = decFam == VideoCodecChoice.Family.OTHER || r.codecFamily == decFam;
            if (sizeOk && codecOk) matching.add(r);
        }
        if (!matching.isEmpty()) {
            TreeSet<Integer> labels = new TreeSet<>();
            for (ManifestRung r : matching) {
                if (r.resolutionLabel > 0) labels.add(r.resolutionLabel);
            }
            if (labels.size() == 1) {
                int single = labels.first();
                int br = decVideoBitrateKbps > 0 ? decVideoBitrateKbps
                        : (matching.size() == 1 ? matching.get(0).bandwidthBps / 1000 : 0);
                return new ResolvedQuality(single, "", MATCH_CONFIRMED_SINGLE, br);
            }
            if (decVideoBitrateKbps > 0 && labels.size() > 1) {
                int decBps = decVideoBitrateKbps * 1000;
                ManifestRung closest = null;
                long bestDiff = Long.MAX_VALUE;
                for (ManifestRung r : matching) {
                    if (r.bandwidthBps <= 0 || r.resolutionLabel <= 0) continue;
                    long diff = Math.abs((long) r.bandwidthBps - decBps);
                    if (diff < bestDiff) {
                        bestDiff = diff;
                        closest = r;
                    }
                }
                if (closest != null && bestDiff <= Math.max(80_000L, closest.bandwidthBps / 2L)) {
                    return new ResolvedQuality(closest.resolutionLabel, "", MATCH_BY_BITRATE, decVideoBitrateKbps);
                }
            }
            if (labels.size() > 1) {
                String range = labels.first() + "p–" + labels.last() + "p";
                return new ResolvedQuality(0, range, MATCH_AMBIGUOUS_RANGE, decVideoBitrateKbps);
            }
        }
        // 3. No manifest rungs matched (e.g. progressive MP4 or manifest hook didn't run).
        return new ResolvedQuality(0, "", MATCH_FRAME_ONLY, decVideoBitrateKbps);
    }

    private static Snapshot buildSnapshotLocked() {
        ResolvedQuality rq = resolveQualityLocked();
        String vCodec = decVideoActive ? decVideoCodec : (manExactVideo ? manVideoCodec : "");
        String vRaw = decVideoActive ? decVideoMime : (manExactVideo ? manVideoCodecRaw : "");
        String vDec = decVideoActive ? decVideoDecoder : "";
        int vW = decVideoActive ? decWidth : (manExactVideo ? manWidth : 0);
        int vH = decVideoActive ? decHeight : (manExactVideo ? manHeight : 0);
        int vKbps = rq.matchedBitrateKbps;
        double vFps = decVideoActive ? decFps : (manExactVideo ? manFps : 0);
        String vTransfer = decVideoActive ? decTransfer : (manExactVideo ? manTransfer : "");

        String aCodec = decAudioActive ? decAudioCodec : (manExactAudio ? manAudioCodec : "");
        String aRaw = decAudioActive ? decAudioMime : (manExactAudio ? manAudioCodecRaw : "");
        String aDec = decAudioActive ? decAudioDecoder : "";
        int aKbps = decAudioActive ? decAudioBitrateKbps : (manExactAudio ? manAudioBitrateKbps : 0);
        int aSr = decAudioActive ? decAudioSampleRate : (manExactAudio ? manAudioSampleRate : 0);
        int aCh = decAudioActive ? decAudioChannels : (manExactAudio ? manAudioChannels : 0);

        return new Snapshot(
                vCodec, vRaw, vDec,
                rq.label, rq.range, rq.kind,
                vW, vH, vKbps, vFps, vTransfer,
                decVideoActive, !decVideoActive && manExactVideo,
                aCodec, aRaw, aDec, aKbps, aSr, aCh,
                decAudioActive, !decAudioActive && manExactAudio,
                availableQualities, afterQualities,
                skippedRenditions, estimatedSavedPercent,
                totalManifestCalls, totalManifestFiltered, totalRenditionsSkipped,
                manifestLastError, updatedAtMs);
    }

    private static void notifyListeners(Snapshot snapshot) {
        for (Listener listener : LISTENERS) {
            try {
                listener.onCodecUpdated(snapshot);
            } catch (Throwable ignored) {
            }
        }
    }

    @Nullable
    private static String safeString(MediaFormat format, String key) {
        try {
            return format.getString(key);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static int safeInt(MediaFormat format, String key) {
        try {
            if (Build.VERSION.SDK_INT >= 29 && !format.containsKey(key)) return -1;
            return format.getInteger(key);
        } catch (RuntimeException ignored) {
            return -1;
        }
    }

    private static double safeFrameRate(MediaFormat format) {
        try {
            if (Build.VERSION.SDK_INT >= 29 && !format.containsKey(MediaFormat.KEY_FRAME_RATE)) return 0;
            try {
                return format.getInteger(MediaFormat.KEY_FRAME_RATE);
            } catch (ClassCastException ignored) {
                return format.getFloat(MediaFormat.KEY_FRAME_RATE);
            }
        } catch (RuntimeException ignored) {
            return 0;
        }
    }
}
