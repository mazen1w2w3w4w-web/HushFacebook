/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.content.Context;
import android.net.ConnectivityManager;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * Smart DASH manifest filter for saving mobile data. Runs right after {@link SdrRenditions} inside
 * Facebook's verified {@code DashManifestHelper2} parse hook — the single path every playback,
 * prefetch, and streaming DASH manifest goes through.
 *
 * <p>Filters video renditions by target resolution ({@code FBQualityLabel} first, then
 * {@code min(width, height)}), smart fallback direction, video codec cascade (default
 * {@code AV1 -> VP9 -> H.265 -> H.264 -> VP8}), FPS cap, lowest bitrate preference, and optional
 * single-track lock. Filters audio renditions safely per language/role group so original vs dubbed
 * tracks stay intact (default {@code Opus -> xHE-AAC -> HE-AAC v2 -> HE-AAC -> AAC-LC}, capped at
 * 64 kbps). Also detects burst prefetches via {@link PrefetchGuard} and enforces Wi-Fi/mobile
 * network scope and daily data budget auto-throttling.
 *
 * <p>Safety invariants: never strips all video renditions from a manifest that had video, never
 * strips all audio renditions from an audio language group, never stores raw URLs or tokens, and
 * always fails open returning the original manifest unchanged on any error.
 */
public final class DataSaverManifest {
    private static final Pattern ADAPTATION_SET = Pattern.compile("<AdaptationSet\\b[\\s\\S]*?</AdaptationSet\\s*>");
    private static final Pattern REPRESENTATION = Pattern.compile(
            "<Representation\\b(?:[^>]*/>|[^>]*>[\\s\\S]*?</Representation\\s*>)");
    private static final Pattern ROLE_TAG = Pattern.compile("<Role\\b[^>]*>");
    private static final Pattern AUDIO_CHANNELS = Pattern.compile("<AudioChannelConfiguration\\b[^>]*>");
    private static final Pattern TRANSFER_PROP = Pattern.compile("<(?:Supplemental|Essential)Property\\b[^>]*>");
    private static final Pattern FIRST_SEGMENT_RANGE = Pattern.compile("FBFirstSegmentRange\\s*=\\s*\"(\\d+)-(\\d+)\"");

    interface MeteredProbe {
        boolean isMetered();
    }

    static volatile MeteredProbe meteredProbe = () -> {
        try {
            Context context = Utils.getContext();
            if (context == null) return true;
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            return cm == null || cm.isActiveNetworkMetered();
        } catch (Throwable ignored) {
            return true;
        }
    };

    /** Pure configuration snapshot for deterministic filtering and unit testing. */
    public static final class Config {
        public final PlaybackQuality targetQuality;
        public final PlaybackQuality wifiQuality;
        public final QualityFallback fallback;
        public final VideoCodecChoice videoCodec;
        public final CodecSelectionMode selectionMode;
        public final boolean skipVp8;
        public final FpsCap fpsCap;
        public final boolean preferLowestBitrate;
        public final boolean singleTrack;
        public final AudioCodecChoice audioCodec;
        public final AudioBitrateCap audioBitrateCap;
        public final NetworkScope networkScope;
        public final PrefetchBurstLimit burstLimit;
        public final PlaybackQuality burstQuality;
        public final boolean isMetered;
        public final boolean overBudgetAutoExtreme;
        public final boolean limitResolution;

        public Config(PlaybackQuality targetQuality,
                      PlaybackQuality wifiQuality,
                      QualityFallback fallback,
                      VideoCodecChoice videoCodec,
                      CodecSelectionMode selectionMode,
                      boolean skipVp8,
                      FpsCap fpsCap,
                      boolean preferLowestBitrate,
                      boolean singleTrack,
                      AudioCodecChoice audioCodec,
                      AudioBitrateCap audioBitrateCap,
                      NetworkScope networkScope,
                      PrefetchBurstLimit burstLimit,
                      PlaybackQuality burstQuality,
                      boolean isMetered,
                      boolean overBudgetAutoExtreme) {
            this(targetQuality, wifiQuality, fallback, videoCodec, selectionMode, skipVp8, fpsCap,
                    preferLowestBitrate, singleTrack, audioCodec, audioBitrateCap, networkScope,
                    burstLimit, burstQuality, isMetered, overBudgetAutoExtreme, true);
        }

