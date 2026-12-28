/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import androidx.annotation.Nullable;

/**
 * Maximum audio bitrate cap for DASH manifest filtering (bits per second).
 */
public enum AudioBitrateCap {
    AUTO(0, "auto"),
    LOWEST(1, "lowest"),
    KBPS_32(32_000, "32k"),
    KBPS_48(48_000, "48k"),
    KBPS_64(64_000, "64k"),
    KBPS_96(96_000, "96k"),
    KBPS_128(128_000, "128k");

    /** Maximum bits per second; 0 means uncapped, 1 means always lowest available. */
    public final int maxBps;
    public final String fileValue;

    AudioBitrateCap(int maxBps, String fileValue) {
        this.maxBps = maxBps;
        this.fileValue = fileValue;
    }

    @Nullable
    public static AudioBitrateCap fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (AudioBitrateCap choice : values()) {
            if (choice.fileValue.equals(value)) return choice;
        }
        return null;
    }
}
