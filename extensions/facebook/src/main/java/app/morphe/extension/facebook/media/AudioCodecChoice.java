/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * Preferred audio codec cascade for DASH manifest filtering.
 */
public enum AudioCodecChoice {
    AUTO("auto"),
    /** Most data-saving: picks the lowest bitrate audio track per language regardless of codec. */
    LOWEST_BITRATE("lowest_bitrate"),
    /** Best quality per kilobit: Opus -> xHE-AAC -> HE-AAC v2 -> HE-AAC v1 -> AAC-LC -> other. */
    OPUS_FIRST("opus_first"),
    /** xHE-AAC -> HE-AAC v2 -> HE-AAC v1 -> Opus -> AAC-LC -> other. */
    XHE_AAC_FIRST("xhe_aac_first"),
    /** HE-AAC v2 -> HE-AAC v1 -> xHE-AAC -> Opus -> AAC-LC -> other. */
    HE_AAC_V2_FIRST("he_aac_v2_first"),
    /** HE-AAC v1 -> HE-AAC v2 -> xHE-AAC -> Opus -> AAC-LC -> other. */
    HE_AAC_V1_FIRST("he_aac_v1_first"),
    /** AAC-LC -> HE-AAC v1 -> HE-AAC v2 -> xHE-AAC -> Opus -> other (widest compatibility). */
    AAC_FIRST("aac_first"),
    /** Opus only when available; falls back safely to xHE-AAC -> HE-AAC v2 -> HE-AAC v1 -> AAC-LC if absent. */
    OPUS_ONLY("opus_only"),
    /** AAC only when available (AAC-LC/HE-AAC/xHE-AAC); falls back safely to Opus if absent. */
    AAC_ONLY("aac_only");

    /** Recognized audio codec families parsed from DASH {@code codecs} or {@code mimeType}. */
    public enum Family {
        OPUS("Opus"),
        XHE_AAC("xHE-AAC"),
        HE_AAC_V2("HE-AAC v2"),
        HE_AAC_V1("HE-AAC v1"),
        AAC_LC("AAC-LC"),
        AC3_EC3("Dolby"),
        OTHER("Other");

        public final String displayName;

        Family(String displayName) {
            this.displayName = displayName;
        }
    }

    public final String fileValue;

    AudioCodecChoice(String fileValue) {
        this.fileValue = fileValue;
    }

    @Nullable
    public static AudioCodecChoice fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (AudioCodecChoice choice : values()) {
            if (choice.fileValue.equals(value)) return choice;
        }
        return null;
    }

    /** Lower rank is preferred. */
    public int rank(Family family) {
        switch (this) {
            case OPUS_FIRST:
            case OPUS_ONLY:
                switch (family) {
                    case OPUS: return 0;
                    case XHE_AAC: return 1;
                    case HE_AAC_V2: return 2;
                    case HE_AAC_V1: return 3;
                    case AAC_LC: return 4;
                    case AC3_EC3: return 5;
                    default: return 6;
                }
            case XHE_AAC_FIRST:
                switch (family) {
                    case XHE_AAC: return 0;
                    case HE_AAC_V2: return 1;
                    case HE_AAC_V1: return 2;
                    case OPUS: return 3;
                    case AAC_LC: return 4;
                    case AC3_EC3: return 5;
                    default: return 6;
                }
            case HE_AAC_V2_FIRST:
                switch (family) {
                    case HE_AAC_V2: return 0;
                    case HE_AAC_V1: return 1;
                    case XHE_AAC: return 2;
                    case OPUS: return 3;
                    case AAC_LC: return 4;
                    case AC3_EC3: return 5;
                    default: return 6;
                }
            case HE_AAC_V1_FIRST:
                switch (family) {
                    case HE_AAC_V1: return 0;
                    case HE_AAC_V2: return 1;
                    case XHE_AAC: return 2;
                    case OPUS: return 3;
                    case AAC_LC: return 4;
                    case AC3_EC3: return 5;
                    default: return 6;
                }
            case AAC_FIRST:
                switch (family) {
                    case AAC_LC: return 0;
                    case HE_AAC_V1: return 1;
                    case HE_AAC_V2: return 2;
                    case XHE_AAC: return 3;
                    case OPUS: return 4;
                    case AC3_EC3: return 5;
                    default: return 6;
                }
            case AAC_ONLY:
                switch (family) {
                    case XHE_AAC:
                    case HE_AAC_V2:
                    case HE_AAC_V1:
                    case AAC_LC:
                        return 0;
                    case OPUS: return 1;
                    case AC3_EC3: return 2;
                    default: return 3;
                }
            case AUTO:
            case LOWEST_BITRATE:
            default:
                return 0;
        }
    }

    /** Identifies the audio codec family from a DASH {@code codecs} attribute or MIME type. */
    public static Family detect(@Nullable String codecs, @Nullable String mimeType) {
        if (codecs != null) {
            for (String part : codecs.split(",")) {
                String c = part.trim().toLowerCase(Locale.ROOT);
                if (c.isEmpty()) continue;
                if (c.equals("opus") || c.startsWith("opus.")) return Family.OPUS;
                if (c.startsWith("mp4a.40.42")) return Family.XHE_AAC;
                if (c.startsWith("mp4a.40.29")) return Family.HE_AAC_V2;
                if (c.startsWith("mp4a.40.5") || c.startsWith("mp4a.40.05")) return Family.HE_AAC_V1;
                if (c.startsWith("mp4a.40.2") || c.startsWith("mp4a.40.02") || c.equals("mp4a")) {
                    return Family.AAC_LC;
                }
                if (c.startsWith("ec-3") || c.startsWith("ac-3") || c.startsWith("ac-4")) {
                    return Family.AC3_EC3;
                }
            }
        }
        if (mimeType != null) {
            String m = mimeType.trim().toLowerCase(Locale.ROOT);
            if (m.contains("opus")) return Family.OPUS;
            if (m.contains("mp4a") || m.contains("aac")) return Family.AAC_LC;
            if (m.contains("eac3") || m.contains("ac3")) return Family.AC3_EC3;
        }
        return Family.OTHER;
    }

    /** Short human-readable label for a decoder MIME type like {@code audio/opus}. */
    public static String friendlyMime(@Nullable String mime) {
        if (mime == null) return "Unknown";
        switch (mime.toLowerCase(Locale.ROOT)) {
            case "audio/opus": return "Opus";
            case "audio/mp4a-latm": return "AAC";
            case "audio/eac3":
            case "audio/eac3-joc": return "E-AC-3";
            case "audio/ac3": return "AC-3";
            case "audio/vorbis": return "Vorbis";
            case "audio/flac": return "FLAC";
            default: return mime;
        }
    }
}