        public Config(PlaybackQuality targetQuality,
                      PlaybackQuality wifiQuality,
                      QualityFallback fallback,
                      VideoCodecChoice videoCodec,
                      CodecSelectionMode selectionMode,
                      boolean skipVp8,
                      FpsCap fpsCap,
                      boolean preferLowestBitrate,
                      boolean singleTrack,
                      AudioCodecChoice audioCodec,
                      AudioBitrateCap audioBitrateCap,
                      NetworkScope networkScope,
                      PrefetchBurstLimit burstLimit,
                      PlaybackQuality burstQuality,
                      boolean isMetered,
                      boolean overBudgetAutoExtreme,
                      boolean limitResolution) {
            this.targetQuality = targetQuality == null ? PlaybackQuality.AUTO : targetQuality;
            this.wifiQuality = wifiQuality == null ? PlaybackQuality.P720 : wifiQuality;
            this.fallback = fallback == null ? QualityFallback.PREFER_LOWER : fallback;
            this.videoCodec = videoCodec == null ? VideoCodecChoice.AUTO : videoCodec;
            this.selectionMode = selectionMode == null ? CodecSelectionMode.QUALITY_FIRST : selectionMode;
            this.skipVp8 = skipVp8;
            this.fpsCap = fpsCap == null ? FpsCap.AUTO : fpsCap;
            this.preferLowestBitrate = preferLowestBitrate;
            this.singleTrack = singleTrack;
            this.audioCodec = audioCodec == null ? AudioCodecChoice.AUTO : audioCodec;
            this.audioBitrateCap = audioBitrateCap == null ? AudioBitrateCap.AUTO : audioBitrateCap;
            this.networkScope = networkScope == null ? NetworkScope.ALL_NETWORKS : networkScope;
            this.burstLimit = burstLimit == null ? PrefetchBurstLimit.OFF : burstLimit;
            this.burstQuality = burstQuality == null ? PlaybackQuality.DATA_SAVER : burstQuality;
            this.isMetered = isMetered;
            this.overBudgetAutoExtreme = overBudgetAutoExtreme;
            this.limitResolution = limitResolution;
        }
    }

    /** Result of filtering one manifest string. */
    public static final class Result {
        public final String manifest;
        public final int originalVideoCount;
        public final int keptVideoCount;
        public final int originalAudioCount;
        public final int keptAudioCount;
        public final boolean burstThrottled;
        public final ActiveCodecTracker.StreamRecord record;

        Result(String manifest, int originalVideoCount, int keptVideoCount,
               int originalAudioCount, int keptAudioCount, boolean burstThrottled,
               @Nullable ActiveCodecTracker.StreamRecord record) {
            this.manifest = manifest;
            this.originalVideoCount = originalVideoCount;
            this.keptVideoCount = keptVideoCount;
            this.originalAudioCount = originalAudioCount;
            this.keptAudioCount = keptAudioCount;
            this.burstThrottled = burstThrottled;
            this.record = record;
        }
    }

    private static final class Rendition {
        final int setIndex;
        final int start;
        final int end;
        final boolean video;
        final int resolution;
        final int width;
        final int height;
        final int bandwidth;
        final double fps;
        final String codecsRaw;
        final VideoCodecChoice.Family videoCodec;
        final AudioCodecChoice.Family audioCodec;
        final int sampleRate;
        final int channels;
        final boolean hdr;
        final String audioGroupKey;
        final long firstSegmentBytes;

        Rendition(int setIndex, int start, int end, boolean video, int resolution, int width, int height,
                  int bandwidth, double fps, String codecsRaw, VideoCodecChoice.Family videoCodec,
                  AudioCodecChoice.Family audioCodec, int sampleRate, int channels, boolean hdr,
                  String audioGroupKey, long firstSegmentBytes) {
            this.setIndex = setIndex;
            this.start = start;
            this.end = end;
            this.video = video;
            this.resolution = resolution;
            this.width = width;
            this.height = height;
            this.bandwidth = bandwidth;
            this.fps = fps;
            this.codecsRaw = codecsRaw == null ? "" : codecsRaw;
            this.videoCodec = videoCodec;
            this.audioCodec = audioCodec;
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.hdr = hdr;
            this.audioGroupKey = audioGroupKey == null ? "" : audioGroupKey;
            this.firstSegmentBytes = firstSegmentBytes;
        }
    }

    private static final class ParsedSet {
        final int start;
        final int end;
        final int totalRenditions;
        final List<Rendition> managedRenditions = new ArrayList<>();

        ParsedSet(int start, int end, int totalRenditions) {
            this.start = start;
            this.end = end;
            this.totalRenditions = totalRenditions;
        }
    }

    private static volatile boolean loggedOnce;
    private static final Object SEEN_LOCK = new Object();
    private static final Set<String> SEEN_FOR_LIMIT = new LinkedHashSet<>();

    private static void notifyNewVideoOnce(String fingerprint) {
        boolean isNew;
        synchronized (SEEN_LOCK) {
            isNew = SEEN_FOR_LIMIT.add(fingerprint);
            if (SEEN_FOR_LIMIT.size() > 128) {
                java.util.Iterator<String> it = SEEN_FOR_LIMIT.iterator();
                if (it.hasNext()) {
                    it.next();
                    it.remove();
                }
            }
        }
        if (isNew) {
            app.morphe.extension.facebook.misc.AntiAddictionGuard.onVideoLoaded();
        }
    }

