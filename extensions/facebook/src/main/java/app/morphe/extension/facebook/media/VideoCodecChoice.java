/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * Preferred video codec cascade for DASH manifest filtering.
 */
public enum VideoCodecChoice {
    AUTO("auto"),
    /** Best compression for saving mobile data: AV1 -> VP9 -> H.265 -> H.264 -> VP8. */
    AV1_FIRST("av1_first"),
    /** VP9 -> AV1 -> H.265 -> H.264 -> VP8. */
    VP9_FIRST("vp9_first"),
    /** H.265/HEVC -> AV1 -> VP9 -> H.264 -> VP8. */
    HEVC_FIRST("hevc_first"),
    /** H.264/AVC -> VP9 -> H.265 -> AV1 -> VP8 (best hardware compatibility and battery). */
    AVC_FIRST("avc_first"),
    /** Only modern codecs (AV1 -> VP9); falls back to H.265 -> H.264 -> VP8 if absent. */
    MODERN_ONLY("modern_only"),
    /** Ignore codec family and choose purely by lowest bandwidth. */
    LOWEST_BANDWIDTH("lowest_bandwidth");

    /** Recognized video codec families parsed from DASH {@code codecs} or {@code mimeType}. */
    public enum Family {
        AV1("AV1"),
        VP9("VP9"),
        HEVC("H.265"),
        AVC("H.264"),
        VP8("VP8"),
        DOLBY_VISION("DV"),
        OTHER("Other");

        public final String displayName;

        Family(String displayName) {
            this.displayName = displayName;
        }
    }

    public final String fileValue;

    VideoCodecChoice(String fileValue) {
        this.fileValue = fileValue;
    }

    @Nullable
    public static VideoCodecChoice fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (VideoCodecChoice choice : values()) {
            if (choice.fileValue.equals(value)) return choice;
        }
        return null;
    }

    /** Lower rank is preferred. */
    public int rank(Family family) {
        switch (this) {
            case AV1_FIRST:
            case MODERN_ONLY:
                switch (family) {
                    case AV1: return 0;
                    case VP9: return 1;
                    case HEVC: return 2;
                    case AVC: return 3;
                    case VP8: return 4;
                    case DOLBY_VISION: return 5;
                    default: return 6;
                }
            case VP9_FIRST:
                switch (family) {
                    case VP9: return 0;
                    case AV1: return 1;
                    case HEVC: return 2;
                    case AVC: return 3;
                    case VP8: return 4;
                    case DOLBY_VISION: return 5;
                    default: return 6;
                }
            case HEVC_FIRST:
                switch (family) {
                    case HEVC: return 0;
                    case AV1: return 1;
                    case VP9: return 2;
                    case AVC: return 3;
                    case VP8: return 4;
                    case DOLBY_VISION: return 5;
                    default: return 6;
                }
            case AVC_FIRST:
                switch (family) {
                    case AVC: return 0;
                    case VP9: return 1;
                    case HEVC: return 2;
                    case AV1: return 3;
                    case VP8: return 4;
                    case DOLBY_VISION: return 5;
                    default: return 6;
                }
            case AUTO:
            case LOWEST_BANDWIDTH:
            default:
                return 0;
        }
    }

    /** Identifies the video codec family from a DASH {@code codecs} attribute or MIME type. */
    public static Family detect(@Nullable String codecs, @Nullable String mimeType) {
        if (codecs != null) {
            for (String part : codecs.split(",")) {
                String c = part.trim().toLowerCase(Locale.ROOT);
                if (c.isEmpty()) continue;
                if (c.startsWith("dvh1") || c.startsWith("dvhe") || c.startsWith("dvav")
                        || c.startsWith("dva1") || c.startsWith("dav1")) {
                    return Family.DOLBY_VISION;
                }
                if (c.startsWith("av01") || c.equals("av1")) return Family.AV1;
                if (c.startsWith("vp09") || c.startsWith("vp9")) return Family.VP9;
                if (c.startsWith("hvc1") || c.startsWith("hev1") || c.startsWith("hevc") || c.startsWith("h265")) {
                    return Family.HEVC;
                }
                if (c.startsWith("avc1") || c.startsWith("avc3") || c.startsWith("avc") || c.startsWith("h264")) {
                    return Family.AVC;
                }
                if (c.startsWith("vp08") || c.startsWith("vp8")) return Family.VP8;
            }
        }
        if (mimeType != null) {
            String m = mimeType.trim().toLowerCase(Locale.ROOT);
            if (m.contains("av01") || m.contains("av1")) return Family.AV1;
            if (m.contains("vp9") || m.contains("vp09")) return Family.VP9;
            if (m.contains("hevc") || m.contains("h265")) return Family.HEVC;
            if (m.contains("avc") || m.contains("h264")) return Family.AVC;
            if (m.contains("vp8") || m.contains("vp08")) return Family.VP8;
            if (m.contains("dolby-vision")) return Family.DOLBY_VISION;
        }
        return Family.OTHER;
    }

    /** Short human-readable label for a decoder MIME type like {@code video/av01}. */
    public static String friendlyMime(@Nullable String mime) {
        if (mime == null) return "Unknown";
        switch (mime.toLowerCase(Locale.ROOT)) {
            case "video/av01": return "AV1";
            case "video/x-vnd.on2.vp9": return "VP9";
            case "video/hevc": return "H.265";
            case "video/avc": return "H.264";
            case "video/x-vnd.on2.vp8": return "VP8";
            case "video/dolby-vision": return "Dolby Vision";
            default: return mime;
        }
    }
}
