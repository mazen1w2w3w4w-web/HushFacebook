/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import androidx.annotation.Nullable;

/**
 * How {@link PlaybackQuality} chooses a rung when the exact requested resolution is missing.
 */
public enum QualityFallback {
    /** Exact match, else the highest rung below the target, else the lowest rung above it. */
    PREFER_LOWER("prefer_lower"),
    /** Exact match, else the closest rung in pixels; ties pick the lower rung to save data. */
    NEAREST_LOWER_TIE("nearest_lower"),
    /** Exact match, else the lowest rung above the target, else the highest rung below it. */
    PREFER_HIGHER("prefer_higher"),
    /** Exact match, else the closest rung in pixels; ties pick the higher rung. */
    NEAREST_HIGHER_TIE("nearest_higher"),
    /** Never go above the target when any rung at or below it exists; else take the lowest above. */
    CAP_ONLY("cap_only");

    public final String fileValue;

    QualityFallback(String fileValue) {
        this.fileValue = fileValue;
    }

    @Nullable
    public static QualityFallback fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (QualityFallback choice : values()) {
            if (choice.fileValue.equals(value)) return choice;
        }
        return null;
    }
}
