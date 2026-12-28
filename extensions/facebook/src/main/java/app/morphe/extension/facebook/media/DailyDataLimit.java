/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import androidx.annotation.Nullable;

/**
 * Daily data budget warning threshold (in megabytes, decimal 1,000,000 bytes).
 */
public enum DailyDataLimit {
    OFF(0, "off"),
    MB_50(50, "50mb"),
    MB_100(100, "100mb"),
    MB_150(150, "150mb"),
    MB_200(200, "200mb"),
    MB_300(300, "300mb"),
    MB_500(500, "500mb"),
    MB_750(750, "750mb"),
    GB_1(1000, "1gb"),
    GB_2(2000, "2gb");

    public final int megabytes;
    public final String fileValue;

    DailyDataLimit(int megabytes, String fileValue) {
        this.megabytes = megabytes;
        this.fileValue = fileValue;
    }

    public long bytes() {
        return megabytes * 1_000_000L;
    }

    @Nullable
    public static DailyDataLimit fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (DailyDataLimit choice : values()) {
            if (choice.fileValue.equals(value)) return choice;
        }
        return null;
    }
}
