/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import androidx.annotation.Nullable;

/**
 * Corner placement for the live video & audio codec overlay pill.
 */
public enum OverlayPosition {
    TOP_START("top_start"),
    TOP_END("top_end"),
    BOTTOM_START("bottom_start"),
    BOTTOM_END("bottom_end");

    public final String fileValue;

    OverlayPosition(String fileValue) {
        this.fileValue = fileValue;
    }

    @Nullable
    public static OverlayPosition fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (OverlayPosition choice : values()) {
            if (choice.fileValue.equals(value)) return choice;
        }
        return null;
    }
}
