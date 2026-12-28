/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import androidx.annotation.Nullable;

/**
 * Maximum frame rate cap for DASH manifest video filtering.
 */
public enum FpsCap {
    AUTO(0.0, "auto"),
    FPS_25(25.5, "25fps"),
    FPS_30(30.5, "30fps"),
    FPS_60(60.5, "60fps");

    /** Maximum allowed fps (with 0.5 headroom for NTSC 23.976/29.97/59.94); 0 means uncapped. */
    public final double maxFps;
    public final String fileValue;

    FpsCap(double maxFps, String fileValue) {
        this.maxFps = maxFps;
        this.fileValue = fileValue;
    }

    @Nullable
    public static FpsCap fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (FpsCap choice : values()) {
            if (choice.fileValue.equals(value)) return choice;
        }
        return null;
    }
}
