/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import androidx.annotation.Nullable;

/**
 * Tie-breaking priority between resolution target, video codec preference, and bandwidth.
 */
public enum CodecSelectionMode {
    /** Match target resolution first, then pick best codec, then lowest bitrate. */
    QUALITY_FIRST("quality_first"),
    /** Pick best codec family first, then match target resolution, then lowest bitrate. */
    CODEC_FIRST("codec_first"),
    /** Pick the strictly lowest bandwidth video rendition at or below the target resolution. */
    LOWEST_BITRATE("lowest_bitrate");

    public final String fileValue;

    CodecSelectionMode(String fileValue) {
        this.fileValue = fileValue;
    }

    @Nullable
    public static CodecSelectionMode fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (CodecSelectionMode choice : values()) {
            if (choice.fileValue.equals(value)) return choice;
        }
        return null;
    }
}
