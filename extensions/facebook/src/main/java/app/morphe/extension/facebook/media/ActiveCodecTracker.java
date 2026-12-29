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
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;

/**
 * Tracks the currently active video and audio codecs, resolution, bitrate, and decoder name
 * separately, keeping <b>real decoder observations</b> ({@code MediaCodec} / {@code dav1d})
 * strictly isolated from DASH manifest metadata so background prefetches can never overwrite
 * the playing video's true resolution or codec.
 *
 * <p>No URLs, tokens, or account identifiers are ever stored here.
 */
public final class ActiveCodecTracker {
    /** Maximum recent stream records kept in memory. */
    static final int MAX_HISTORY = 25;

    /** Listener notified when active codec info changes (used by the floating overlay). */
    public interface Listener {
        void onCodecUpdated(Snapshot snapshot);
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
                            String availableQualities) {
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
        }

        private static String safe(@Nullable String value) {
            return value == null ? "" : value;
        }
    }

    /**
     * Current separated snapshot of video and audio playback state.
     * Video fields come from the live decoder whenever available ({@link #videoFromDecoder}),
     * otherwise only from an exact single-track manifest (never a guessed lowest rung).
     * Audio fields work the same way via {@link #audioFromDecoder}.
     */
    public static final class Snapshot {
        public final String videoCodec;
        public final String videoCodecRaw;
        public final String videoDecoder;
        public final int resolutionLabel;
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
        public final int skippedRenditions;
        public final int estimatedSavedPercent;
        public final long updatedAtMs;

        Snapshot(String videoCodec, String videoCodecRaw, String videoDecoder,
                 int resolutionLabel, int width, int height, int videoBitrateKbps, double fps,
                 String transfer, boolean videoFromDecoder, boolean videoExactManifest,
                 String audioCodec, String audioCodecRaw, String audioDecoder,
                 int audioBitrateKbps, int audioSampleRate, int audioChannels,
                 boolean audioFromDecoder, boolean audioExactManifest,
                 String availableQualities, int skippedRenditions, int estimatedSavedPercent,
                 long updatedAtMs) {
            this.videoCodec = videoCodec;
            this.videoCodecRaw = videoCodecRaw;
            this.videoDecoder = videoDecoder;
            this.resolutionLabel = resolutionLabel;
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
            this.skippedRenditions = skippedRenditions;
            this.estimatedSavedPercent = estimatedSavedPercent;
            this.updatedAtMs = updatedAtMs;
        }

        public boolean hasVideo() {
            return !videoCodec.isEmpty() || width > 0 || resolutionLabel > 0;
        }

        public boolean hasAudio() {
            return !audioCodec.isEmpty() || audioSampleRate > 0 || audioBitrateKbps > 0;
        }

        /** True vertical/short-side resolution derived from real dimensions first, else exact manifest label. */
        public int effectiveResolution() {
            if (videoFromDecoder) {
                if (width > 0 && height > 0) return Math.min(width, height);
                if (height > 0) return height;
                return 0;
            }
            if (resolutionLabel > 0) return resolutionLabel;
            if (width > 0 && height > 0) return Math.min(width, height);
            return height > 0 ? height : 0;
        }

        /** Compact video-only label such as {@code AV1 720p 1150k} or empty string. */
        public String compactVideoLabel() {
            if (!hasVideo()) return "";
            StringBuilder out = new StringBuilder();
            out.append(videoCodec.isEmpty() ? "—" : videoCodec);
            int res = effectiveResolution();
            if (res > 0) out.append(' ').append(res).append('p');
            if (videoBitrateKbps > 0) out.append(' ').append(videoBitrateKbps).append('k');
            return out.toString();
        }

        /** Compact audio-only label such as {@code Opus 48k} or empty string. */
        public String compactAudioLabel() {
            if (!hasAudio()) return "";
            StringBuilder out = new StringBuilder();
            out.append(audioCodec.isEmpty() ? "—" : audioCodec);
            if (audioBitrateKbps > 0) out.append(' ').append(audioBitrateKbps).append('k');
            return out.toString();
        }

        /** Combined one-line pill text such as {@code AV1 720p 1150k | Opus 48k}. */
        public String compactLabel() {
            String v = compactVideoLabel();
            String a = compactAudioLabel();
            if (!v.isEmpty() && !a.isEmpty()) return v + " | " + a;
            if (!v.isEmpty()) return v;
            if (!a.isEmpty()) return a;
            return "—";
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

    // Manifest-only metadata (only used as fallback when exact single-track & decoder hasn't fired).
    private static String manVideoCodec = "";
    private static String manVideoCodecRaw = "";
    private static int manResolutionLabel;
    private static int manWidth;
    private static int manHeight;
    private static int manVideoBitrateKbps;
    private static double manFps;
    private static String manTransfer = "";
    private static boolean manExactVideo;

    private static String manAudioCodec = "";
    private static String manAudioCodecRaw = "";
    private static int manAudioBitrateKbps;
    private static int manAudioSampleRate;
    private static int manAudioChannels;
    private static boolean manExactAudio;

    private static String availableQualities = "";
    private static int skippedRenditions;
    private static int estimatedSavedPercent;
    private static long updatedAtMs;
    private static long totalRenditionsSkipped;
    private static long totalManifestsProcessed;

    private ActiveCodecTracker() {
    }

    public static void addListener(Listener listener) {
        if (listener != null) LISTENERS.addIfAbsent(listener);
    }

    public static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    /** Records a DASH manifest parse result without touching live decoder observations. */
    public static void recordManifest(StreamRecord record) {
        if (record == null) return;
        Snapshot snapshot;
        synchronized (LOCK) {
            totalManifestsProcessed++;
            int skipped = Math.max(0, record.originalVideoCount - record.keptVideoCount);
            totalRenditionsSkipped += skipped;
            HISTORY.addFirst(record);
            while (HISTORY.size() > MAX_HISTORY) {
                HISTORY.removeLast();
            }

            // Store manifest info separately — NEVER overwrite dec* live decoder fields!
            manExactVideo = record.exactVideo;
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
                // Multi-track manifest: do not claim a guessed lowest rung is playing.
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
            // Read-only telemetry must never interfere with playback.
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

    /** Pure package-private helper for real decoder video updates (unit-testable without MediaFormat). */
    static void onDecoderVideo(String decoderName, String mime, int w, int h,
                               int bitrateBps, double fps, int colorTransfer,
                               boolean isInput, boolean exactCodecName) {
        Snapshot snapshot;
        synchronized (LOCK) {
            boolean newMime = !decVideoMime.equalsIgnoreCase(mime);
            boolean newSize = w > 0 && h > 0 && w <= 16384 && h <= 16384
                    && (w != decWidth || h != decHeight);
            if (isInput && (newMime || newSize)) {
                // Reset stale bitrate/fps/transfer from the previous video.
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
            if (fps > 0 && fps <= 240) decFps = fps;
            if (colorTransfer == MediaFormat.COLOR_TRANSFER_ST2084) decTransfer = "PQ (HDR)";
            else if (colorTransfer == MediaFormat.COLOR_TRANSFER_HLG) decTransfer = "HLG (HDR)";
            else if (colorTransfer == MediaFormat.COLOR_TRANSFER_SDR_VIDEO) decTransfer = "SDR";
            updatedAtMs = System.currentTimeMillis();
            snapshot = buildSnapshotLocked();
        }
        notifyListeners(snapshot);
    }

    /** Pure package-private helper for real decoder audio updates (unit-testable without MediaFormat). */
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

    public static long totalRenditionsSkipped() {
        synchronized (LOCK) {
            return totalRenditionsSkipped;
        }
    }

    public static long totalManifestsProcessed() {
        synchronized (LOCK) {
            return totalManifestsProcessed;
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
            manAudioCodec = "";
            manAudioCodecRaw = "";
            manAudioBitrateKbps = 0;
            manAudioSampleRate = 0;
            manAudioChannels = 0;
            manExactAudio = false;
            availableQualities = "";
            skippedRenditions = 0;
            estimatedSavedPercent = 0;
            updatedAtMs = 0;
            totalRenditionsSkipped = 0;
            totalManifestsProcessed = 0;
        }
        LISTENERS.clear();
    }

    private static Snapshot buildSnapshotLocked() {
        // Video: prefer real live decoder; never fall back to a guessed multi-track rung.
        String vCodec = decVideoActive ? decVideoCodec : (manExactVideo ? manVideoCodec : "");
        String vRaw = decVideoActive ? decVideoMime : (manExactVideo ? manVideoCodecRaw : "");
        String vDec = decVideoActive ? decVideoDecoder : "";
        int vRes = decVideoActive
                ? (decWidth > 0 && decHeight > 0 ? Math.min(decWidth, decHeight) : decHeight)
                : (manExactVideo ? manResolutionLabel : 0);
        int vW = decVideoActive ? decWidth : (manExactVideo ? manWidth : 0);
        int vH = decVideoActive ? decHeight : (manExactVideo ? manHeight : 0);
        int vKbps = decVideoActive ? decVideoBitrateKbps : (manExactVideo ? manVideoBitrateKbps : 0);
        double vFps = decVideoActive ? decFps : (manExactVideo ? manFps : 0);
        String vTransfer = decVideoActive ? decTransfer : (manExactVideo ? manTransfer : "");

        // Audio: completely independent from video; prefer real live decoder.
        String aCodec = decAudioActive ? decAudioCodec : (manExactAudio ? manAudioCodec : "");
        String aRaw = decAudioActive ? decAudioMime : (manExactAudio ? manAudioCodecRaw : "");
        String aDec = decAudioActive ? decAudioDecoder : "";
        int aKbps = decAudioActive ? decAudioBitrateKbps : (manExactAudio ? manAudioBitrateKbps : 0);
        int aSr = decAudioActive ? decAudioSampleRate : (manExactAudio ? manAudioSampleRate : 0);
        int aCh = decAudioActive ? decAudioChannels : (manExactAudio ? manAudioChannels : 0);

        return new Snapshot(
                vCodec, vRaw, vDec, vRes, vW, vH, vKbps, vFps, vTransfer,
                decVideoActive, !decVideoActive && manExactVideo,
                aCodec, aRaw, aDec, aKbps, aSr, aCh,
                decAudioActive, !decAudioActive && manExactAudio,
                availableQualities, skippedRenditions, estimatedSavedPercent, updatedAtMs);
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
