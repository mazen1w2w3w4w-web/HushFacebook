/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import androidx.annotation.Nullable;

/**
 * How many distinct video manifests can parse inside a short sliding window before extra
 * burst-prefetched manifests are throttled to minimum quality and a single track.
 */
public enum PrefetchBurstLimit {
    OFF(0, "off"),
    AFTER_1(1, "after_1"),
    AFTER_2(2, "after_2"),
    AFTER_3(3, "after_3"),
    AFTER_5(5, "after_5");

    /** Allowed distinct manifests inside the sliding window before burst throttling activates. */
    public final int maxFullManifests;
    public final String fileValue;

    PrefetchBurstLimit(int maxFullManifests, String fileValue) {
        this.maxFullManifests = maxFullManifests;
        this.fileValue = fileValue;
    }

    @Nullable
    public static PrefetchBurstLimit fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (PrefetchBurstLimit choice : values()) {
            if (choice.fileValue.equals(value)) return choice;
        }
        return null;
    }
}
