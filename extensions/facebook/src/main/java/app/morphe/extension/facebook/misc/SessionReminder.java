/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import androidx.annotation.Nullable;

/**
 * Periodic session reminder interval in minutes while browsing Facebook.
 */
public enum SessionReminder {
    OFF(0, "off"),
    MIN_10(10, "10m"),
    MIN_15(15, "15m"),
    MIN_20(20, "20m"),
    MIN_30(30, "30m"),
    MIN_45(45, "45m"),
    MIN_60(60, "60m");

    public final int minutes;
    public final String fileValue;

    SessionReminder(int minutes, String fileValue) {
        this.minutes = minutes;
        this.fileValue = fileValue;
    }

    @Nullable
    public static SessionReminder fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (SessionReminder choice : values()) {
            if (choice.fileValue.equals(value)) return choice;
        }
        return null;
    }
}