    private DataSaverManifest() {
    }

    /**
     * Entry point called from {@link SdrRenditions#manifest(String)}. Fails open on any error.
     */
    @Nullable
    public static String manifest(@Nullable String manifest) {
        try {
            if (manifest == null || manifest.indexOf("<Representation") < 0) return manifest;
            if (!Utils.settingsReady() || HushfacebookPause.isPaused()) return manifest;
            boolean enabled = Settings.DATA_SAVER_MANIFEST.get();
            boolean trackHistory = Settings.TRACK_CODEC_HISTORY.get()
                    || Settings.SHOW_CODEC_OVERLAY.get()
                    || Settings.SHOW_CODEC_IN_VIDEO_MENU.get();
            if (!enabled && !trackHistory) return manifest;

            Config config = currentConfig();
            String fingerprint = manifestFingerprint(manifest);
            boolean burst = enabled && shouldApplyForNetwork(config)
                    && PrefetchGuard.checkAndRecord(fingerprint, config.burstLimit);
            notifyNewVideoOnce(fingerprint);

            if (!enabled || !shouldApplyForNetwork(config)) {
                // Still inspect passively so the Codec Inspector / overlay / More menu shows accurate info.
                Result observed = inspectOnly(manifest);
                if (observed.record != null) ActiveCodecTracker.recordManifest(observed.record);
                return manifest;
            }

            Result result = filter(manifest, config, burst);
            if (result.record != null) {
                ActiveCodecTracker.recordManifest(result.record);
                int skipped = Math.max(0, result.originalVideoCount - result.keptVideoCount)
                        + Math.max(0, result.originalAudioCount - result.keptAudioCount);
                if (skipped > 0 || result.record.estimatedSavedPercent > 0) {
                    DataBudgetTracker.recordFilterSaving(skipped, result.record.estimatedSavedPercent);
                    if (!loggedOnce) {
                        loggedOnce = true;
                        final int savedPct = result.record.estimatedSavedPercent;
                        final int keptV = result.keptVideoCount;
                        final int origV = result.originalVideoCount;
                        Logger.printDebug(() -> "DataSaverManifest: kept " + keptV + "/" + origV
                                + " video renditions (est. " + savedPct + "% saved)");
                    }
                }
            }
            return result.manifest;
        } catch (Throwable failure) {
            Logger.printDebug(() -> "DataSaverManifest: fell back to original manifest (" + failure.getClass().getSimpleName() + ")");
            return manifest;
        }
    }

    private static Config currentConfig() {
        return new Config(
                Settings.PLAYBACK_QUALITY.get(),
                Settings.WIFI_PLAYBACK_QUALITY.get(),
                Settings.QUALITY_FALLBACK.get(),
                Settings.PREFERRED_VIDEO_CODEC.get(),
                Settings.CODEC_SELECTION_MODE.get(),
                Settings.SKIP_VP8.get(),
                Settings.FPS_CAP.get(),
                Settings.PREFER_LOWEST_BITRATE.get(),
                Settings.SINGLE_TRACK_MANIFEST.get(),
                Settings.PREFERRED_AUDIO_CODEC.get(),
                Settings.AUDIO_BITRATE_CAP.get(),
                Settings.NETWORK_SCOPE.get(),
                Settings.PREFETCH_BURST_LIMIT.get(),
                Settings.PREFETCH_BURST_QUALITY.get(),
                meteredProbe.isMetered(),
                DataBudgetTracker.isOverBudgetAutoExtreme(),
                Settings.LIMIT_MANIFEST_RESOLUTION.get()
        );
    }

    static boolean shouldApplyForNetwork(Config config) {
        if (config.overBudgetAutoExtreme) return true;
        return config.networkScope != NetworkScope.MOBILE_DATA_ONLY || config.isMetered;
    }

    /** Pure passive parse for Codec Inspector when filtering is disabled or bypassed on Wi-Fi. */
    static Result inspectOnly(String manifest) {
        List<ParsedSet> sets = new ArrayList<>();
        List<Rendition> videos = new ArrayList<>();
        List<Rendition> audios = new ArrayList<>();
        parse(manifest, sets, videos, audios);
        ActiveCodecTracker.StreamRecord record = buildRecord(videos, videos, audios, audios, false);
        return new Result(manifest, videos.size(), videos.size(), audios.size(), audios.size(), false, record);
    }

