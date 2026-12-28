/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import androidx.annotation.Nullable;

/**
 * Daily limit on how many times Facebook is opened before showing a mindful reminder.
 */
public enum DailyOpensLimit {
    OFF(0, "off"),
    OPENS_5(5, "5"),
    OPENS_10(10, "10"),
    OPENS_15(15, "15"),
    OPENS_20(20, "20"),
    OPENS_30(30, "30"),
    OPENS_50(50, "50");

    public final int maxOpens;
    public final String fileValue;

    DailyOpensLimit(int maxOpens, String fileValue) {
        this.maxOpens = maxOpens;
        this.fileValue = fileValue;
    }

    @Nullable
    public static DailyOpensLimit fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (DailyOpensLimit choice : values()) {
            if (choice.fileValue.equals(value)) return choice;
        }
        return null;
    }
}
