/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * Detects Facebook prefetch bursts (when Facebook parses many video manifests in a short window
 * while scrolling feed or Reels). When distinct manifests seen in {@link #WINDOW_MS} exceed
 * {@link PrefetchBurstLimit#maxFullManifests}, extra manifests are treated as burst prefetches:
 * throttled to minimal quality + single track, and {@link VideoBuffer} tightens its buffer cap.
 *
 * <p>Never stores raw URLs or tokens — only integer hashes of manifest identifiers.
 */
public final class PrefetchGuard {
    /** Sliding window used to detect prefetch bursts. */
    static final long WINDOW_MS = 10_000L;

    /** How long after a burst detection VideoBuffer keeps tightened ahead-buffer capping active. */
    static final long BURST_COOLDOWN_MS = 6_000L;

    /** Tight ahead-buffer cap (ms) while a prefetch burst is active. */
    public static final int BURST_BUFFER_HIGH_MS = 2_000;
    public static final int BURST_BUFFER_LOW_MS = 1_000;

    /** Hard cap on tracked fingerprints so memory stays bounded. */
    private static final int MAX_TRACKED = 64;

    private static final Object LOCK = new Object();
    private static final LinkedHashMap<String, Long> RECENT = new LinkedHashMap<>(16, 0.75f, true);
    private static volatile long lastBurstAt = -1L;
    private static volatile int burstThrottledCount;

    interface Clock {
        long nowMs();
    }

    static volatile Clock clock = () -> {
        try {
            return SystemClock.uptimeMillis();
        } catch (Throwable ignored) {
            return System.currentTimeMillis();
        }
    };

    private PrefetchGuard() {
    }

    /**
     * Records a parsed manifest with safe [fingerprint] (never a URL). Returns {@code true} if this
     * manifest should be throttled as a burst prefetch according to [limit].
     */
    public static boolean checkAndRecord(@Nullable String fingerprint, @Nullable PrefetchBurstLimit limit) {
        if (limit == null || limit == PrefetchBurstLimit.OFF) return false;
        long now = clock.nowMs();
        String key = fingerprint != null && !fingerprint.isEmpty() ? fingerprint : ("anon_" + now);
        synchronized (LOCK) {
            pruneLocked(now);
            Long existing = RECENT.get(key);
            RECENT.put(key, now);
            while (RECENT.size() > MAX_TRACKED) {
                Iterator<Map.Entry<String, Long>> it = RECENT.entrySet().iterator();
                if (it.hasNext()) {
                    it.next();
                    it.remove();
                } else {
                    break;
                }
            }
            // Re-parsing an already-seen manifest keeps its earlier slot without counting twice.
            int distinctCount = RECENT.size();
            boolean isBurst = existing == null && distinctCount > limit.maxFullManifests;
            if (isBurst) {
                lastBurstAt = now;
                burstThrottledCount++;
            }
            return isBurst;
        }
    }

    /** Whether a prefetch burst occurred recently, so {@link VideoBuffer} should tighten its cap. */
    public static boolean isBurstActive() {
        try {
            if (!Utils.settingsReady() || HushfacebookPause.isPaused()) return false;
            PrefetchBurstLimit limit = Settings.PREFETCH_BURST_LIMIT.get();
            if (limit == null || limit == PrefetchBurstLimit.OFF) return false;
            long burst = lastBurstAt;
            if (burst < 0) return false;
            long now = clock.nowMs();
            return now >= burst && now - burst <= BURST_COOLDOWN_MS;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Total manifests throttled as burst prefetches in this process run. */
    public static int throttledCount() {
        return burstThrottledCount;
    }

    /** Distinct manifests currently inside the sliding window. */
    public static int activeWindowCount() {
        synchronized (LOCK) {
            pruneLocked(clock.nowMs());
            return RECENT.size();
        }
    }

    private static void pruneLocked(long now) {
        Iterator<Map.Entry<String, Long>> it = RECENT.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Long> entry = it.next();
            long age = now - entry.getValue();
            if (age < 0 || age > WINDOW_MS) it.remove();
        }
    }

    public static void resetForTests() {
        synchronized (LOCK) {
            RECENT.clear();
            lastBurstAt = -1L;
            burstThrottledCount = 0;
        }
    }
}
