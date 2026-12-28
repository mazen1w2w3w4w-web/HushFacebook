/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import androidx.annotation.Nullable;

/**
 * Which network types Data Saver manifest filtering applies to.
 */
public enum NetworkScope {
    ALL_NETWORKS("all"),
    MOBILE_DATA_ONLY("mobile_only"),
    SEPARATE_WIFI_QUALITY("separate_wifi");

    public final String fileValue;

    NetworkScope(String fileValue) {
        this.fileValue = fileValue;
    }

    @Nullable
    public static NetworkScope fromFile(@Nullable Object value) {
        if (!(value instanceof String)) return null;
        for (NetworkScope choice : values()) {
            if (choice.fileValue.equals(value)) return choice;
        }
        return null;
    }
}