    /** Pure filter entry point for unit testing and runtime execution. */
    public static Result filter(String manifest, Config config, boolean burstThrottled) {
        if (manifest == null || manifest.indexOf("<Representation") < 0) {
            return new Result(manifest, 0, 0, 0, 0, false, null);
        }
        List<ParsedSet> sets = new ArrayList<>();
        List<Rendition> videos = new ArrayList<>();
        List<Rendition> audios = new ArrayList<>();
        parse(manifest, sets, videos, audios);

        if (videos.isEmpty() && audios.isEmpty()) {
            return new Result(manifest, 0, 0, 0, 0, burstThrottled, null);
        }

        List<Rendition> keptVideos = videos.isEmpty() ? videos : selectVideos(videos, config, burstThrottled);
        if (keptVideos.isEmpty() && !videos.isEmpty()) keptVideos = videos;

        List<Rendition> keptAudios = audios.isEmpty() ? audios : selectAudios(audios, config, burstThrottled);
        if (keptAudios.isEmpty() && !audios.isEmpty()) keptAudios = audios;

        Set<Rendition> keepSet = new LinkedHashSet<>(keptVideos);
        keepSet.addAll(keptAudios);

        List<int[]> cuts = new ArrayList<>();
        for (ParsedSet set : sets) {
            List<int[]> setCuts = new ArrayList<>();
            for (Rendition r : set.managedRenditions) {
                if (!keepSet.contains(r)) {
                    setCuts.add(new int[]{r.start, r.end});
                }
            }
            if (setCuts.isEmpty()) continue;
            if (setCuts.size() == set.totalRenditions && set.totalRenditions == set.managedRenditions.size()) {
                cuts.add(new int[]{set.start, set.end});
            } else {
                cuts.addAll(setCuts);
            }
        }

        String out = manifest;
        if (!cuts.isEmpty()) {
            StringBuilder builder = new StringBuilder(manifest.length());
            int at = 0;
            for (int[] cut : cuts) {
                if (cut[0] < at) continue;
                builder.append(manifest, at, cut[0]);
                at = cut[1];
            }
            builder.append(manifest, at, manifest.length());
            out = builder.toString();
        }

        ActiveCodecTracker.StreamRecord record = buildRecord(videos, keptVideos, audios, keptAudios, burstThrottled);
        return new Result(out, videos.size(), keptVideos.size(), audios.size(), keptAudios.size(), burstThrottled, record);
    }

    private static List<Rendition> selectVideos(List<Rendition> all, Config config, boolean burst) {
        List<Rendition> pool = new ArrayList<>(all);

        // 1. Optional VP8 skip (only if non-VP8 exists).
        if (config.skipVp8 || burst) {
            List<Rendition> nonVp8 = new ArrayList<>();
            for (Rendition r : pool) {
                if (r.videoCodec != VideoCodecChoice.Family.VP8) nonVp8.add(r);
            }
            if (!nonVp8.isEmpty()) pool = nonVp8;
        }

        // 2. FPS cap (only if at least one rendition fits or has unknown fps).
        FpsCap effectiveFpsCap = burst || config.overBudgetAutoExtreme ? FpsCap.FPS_30 : config.fpsCap;
        if (effectiveFpsCap != FpsCap.AUTO) {
            List<Rendition> fpsOk = new ArrayList<>();
            for (Rendition r : pool) {
                if (r.fps <= 0 || r.fps <= effectiveFpsCap.maxFps) fpsOk.add(r);
            }
            if (!fpsOk.isEmpty()) pool = fpsOk;
        }

        // 3. Determine effective target resolution & track lock.
        PlaybackQuality target = effectiveVideoTarget(config, burst);
        boolean forceSingle = config.singleTrack || burst || config.overBudgetAutoExtreme;
        boolean lowestBitrate = config.preferLowestBitrate || burst || config.overBudgetAutoExtreme
                || config.videoCodec == VideoCodecChoice.LOWEST_BANDWIDTH;
        CodecSelectionMode mode = (burst || config.overBudgetAutoExtreme)
                ? CodecSelectionMode.LOWEST_BITRATE : config.selectionMode;

        // When resolution limiting and single-track lock are OFF, keep every resolution visible
        // in Facebook's Quality menu while still applying codec cascade & bitrate preference inside
        // each resolution rung.
        if (!config.limitResolution && !forceSingle && !burst && !config.overBudgetAutoExtreme) {
            return filterPerResolution(pool, config.videoCodec, lowestBitrate);
        }

        if (mode == CodecSelectionMode.CODEC_FIRST) {
            pool = narrowByCodec(pool, config.videoCodec);
            if (target != PlaybackQuality.AUTO) {
                pool = narrowByQuality(pool, target, config.fallback, false);
            }
        } else if (mode == CodecSelectionMode.LOWEST_BITRATE) {
            if (target != PlaybackQuality.AUTO && target != PlaybackQuality.HIGHEST) {
                pool = narrowByQuality(pool, target, QualityFallback.CAP_ONLY, true);
            }
            Rendition smallest = minBandwidth(pool, config.videoCodec);
            if (smallest != null) {
                if (forceSingle) return Collections.singletonList(smallest);
                List<Rendition> capped = new ArrayList<>();
                int targetRes = target == PlaybackQuality.DATA_SAVER ? smallest.resolution : target.target();
                for (Rendition r : pool) {
                    if (target == PlaybackQuality.AUTO || target == PlaybackQuality.HIGHEST || r.resolution <= Math.max(targetRes, smallest.resolution)) {
                        capped.add(r);
                    }
                }
                return capped.isEmpty() ? Collections.singletonList(smallest) : capped;
            }
        } else {
            // QUALITY_FIRST: match target resolution (e.g. 360p) first, then codec cascade.
            if (target != PlaybackQuality.AUTO) {
                pool = narrowByQuality(pool, target, config.fallback, false);
            }
            pool = narrowByCodec(pool, config.videoCodec);
        }

        if (forceSingle && target != PlaybackQuality.AUTO) {
            Rendition picked = lowestBitrate ? minBandwidth(pool, config.videoCodec) : maxBandwidth(pool);
            return picked != null ? Collections.singletonList(picked) : pool;
        }
        if (lowestBitrate && target != PlaybackQuality.AUTO && pool.size() > 1) {
            Rendition min = minBandwidth(pool, config.videoCodec);
            if (min != null) return Collections.singletonList(min);
        }
        return pool;
    }

