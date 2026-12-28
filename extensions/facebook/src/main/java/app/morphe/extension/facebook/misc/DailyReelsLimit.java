/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import androidx.annotation.Nullable;

/**
 * Daily limit on distinct video streams/reels watched before showing a gentle Arabic break prompt.
 */
public enum DailyReelsLimit {
    OFF(0, "off"),
    REELS_5(5, "5"),
    REELS_10(10, "10"),
    REELS_15(15, "15"),
    REELS_20(20, "20"),
    REELS_30(30, "30"),
    REELS_50(50, "50"),
    REELS_100(100, "100");

    public final int maxReels;
    public final String fileValue;

    DailyReelsLimit(int maxReels, String fileValue) {
        this.maxReels = maxReels;
        this.fileValue = fileValue;
    }

    @Nullable
    public static DailyReelsLimit fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (DailyReelsLimit choice : values()) {
            if (choice.fileValue.equals(value)) return choice;
        }
        return null;
    }
}
