/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import androidx.annotation.Nullable;

/**
 * How much of a video Video buffer has the player load before it plays and keep loaded ahead
 * (#526). {@link #FACEBOOK}, the default, leaves every number as Facebook's player works it out.
 * {@link #LOW} caps them, so videos start sooner on less, and the larger two only ever raise them,
 * so a number Facebook already sets higher stays Facebook's.
 */
public enum BufferSize {
    FACEBOOK("facebook", 0, 0, 0, 0),
    TWO_SECONDS("2s", 400, 800, 1_000, 2_000),
    THREE_SECONDS("3s", 450, 900, 1_500, 3_000),
    FIVE_SECONDS("5s", 500, 1_000, 2_000, 5_000),
    EIGHT_SECONDS("8s", 500, 1_000, 3_500, 8_000),
    LOW("low", 500, 1_000, 5_000, 10_000),
    FIFTEEN_SECONDS("15s", 750, 1_500, 7_500, 15_000),
    TWENTY_SECONDS("20s", 1_000, 2_000, 10_000, 20_000),
    MEDIUM("medium", 1_500, 3_000, 15_000, 30_000),
    MAXIMUM("maximum", 3_000, 5_000, 30_000, 60_000);

    /** What a settings file holds for this choice. It never changes once written. */
    public final String fileValue;
    /** Milliseconds loaded before a video starts. */
    public final int startMs;
    /** Milliseconds loaded before a video plays again after it stalled. */
    public final int afterStallMs;
    /** Milliseconds ahead below which the player always loads more. */
    public final int aheadLowMs;
    /** Milliseconds ahead past which the player stops loading. */
    public final int aheadHighMs;

    BufferSize(String fileValue, int startMs, int afterStallMs, int aheadLowMs, int aheadHighMs) {
        this.fileValue = fileValue;
        this.startMs = startMs;
        this.afterStallMs = afterStallMs;
        this.aheadLowMs = aheadLowMs;
        this.aheadHighMs = aheadHighMs;
    }

    /** Whether this choice's numbers are a ceiling on Facebook's rather than a floor under them. */
    public boolean caps() {
        return this == TWO_SECONDS || this == THREE_SECONDS || this == FIVE_SECONDS
                || this == EIGHT_SECONDS || this == LOW || this == FIFTEEN_SECONDS
                || this == TWENTY_SECONDS;
    }

    /** The choice a settings file names, or null when it names none this build knows. */
    @Nullable
    public static BufferSize fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (BufferSize choice : values()) {
            if (choice.fileValue.equals(value)) return choice;
        }
        return null;
    }
}