    /**
     * Groups renditions by resolution so every resolution stays available in Facebook's Quality
     * sheet, narrowing each resolution bucket by preferred codec and optional lowest bitrate.
     */
    private static List<Rendition> filterPerResolution(List<Rendition> pool, VideoCodecChoice codecChoice,
                                                       boolean lowestBitrate) {
        if (pool.size() <= 1) return pool;
        Map<Integer, List<Rendition>> byRes = new LinkedHashMap<>();
        for (Rendition r : pool) {
            byRes.computeIfAbsent(r.resolution, k -> new ArrayList<>()).add(r);
        }
        List<Rendition> out = new ArrayList<>(byRes.size());
        for (List<Rendition> bucket : byRes.values()) {
            List<Rendition> narrowed = narrowByCodec(bucket, codecChoice);
            if (lowestBitrate && narrowed.size() > 1) {
                Rendition min = minBandwidth(narrowed, codecChoice);
                if (min != null) {
                    out.add(min);
                    continue;
                }
            }
            out.addAll(narrowed);
        }
        return out.isEmpty() ? pool : out;
    }

    private static PlaybackQuality effectiveVideoTarget(Config config, boolean burst) {
        if (burst) return config.burstQuality;
        if (config.overBudgetAutoExtreme) return PlaybackQuality.DATA_SAVER;
        if (config.networkScope == NetworkScope.SEPARATE_WIFI_QUALITY && !config.isMetered) {
            return config.wifiQuality;
        }
        return config.targetQuality;
    }

    private static List<Rendition> narrowByCodec(List<Rendition> pool, VideoCodecChoice choice) {
        if (pool.size() <= 1 || choice == VideoCodecChoice.AUTO || choice == VideoCodecChoice.LOWEST_BANDWIDTH) {
            return pool;
        }
        int bestRank = Integer.MAX_VALUE;
        for (Rendition r : pool) {
            int rank = choice.rank(r.videoCodec);
            if (rank < bestRank) bestRank = rank;
        }
        List<Rendition> out = new ArrayList<>();
        for (Rendition r : pool) {
            if (choice.rank(r.videoCodec) == bestRank) out.add(r);
        }
        return out.isEmpty() ? pool : out;
    }

    private static List<Rendition> narrowByQuality(List<Rendition> pool, PlaybackQuality target,
                                                   QualityFallback fallback, boolean keepAllAtOrBelow) {
        if (pool.size() <= 1 || target == PlaybackQuality.AUTO) return pool;
        List<Rendition> known = new ArrayList<>();
        for (Rendition r : pool) {
            if (r.resolution > 0) known.add(r);
        }
        if (known.isEmpty()) return pool;

        if (keepAllAtOrBelow && target.target() > 0 && target.target() < Integer.MAX_VALUE) {
            List<Rendition> under = new ArrayList<>();
            for (Rendition r : known) {
                if (r.resolution <= target.target()) under.add(r);
            }
            if (!under.isEmpty()) return under;
        }

        int bestRes = known.get(0).resolution;
        for (int i = 1; i < known.size(); i++) {
            int candidate = known.get(i).resolution;
            if (target.better(candidate, bestRes, fallback)) {
                bestRes = candidate;
            }
        }
        List<Rendition> out = new ArrayList<>();
        for (Rendition r : known) {
            if (r.resolution == bestRes) out.add(r);
        }
        return out.isEmpty() ? pool : out;
    }

