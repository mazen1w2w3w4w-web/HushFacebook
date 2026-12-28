/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * The quality a video starts playing at: Facebook's own choice, the lowest rung, a ceiling, or the
 * highest rung.
 *
 * <p>A rung is one of the qualities Facebook's player can switch between for a video, and it's
 * counted the way Facebook's own quality menu counts it, by the label Facebook gives it, such as
 * {@code 720p}. A label isn't a picture size: a reel's 270p to 720p rungs can all be 720x1280 at
 * rising bit rates. A ceiling is a wish, not a condition, the same as the Download quality's: it
 * takes the best rung at or under it, and a video with nothing that low plays the lowest rung above
 * it.
 *
 * <p>Like {@code CommentOrder}, this holds no Android type and reads no setting, and the name a
 * person reads is the settings screen's, in the phone's language.
 */
public enum PlaybackQuality {
    AUTO(-1, "auto"),
    DATA_SAVER(0, "data_saver"),
    P144(144, "144p"),
    P240(240, "240p"),
    P270(270, "270p"),
    P360(360, "360p"),
    P480(480, "480p"),
    P540(540, "540p"),
    P640(640, "640p"),
    P720(720, "720p"),
    P1080(1080, "1080p"),
    P1440(1440, "1440p"),
    P2160(2160, "2160p"),
    HIGHEST(Integer.MAX_VALUE, "highest");

    /** The target rung this choice wants: MAX_VALUE for the highest, 0 for the lowest, -1 for Facebook's. */
    final int ceiling;

    /** What a settings file holds for this choice, and what a log line calls it. It never changes once written. */
    public final String fileValue;

    PlaybackQuality(int ceiling, String fileValue) {
        this.ceiling = ceiling;
        this.fileValue = fileValue;
    }

    /** The numeric height/class target in pixels (0 for lowest, -1 for Auto, MAX_VALUE for highest). */
    public int target() {
        return ceiling;
    }

    /** The choice a settings file names, or null when it names none this build knows. */
    @Nullable
    public static PlaybackQuality fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (PlaybackQuality quality : values()) {
            if (quality.fileValue.equals(value)) return quality;
        }
        return null;
    }

    /**
     * The label among [labels] this choice plays using {@link QualityFallback#PREFER_LOWER}, or
     * null for {@link #AUTO} and when no label states a quality.
     */
    @Nullable
    public String pick(@Nullable Iterable<String> labels) {
        return pick(labels, QualityFallback.PREFER_LOWER);
    }

    /**
     * The label among [labels] this choice plays using [fallback] when the exact rung isn't offered,
     * or null for {@link #AUTO} and when no label states a quality. A null or unreadable label is
     * skipped: audio tracks have none.
     */
    @Nullable
    public String pick(@Nullable Iterable<String> labels, @Nullable QualityFallback fallback) {
        if (this == AUTO || labels == null) return null;
        QualityFallback rule = fallback == null ? QualityFallback.PREFER_LOWER : fallback;
        String picked = null;
        int pickedQuality = 0;
        for (String label : labels) {
            int quality = qualityOf(label);
            if (quality <= 0) continue;
            if (picked == null || better(quality, pickedQuality, rule)) {
                picked = label;
                pickedQuality = quality;
            }
        }
        return picked;
    }

    /** Whether a rung of quality [a] suits this choice better than one of [b] under [fallback]. */
    public boolean better(int a, int b, QualityFallback fallback) {
        if (ceiling == 0) return a < b;
        if (ceiling == Integer.MAX_VALUE) return a > b;
        if (a == ceiling && b != ceiling) return true;
        if (b == ceiling && a != ceiling) return false;
        switch (fallback) {
            case PREFER_HIGHER: {
                boolean aboveA = a >= ceiling;
                boolean aboveB = b >= ceiling;
                if (aboveA != aboveB) return aboveA;
                return aboveA ? a < b : a > b;
            }
            case NEAREST_LOWER_TIE: {
                int diffA = Math.abs(a - ceiling);
                int diffB = Math.abs(b - ceiling);
                if (diffA != diffB) return diffA < diffB;
                return a < b;
            }
            case NEAREST_HIGHER_TIE: {
                int diffA = Math.abs(a - ceiling);
                int diffB = Math.abs(b - ceiling);
                if (diffA != diffB) return diffA < diffB;
                return a > b;
            }
            case CAP_ONLY:
            case PREFER_LOWER:
            default: {
                boolean fitsA = a <= ceiling;
                boolean fitsB = b <= ceiling;
                if (fitsA != fitsB) return fitsA;
                return fitsA ? a > b : a < b;
            }
        }
    }

    /** Resolution in a label like {@code 360p}, {@code 720p60}, {@code 2K}, or {@code 4K}. Keep the original label for the player. */
    public static int qualityOf(@Nullable String label) {
        if (label == null) return 0;
        String text = label.trim().toLowerCase(Locale.US);
        if (text.equals("4k") || text.equals("uhd")) return 2160;
        if (text.equals("2k") || text.equals("qhd")) return 1440;
        int digits = text.indexOf('p');
        if (digits < 3 || digits > 4) return 0;
        int suffix = text.length() - digits - 1;
        if (suffix != 0) {
            if (suffix > 3 || text.charAt(digits + 1) == '0') return 0;
            for (int i = digits + 1; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c < '0' || c > '9') return 0;
            }
        }
        int quality = 0;
        for (int i = 0; i < digits; i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') return 0;
            quality = quality * 10 + (c - '0');
        }
        return quality;
    }
}
