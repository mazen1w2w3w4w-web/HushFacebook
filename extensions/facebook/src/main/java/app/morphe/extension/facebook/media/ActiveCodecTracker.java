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
import java.util.concurrent.CopyOnWriteArrayList;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;

/**
 * Tracks the currently active and recently played video and audio codecs, resolution, bitrate,
 * decoder route (dav1d vs MediaCodec), HDR/SDR transfer, and DASH manifest filter savings.
 *
 * <p>No URLs, tokens, or account identifiers are ever stored here — only codec strings,
 * dimensions, bitrates, counts, and timestamps.
 */
public final class ActiveCodecTracker {
    /** Maximum recent stream records kept in memory. */
    static final int MAX_HISTORY = 25;

    /** Listener notified when active codec info changes (used by the floating overlay). */
    public interface Listener {
        void onCodecUpdated(Snapshot snapshot);
    }

    /** Immutable record of one video/manifest stream selection. */
    public static final class StreamRecord {
        public final long timestampMs;
        public final String videoCodecName;
        public final String videoCodecRaw;
        public final int resolutionLabel;
        public final int width;
        public final int height;
        public final int videoBitrateKbps;
        public final double fps;
        public final String audioCodecName;
        public final String audioCodecRaw;
        public final int audioBitrateKbps;
        public final int audioSampleRate;
        public final int audioChannels;
        public final boolean hdr;
        public final boolean burstThrottled;
        public final int originalVideoCount;
        public final int keptVideoCount;
        public final int highestAvailableKbps;
        public final int estimatedSavedPercent;
        public final String availableQualities;
        public final String decoderRoute;

        public StreamRecord(long timestampMs,
                            String videoCodecName,
                            String videoCodecRaw,
                            int resolutionLabel,
                            int width,
                            int height,
                            int videoBitrateKbps,
                            double fps,
                            String audioCodecName,
                            String audioCodecRaw,
                            int audioBitrateKbps,
                            int audioSampleRate,
                            int audioChannels,
                            boolean hdr,
                            boolean burstThrottled,
                            int originalVideoCount,
                            int keptVideoCount,
                            int highestAvailableKbps,
                            int estimatedSavedPercent,
                            String availableQualities,
                            String decoderRoute) {
            this.timestampMs = timestampMs;
            this.videoCodecName = safe(videoCodecName);
            this.videoCodecRaw = safe(videoCodecRaw);
            this.resolutionLabel = resolutionLabel;
            this.width = width;
            this.height = height;
            this.videoBitrateKbps = videoBitrateKbps;
            this.fps = fps;
            this.audioCodecName = safe(audioCodecName);
            this.audioCodecRaw = safe(audioCodecRaw);
            this.audioBitrateKbps = audioBitrateKbps;
            this.audioSampleRate = audioSampleRate;
            this.audioChannels = audioChannels;
            this.hdr = hdr;
            this.burstThrottled = burstThrottled;
            this.originalVideoCount = originalVideoCount;
            this.keptVideoCount = keptVideoCount;
            this.highestAvailableKbps = highestAvailableKbps;
            this.estimatedSavedPercent = estimatedSavedPercent;
            this.availableQualities = safe(availableQualities);
            this.decoderRoute = safe(decoderRoute);
        }

        private static String safe(@Nullable String value) {
            return value == null ? "" : value;
        }
    }

    /** Current combined snapshot of manifest choice + live decoder observations. */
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
        public final String audioCodec;
        public final String audioCodecRaw;
        public final String audioDecoder;
        public final int audioBitrateKbps;
        public final int audioSampleRate;
        public final int audioChannels;
        public final String availableQualities;
        public final int skippedRenditions;
        public final int estimatedSavedPercent;
        public final boolean burstThrottled;
        public final long updatedAtMs;

        Snapshot(String videoCodec, String videoCodecRaw, String videoDecoder,
                 int resolutionLabel, int width, int height, int videoBitrateKbps, double fps,
                 String transfer, String audioCodec, String audioCodecRaw, String audioDecoder,
                 int audioBitrateKbps, int audioSampleRate, int audioChannels,
                 String availableQualities, int skippedRenditions, int estimatedSavedPercent,
                 boolean burstThrottled, long updatedAtMs) {
            this.videoCodec = videoCodec;
            this.videoCodecRaw = videoCodecRaw;
            this.videoDecoder = videoDecoder;
            this.resolutionLabel = resolutionLabel;
            this.width = width;
            this.height = height;
            this.videoBitrateKbps = videoBitrateKbps;
            this.fps = fps;
            this.transfer = transfer;
            this.audioCodec = audioCodec;
            this.audioCodecRaw = audioCodecRaw;
            this.audioDecoder = audioDecoder;
            this.audioBitrateKbps = audioBitrateKbps;
            this.audioSampleRate = audioSampleRate;
            this.audioChannels = audioChannels;
            this.availableQualities = availableQualities;
            this.skippedRenditions = skippedRenditions;
            this.estimatedSavedPercent = estimatedSavedPercent;
            this.burstThrottled = burstThrottled;
            this.updatedAtMs = updatedAtMs;
        }