    private static List<Rendition> selectAudios(List<Rendition> all, Config config, boolean burst) {
        AudioCodecChoice codecChoice = (config.overBudgetAutoExtreme || burst)
                ? AudioCodecChoice.LOWEST_BITRATE : config.audioCodec;
        AudioBitrateCap cap = config.overBudgetAutoExtreme ? AudioBitrateCap.KBPS_32
                : burst ? AudioBitrateCap.LOWEST : config.audioBitrateCap;
        boolean forceSingle = config.singleTrack || burst || config.overBudgetAutoExtreme;
        if (codecChoice == AudioCodecChoice.AUTO && cap == AudioBitrateCap.AUTO && !forceSingle) {
            return all;
        }

        // Preserve each language / role / track group separately so Original Audio is never lost.
        Map<String, List<Rendition>> groups = new LinkedHashMap<>();
        for (Rendition r : all) {
            groups.computeIfAbsent(r.audioGroupKey, k -> new ArrayList<>()).add(r);
        }

        List<Rendition> kept = new ArrayList<>();
        for (List<Rendition> group : groups.values()) {
            List<Rendition> pool = new ArrayList<>(group);

            if (cap == AudioBitrateCap.LOWEST || codecChoice == AudioCodecChoice.LOWEST_BITRATE) {
                Rendition min = minAudioBandwidth(pool);
                if (min != null) {
                    kept.add(min);
                    continue;
                }
            } else if (cap != AudioBitrateCap.AUTO && pool.size() > 1) {
                List<Rendition> fits = new ArrayList<>();
                for (Rendition r : pool) {
                    if (r.bandwidth > 0 && r.bandwidth <= cap.maxBps) fits.add(r);
                }
                if (!fits.isEmpty()) {
                    pool = fits;
                } else {
                    // Nothing under cap: pick lowest available above cap.
                    Rendition min = minAudioBandwidth(pool);
                    if (min != null) {
                        kept.add(min);
                        continue;
                    }
                }
            }

            if (codecChoice != AudioCodecChoice.AUTO && pool.size() > 1) {
                int bestRank = Integer.MAX_VALUE;
                for (Rendition r : pool) {
                    int rank = codecChoice.rank(r.audioCodec);
                    if (rank < bestRank) bestRank = rank;
                }
                List<Rendition> byCodec = new ArrayList<>();
                for (Rendition r : pool) {
                    if (codecChoice.rank(r.audioCodec) == bestRank) byCodec.add(r);
                }
                if (!byCodec.isEmpty()) pool = byCodec;
            }

            if (forceSingle && pool.size() > 1) {
                Rendition pick = config.preferLowestBitrate ? minAudioBandwidth(pool) : maxBandwidth(pool);
                if (pick != null) kept.add(pick);
                else kept.add(pool.get(0));
            } else {
                kept.addAll(pool);
            }
        }
        return kept;
    }

    @Nullable
    private static Rendition minBandwidth(List<Rendition> pool, VideoCodecChoice codecChoice) {
        Rendition best = null;
        for (Rendition r : pool) {
            if (best == null) {
                best = r;
                continue;
            }
            int bwR = r.bandwidth > 0 ? r.bandwidth : Integer.MAX_VALUE;
            int bwB = best.bandwidth > 0 ? best.bandwidth : Integer.MAX_VALUE;
            if (bwR < bwB) {
                best = r;
            } else if (bwR == bwB && codecChoice.rank(r.videoCodec) < codecChoice.rank(best.videoCodec)) {
                best = r;
            }
        }
        return best;
    }

    @Nullable
    private static Rendition minAudioBandwidth(List<Rendition> pool) {
        Rendition best = null;
        for (Rendition r : pool) {
            if (best == null) {
                best = r;
                continue;
            }
            int bwR = r.bandwidth > 0 ? r.bandwidth : Integer.MAX_VALUE;
            int bwB = best.bandwidth > 0 ? best.bandwidth : Integer.MAX_VALUE;
            if (bwR < bwB) best = r;
        }
        return best;
    }

    @Nullable
    private static Rendition maxBandwidth(List<Rendition> pool) {
        Rendition best = null;
        for (Rendition r : pool) {
            if (best == null || r.bandwidth > best.bandwidth) best = r;
        }
        return best;
    }