        public boolean hasVideo() {
            return !videoCodec.isEmpty() || width > 0 || resolutionLabel > 0;
        }

        /** Compact one-line pill text such as {@code AV1 360p 278k | Opus 48k}. */
        public String compactLabel() {
            StringBuilder out = new StringBuilder();
            if (!videoCodec.isEmpty()) {
                out.append(videoCodec);
            } else {
                out.append("—");
            }
            if (resolutionLabel > 0) {
                out.append(' ').append(resolutionLabel).append('p');
            } else if (width > 0 && height > 0) {
                out.append(' ').append(Math.min(width, height)).append('p');
            }
            if (videoBitrateKbps > 0) {
                out.append(' ').append(videoBitrateKbps).append('k');
            }
            if (!audioCodec.isEmpty()) {
                out.append(" | ").append(audioCodec);
                if (audioBitrateKbps > 0) {
                    out.append(' ').append(audioBitrateKbps).append('k');
                }
            }
            if (burstThrottled) {
                out.append(" ⚡");
            }
            return out.toString();
        }
    }

    private static final Object LOCK = new Object();
    private static final Deque<StreamRecord> HISTORY = new ArrayDeque<>(MAX_HISTORY);
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private static String videoCodec = "";
    private static String videoCodecRaw = "";
    private static String videoDecoder = "";
    private static int resolutionLabel;
    private static int width;
    private static int height;
    private static int videoBitrateKbps;
    private static double fps;
    private static String transfer = "";
    private static String audioCodec = "";
    private static String audioCodecRaw = "";
    private static String audioDecoder = "";
    private static int audioBitrateKbps;
    private static int audioSampleRate;
    private static int audioChannels;
    private static String availableQualities = "";
    private static int skippedRenditions;
    private static int estimatedSavedPercent;
    private static boolean burstThrottled;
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

    /** Records a DASH manifest parse result (always privacy-safe: no URLs). */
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
            if (!record.videoCodecName.isEmpty()) videoCodec = record.videoCodecName;
            if (!record.videoCodecRaw.isEmpty()) videoCodecRaw = record.videoCodecRaw;
            if (record.resolutionLabel > 0) resolutionLabel = record.resolutionLabel;
            if (record.width > 0) width = record.width;
            if (record.height > 0) height = record.height;
            if (record.videoBitrateKbps > 0) videoBitrateKbps = record.videoBitrateKbps;
            if (record.fps > 0) fps = record.fps;
            transfer = record.hdr ? "HDR" : "SDR";
            if (!record.audioCodecName.isEmpty()) audioCodec = record.audioCodecName;
            if (!record.audioCodecRaw.isEmpty()) audioCodecRaw = record.audioCodecRaw;
            if (record.audioBitrateKbps > 0) audioBitrateKbps = record.audioBitrateKbps;
            if (record.audioSampleRate > 0) audioSampleRate = record.audioSampleRate;
            if (record.audioChannels > 0) audioChannels = record.audioChannels;
            availableQualities = record.availableQualities;
            skippedRenditions = skipped;
            estimatedSavedPercent = record.estimatedSavedPercent;
            burstThrottled = record.burstThrottled;
            if (!record.decoderRoute.isEmpty()) videoDecoder = record.decoderRoute;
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
            boolean isVideo = mime.startsWith("video/");
            boolean isAudio = mime.startsWith("audio/");
            if (!isVideo && !isAudio) return;

            String route = phase != null && phase.startsWith("dav1d") ? "dav1d" : "MediaCodec";
            Snapshot snapshot;
            synchronized (LOCK) {
                if (isVideo) {
                    videoCodec = VideoCodecChoice.friendlyMime(mime);
                    if (videoCodecRaw.isEmpty() || !videoCodecRaw.startsWith(prefixOfMime(mime))) {
                        videoCodecRaw = mime;
                    }
                    videoDecoder = route;
                    int w = safeInt(format, MediaFormat.KEY_WIDTH);
                    int h = safeInt(format, MediaFormat.KEY_HEIGHT);
                    if (w > 0 && w <= 16384) width = w;
                    if (h > 0 && h <= 16384) height = h;
                    int br = safeInt(format, MediaFormat.KEY_BIT_RATE);
                    if (br > 0) videoBitrateKbps = br / 1000;
                    int ct = safeInt(format, MediaFormat.KEY_COLOR_TRANSFER);
                    if (ct == MediaFormat.COLOR_TRANSFER_ST2084) transfer = "PQ (HDR)";
                    else if (ct == MediaFormat.COLOR_TRANSFER_HLG) transfer = "HLG (HDR)";
                    else if (ct == MediaFormat.COLOR_TRANSFER_SDR_VIDEO) transfer = "SDR";
                } else {
                    audioCodec = AudioCodecChoice.friendlyMime(mime);
                    if (audioCodecRaw.isEmpty() || !mime.contains(audioCodecRaw.toLowerCase(Locale.ROOT))) {
                        audioCodecRaw = mime;
                    }
                    audioDecoder = route;
                    int sr = safeInt(format, MediaFormat.KEY_SAMPLE_RATE);
                    if (sr > 0) audioSampleRate = sr;
                    int ch = safeInt(format, MediaFormat.KEY_CHANNEL_COUNT);
                    if (ch > 0) audioChannels = ch;
                    int br = safeInt(format, MediaFormat.KEY_BIT_RATE);
                    if (br > 0) audioBitrateKbps = br / 1000;
                }
                updatedAtMs = System.currentTimeMillis();
                snapshot = buildSnapshotLocked();
            }
            notifyListeners(snapshot);
        } catch (Throwable ignored) {
            // Read-only telemetry must never interfere with playback.
        }
    }

    /** Records codec name (e.g. {@code c2.android.opus.decoder}) from {@link HdrBrightness#configure}. */
    public static void onMediaCodecConfigure(@Nullable MediaCodec codec, @Nullable MediaFormat format) {
        try {
            if (format == null || !shouldObserve()) return;
            String mime = safeString(format, MediaFormat.KEY_MIME);
            if (mime == null) return;
            String codecName = "";
            if (codec != null) {
                try {
                    codecName = codec.getName();
                } catch (Throwable ignored) {
                }
            }
            if (mime.startsWith("audio/")) {
                Snapshot snapshot;
                synchronized (LOCK) {
                    audioCodec = AudioCodecChoice.friendlyMime(mime);
                    audioCodecRaw = mime;
                    if (codecName != null && !codecName.isEmpty()) audioDecoder = codecName;
                    int sr = safeInt(format, MediaFormat.KEY_SAMPLE_RATE);
                    if (sr > 0) audioSampleRate = sr;
                    int ch = safeInt(format, MediaFormat.KEY_CHANNEL_COUNT);
                    if (ch > 0) audioChannels = ch;
                    int br = safeInt(format, MediaFormat.KEY_BIT_RATE);
                    if (br > 0) audioBitrateKbps = br / 1000;
                    updatedAtMs = System.currentTimeMillis();
                    snapshot = buildSnapshotLocked();
                }
                notifyListeners(snapshot);
            } else if (mime.startsWith("video/") && codecName != null && !codecName.isEmpty()) {
                Snapshot snapshot;
                synchronized (LOCK) {
                    videoCodec = VideoCodecChoice.friendlyMime(mime);
                    videoDecoder = codecName;
                    int w = safeInt(format, MediaFormat.KEY_WIDTH);
                    int h = safeInt(format, MediaFormat.KEY_HEIGHT);
                    if (w > 0 && w <= 16384) width = w;
                    if (h > 0 && h <= 16384) height = h;
                    updatedAtMs = System.currentTimeMillis();
                    snapshot = buildSnapshotLocked();
                }
                notifyListeners(snapshot);
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean shouldObserve() {
        return !Utils.settingsReady() || Settings.SHOW_CODEC_OVERLAY.get() || Settings.TRACK_CODEC_HISTORY.get();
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
            videoCodec = "";
            videoCodecRaw = "";
            videoDecoder = "";
            resolutionLabel = 0;
            width = 0;
            height = 0;
            videoBitrateKbps = 0;
            fps = 0;
            transfer = "";
            audioCodec = "";
            audioCodecRaw = "";
            audioDecoder = "";
            audioBitrateKbps = 0;
            audioSampleRate = 0;
            audioChannels = 0;
            availableQualities = "";
            skippedRenditions = 0;
            estimatedSavedPercent = 0;
            burstThrottled = false;
            updatedAtMs = 0;
            totalRenditionsSkipped = 0;
            totalManifestsProcessed = 0;
        }
        LISTENERS.clear();
    }

    private static Snapshot buildSnapshotLocked() {
        return new Snapshot(videoCodec, videoCodecRaw, videoDecoder,
                resolutionLabel, width, height, videoBitrateKbps, fps, transfer,
                audioCodec, audioCodecRaw, audioDecoder, audioBitrateKbps, audioSampleRate, audioChannels,
                availableQualities, skippedRenditions, estimatedSavedPercent, burstThrottled, updatedAtMs);
    }

    private static void notifyListeners(Snapshot snapshot) {
        for (Listener listener : LISTENERS) {
            try {
                listener.onCodecUpdated(snapshot);
            } catch (Throwable ignored) {
            }
        }
    }

    private static String prefixOfMime(String mime) {
        if ("video/av01".equals(mime)) return "av01";
        if ("video/x-vnd.on2.vp9".equals(mime)) return "vp09";
        if ("video/hevc".equals(mime)) return "hvc1";
        if ("video/avc".equals(mime)) return "avc1";
        if ("video/x-vnd.on2.vp8".equals(mime)) return "vp08";
        return mime;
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

    public static List<String> safeEmptyList() {
        return Collections.emptyList();
    }
}