    private static void parse(String manifest, List<ParsedSet> sets,
                              List<Rendition> videos, List<Rendition> audios) {
        Matcher setMatcher = ADAPTATION_SET.matcher(manifest);
        int setIndex = 0;
        while (setMatcher.find()) {
            String set = setMatcher.group();
            int headerEnd = set.indexOf('>');
            if (headerEnd < 0) continue;
            String setHeader = set.substring(0, headerEnd + 1);
            int firstRep = set.indexOf("<Representation");
            String setOwn = firstRep < 0 ? set : set.substring(0, firstRep);

            String setContentType = attr(setHeader, "contentType");
            String setMime = attr(setHeader, "mimeType");
            String setCodecs = attr(setHeader, "codecs");
            int setWidth = intAttr(setHeader, "width");
            int setHeight = intAttr(setHeader, "height");
            double setFps = parseFps(attr(setHeader, "frameRate"));
            int setTransfer = SdrRenditions.transfer(setOwn);
            String setLang = attr(setHeader, "lang");
            String setTrackId = attr(setHeader, "audioTrackId");
            String setRole = firstAttr(ROLE_TAG, setOwn, "value");
            int setChannels = intValue(firstAttr(AUDIO_CHANNELS, setOwn, "value"));
            int setSampleRate = intAttr(setHeader, "audioSamplingRate");

            int totalReps = 0;
            ParsedSet parsedSet = new ParsedSet(setMatcher.start(), setMatcher.end(), 0);
            Matcher repMatcher = REPRESENTATION.matcher(set);
            List<Rendition> setManaged = new ArrayList<>();
            while (repMatcher.find()) {
                totalReps++;
                String rep = repMatcher.group();
                int repHeaderEnd = rep.indexOf('>');
                if (repHeaderEnd < 0) continue;
                String repHeader = rep.substring(0, repHeaderEnd + 1);

                String contentType = attr(repHeader, "contentType");
                if (contentType == null) contentType = setContentType;
                String mime = attr(repHeader, "mimeType");
                if (mime == null) mime = setMime;

                boolean isVideo = "video".equalsIgnoreCase(contentType)
                        || (contentType == null && mime != null && mime.toLowerCase(Locale.ROOT).startsWith("video/"));
                boolean isAudio = !isVideo && ("audio".equalsIgnoreCase(contentType)
                        || (contentType == null && mime != null && mime.toLowerCase(Locale.ROOT).startsWith("audio/")));
                if (!isVideo && !isAudio) continue;

                String codecs = attr(repHeader, "codecs");
                if (codecs == null) codecs = setCodecs;
                int bw = intAttr(repHeader, "bandwidth");
                if (bw <= 0) bw = intAttr(repHeader, "FBAvgBitrate");

                int start = setMatcher.start() + repMatcher.start();
                int end = setMatcher.start() + repMatcher.end();

                if (isVideo) {
                    int w = intAttr(repHeader, "width");
                    if (w <= 0) w = setWidth;
                    int h = intAttr(repHeader, "height");
                    if (h <= 0) h = setHeight;
                    // Prefer FBQualityLabel (crucial on portrait Reels where 360p can be 720x1280!).
                    int res = PlaybackQuality.qualityOf(attr(repHeader, "FBQualityLabel"));
                    if (res <= 0) {
                        if (w > 0 && h > 0) res = Math.min(w, h);
                        else if (h > 0) res = h;
                    }
                    double fps = parseFps(attr(repHeader, "frameRate"));
                    if (fps <= 0) fps = setFps;
                    int ownTransfer = SdrRenditions.transfer(rep);
                    int transfer = ownTransfer != 0 ? ownTransfer : setTransfer;
                    boolean hdr = SdrRenditions.hdrTransfer(transfer) || (ownTransfer == 0 && SdrRenditions.hdrCodecs(codecs));
                    VideoCodecChoice.Family family = VideoCodecChoice.detect(codecs, mime);
                    long firstSeg = parseFirstSegmentBytes(rep);
                    Rendition r = new Rendition(setIndex, start, end, true, res, w, h, bw, fps,
                            codecs, family, AudioCodecChoice.Family.OTHER, 0, 0, hdr, "", firstSeg);
                    videos.add(r);
                    setManaged.add(r);
                } else {
                    int sr = intAttr(repHeader, "audioSamplingRate");
                    if (sr <= 0) sr = setSampleRate;
                    int ch = intValue(firstAttr(AUDIO_CHANNELS, rep, "value"));
                    if (ch <= 0) ch = setChannels;
                    String lang = attr(repHeader, "lang");
                    if (lang == null) lang = setLang;
                    String trackId = attr(repHeader, "audioTrackId");
                    if (trackId == null) trackId = setTrackId;
                    String role = firstAttr(ROLE_TAG, rep, "value");
                    if (role == null) role = setRole;
                    String groupKey = (lang == null ? "" : lang) + "|" + (trackId == null ? "" : trackId)
                            + "|" + (role == null ? "" : role);
                    AudioCodecChoice.Family family = AudioCodecChoice.detect(codecs, mime);
                    long firstSeg = parseFirstSegmentBytes(rep);
                    Rendition r = new Rendition(setIndex, start, end, false, 0, 0, 0, bw, 0,
                            codecs, VideoCodecChoice.Family.OTHER, family, sr, ch, false, groupKey, firstSeg);
                    audios.add(r);
                    setManaged.add(r);
                }
            }
            if (!setManaged.isEmpty()) {
                ParsedSet done = new ParsedSet(parsedSet.start, parsedSet.end, totalReps);
                done.managedRenditions.addAll(setManaged);
                sets.add(done);
            }
            setIndex++;
        }
    }

    @Nullable
    private static ActiveCodecTracker.StreamRecord buildRecord(List<Rendition> allVideos,
                                                               List<Rendition> keptVideos,
                                                               List<Rendition> allAudios,
                                                               List<Rendition> keptAudios,
                                                               boolean burstThrottled) {
        if (allVideos.isEmpty() && allAudios.isEmpty()) return null;
        TreeSet<Integer> qualities = new TreeSet<>();
        int highestKbps = 0;
        for (Rendition v : allVideos) {
            if (v.resolution > 0) qualities.add(v.resolution);
            int kbps = v.bandwidth > 0 ? v.bandwidth / 1000 : 0;
            if (kbps > highestKbps) highestKbps = kbps;
        }
        StringBuilder qText = new StringBuilder();
        for (Integer q : qualities) {
            if (qText.length() > 0) qText.append(", ");
            qText.append(q).append('p');
        }

        Rendition vPick = !keptVideos.isEmpty() ? minBandwidth(keptVideos, VideoCodecChoice.AV1_FIRST) : null;
        Rendition aPick = !keptAudios.isEmpty() ? minAudioBandwidth(keptAudios) : null;
        int chosenKbps = vPick != null && vPick.bandwidth > 0 ? vPick.bandwidth / 1000 : 0;
        int savedPct = (highestKbps > 0 && chosenKbps > 0 && chosenKbps < highestKbps)
                ? (int) Math.round(100.0 * (highestKbps - chosenKbps) / highestKbps) : 0;

        return new ActiveCodecTracker.StreamRecord(
                System.currentTimeMillis(),
                vPick != null ? vPick.videoCodec.displayName : "",
                vPick != null ? vPick.codecsRaw : "",
                vPick != null ? vPick.resolution : 0,
                vPick != null ? vPick.width : 0,
                vPick != null ? vPick.height : 0,
                chosenKbps,
                vPick != null ? vPick.fps : 0,
                aPick != null ? aPick.audioCodec.displayName : "",
                aPick != null ? aPick.codecsRaw : "",
                aPick != null && aPick.bandwidth > 0 ? aPick.bandwidth / 1000 : 0,
                aPick != null ? aPick.sampleRate : 0,
                aPick != null ? aPick.channels : 0,
                vPick != null && vPick.hdr,
                burstThrottled,
                allVideos.size(),
                keptVideos.size(),
                highestKbps,
                savedPct,
                qText.toString(),
                ""
        );
    }

    /** Safe non-URL fingerprint for burst prefetch deduplication. */
    static String manifestFingerprint(String manifest) {
        String id = attr(manifest.substring(0, Math.min(manifest.length(), 1024)), "FBManifestIdentifier");
        if (id != null && !id.isEmpty()) return "id_" + id.hashCode();
        return "len_" + manifest.length() + "_" + manifest.hashCode();
    }

    static double parseFps(@Nullable String value) {
        if (value == null) return 0;
        String trimmed = value.trim();
        if (trimmed.isEmpty()) return 0;
        try {
            int slash = trimmed.indexOf('/');
            if (slash > 0 && slash < trimmed.length() - 1) {
                double num = Double.parseDouble(trimmed.substring(0, slash).trim());
                double den = Double.parseDouble(trimmed.substring(slash + 1).trim());
                return den > 0 ? num / den : 0;
            }
            return Double.parseDouble(trimmed);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static long parseFirstSegmentBytes(String xml) {
        Matcher matcher = FIRST_SEGMENT_RANGE.matcher(xml);
        if (!matcher.find()) return 0;
        try {
            long from = Long.parseLong(matcher.group(1));
            long to = Long.parseLong(matcher.group(2));
            return to >= from ? (to - from + 1) : 0;
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    @Nullable
    private static String firstAttr(Pattern tagPattern, String xml, String attrName) {
        Matcher matcher = tagPattern.matcher(xml);
        if (!matcher.find()) return null;
        return attr(matcher.group(), attrName);
    }

    @Nullable
    private static String attr(String tag, String name) {
        return SdrRenditions.attribute(tag, name);
    }

    private static int intAttr(String tag, String name) {
        return intValue(attr(tag, name));
    }

    private static int intValue(@Nullable String value) {
        if (value == null) return 0;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
