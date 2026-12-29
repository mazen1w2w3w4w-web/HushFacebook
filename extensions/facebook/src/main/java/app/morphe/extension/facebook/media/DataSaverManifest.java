/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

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
 * Simple, deterministic DASH manifest filter for:
 * <ol>
 *   <li>Real resolution enforcement ({@link Settings#LIMIT_MANIFEST_RESOLUTION} +
 *       {@link Settings#PLAYBACK_QUALITY} + {@link Settings#QUALITY_FALLBACK}) — strips higher/other
 *       video renditions so Facebook's player and prefetcher physically cannot burn data on HD.</li>
 *   <li>Independent video codec selection ({@link Settings#DATA_SAVER_MANIFEST} +
 *       {@link Settings#PREFERRED_VIDEO_CODEC}).</li>
 *   <li>Independent audio codec &amp; bitrate selection ({@link Settings#AUDIO_CODEC_FILTER} +
 *       {@link Settings#PREFERRED_AUDIO_CODEC} + {@link Settings#AUDIO_BITRATE_CAP}), grouped safely
 *       by language/role so Original Audio is never lost.</li>
 * </ol>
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

    /** Pure configuration snapshot for deterministic filtering and unit testing. */
    public static final class Config {
        public final boolean limitResolution;
        public final PlaybackQuality targetQuality;
        public final QualityFallback fallback;
        public final VideoCodecChoice videoCodec;
        public final AudioCodecChoice audioCodec;
        public final AudioBitrateCap audioBitrateCap;

        public Config(boolean limitResolution,
                      PlaybackQuality targetQuality,
                      QualityFallback fallback,
                      VideoCodecChoice videoCodec,
                      AudioCodecChoice audioCodec,
                      AudioBitrateCap audioBitrateCap) {
            this.limitResolution = limitResolution;
            this.targetQuality = targetQuality == null ? PlaybackQuality.AUTO : targetQuality;
            this.fallback = fallback == null ? QualityFallback.PREFER_LOWER : fallback;
            this.videoCodec = videoCodec == null ? VideoCodecChoice.AUTO : videoCodec;
            this.audioCodec = audioCodec == null ? AudioCodecChoice.AUTO : audioCodec;
            this.audioBitrateCap = audioBitrateCap == null ? AudioBitrateCap.AUTO : audioBitrateCap;
        }

        public boolean videoFilterActive() {
            return (limitResolution && targetQuality != PlaybackQuality.AUTO)
                    || videoCodec != VideoCodecChoice.AUTO;
        }

        public boolean audioFilterActive() {
            return audioCodec != AudioCodecChoice.AUTO || audioBitrateCap != AudioBitrateCap.AUTO;
        }

        public boolean anyFilterActive() {
            return videoFilterActive() || audioFilterActive();
        }
    }

    /** Result of filtering one manifest string. */
    public static final class Result {
        public final String manifest;
        public final int originalVideoCount;
        public final int keptVideoCount;
        public final int originalAudioCount;
        public final int keptAudioCount;
        @Nullable public final ActiveCodecTracker.StreamRecord record;

        Result(String manifest, int originalVideoCount, int keptVideoCount,
               int originalAudioCount, int keptAudioCount,
               @Nullable ActiveCodecTracker.StreamRecord record) {
            this.manifest = manifest;
            this.originalVideoCount = originalVideoCount;
            this.keptVideoCount = keptVideoCount;
            this.originalAudioCount = originalAudioCount;
            this.keptAudioCount = keptAudioCount;
            this.record = record;
        }
    }

    private static final class Rendition {
        final int start;
        final int end;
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

        Rendition(int start, int end, int resolution, int width, int height,
                  int bandwidth, double fps, String codecsRaw, VideoCodecChoice.Family videoCodec,
                  AudioCodecChoice.Family audioCodec, int sampleRate, int channels, boolean hdr,
                  String audioGroupKey) {
            this.start = start;
            this.end = end;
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
            ActiveCodecTracker.recordManifestCall();

            Config config = currentConfig();
            boolean track = Settings.TRACK_CODEC_HISTORY.get()
                    || Settings.SHOW_CODEC_OVERLAY.get()
                    || Settings.SHOW_CODEC_IN_VIDEO_MENU.get();
            if (!config.anyFilterActive() && !track) return manifest;

            if (!config.anyFilterActive()) {
                Result observed = inspectOnly(manifest);
                if (observed.record != null) ActiveCodecTracker.recordManifest(observed.record);
                return manifest;
            }

            Result result = filter(manifest, config);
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
            ActiveCodecTracker.recordManifestError(failure.getClass().getSimpleName());
            Logger.printDebug(() -> "DataSaverManifest: fell back to original manifest (" + failure.getClass().getSimpleName() + ")");
            return manifest;
        }
    }

    private static Config currentConfig() {
        boolean limitRes = Settings.LIMIT_MANIFEST_RESOLUTION.get();
        PlaybackQuality target = Settings.PLAYBACK_QUALITY.get();
        QualityFallback fallback = Settings.QUALITY_FALLBACK.get();
        VideoCodecChoice videoCodec = Settings.DATA_SAVER_MANIFEST.get()
                ? Settings.PREFERRED_VIDEO_CODEC.get() : VideoCodecChoice.AUTO;
        boolean audioEnabled = Settings.AUDIO_CODEC_FILTER.get();
        AudioCodecChoice audioCodec = audioEnabled ? Settings.PREFERRED_AUDIO_CODEC.get() : AudioCodecChoice.AUTO;
        AudioBitrateCap audioCap = audioEnabled ? Settings.AUDIO_BITRATE_CAP.get() : AudioBitrateCap.AUTO;
        return new Config(limitRes, target, fallback, videoCodec, audioCodec, audioCap);
    }

    /** Passive parse for Codec Inspector when no filter is active. */
    static Result inspectOnly(String manifest) {
        List<ParsedSet> sets = new ArrayList<>();
        List<Rendition> videos = new ArrayList<>();
        List<Rendition> audios = new ArrayList<>();
        parse(manifest, sets, videos, audios);
        ActiveCodecTracker.StreamRecord record = buildRecord(videos, videos, audios, audios);
        return new Result(manifest, videos.size(), videos.size(), audios.size(), audios.size(), record);
    }

    /** Pure filter entry point for unit testing and runtime execution. */
    public static Result filter(String manifest, Config config) {
        if (manifest == null || manifest.indexOf("<Representation") < 0) {
            return new Result(manifest, 0, 0, 0, 0, null);
        }
        List<ParsedSet> sets = new ArrayList<>();
        List<Rendition> videos = new ArrayList<>();
        List<Rendition> audios = new ArrayList<>();
        parse(manifest, sets, videos, audios);

        if (videos.isEmpty() && audios.isEmpty()) {
            return new Result(manifest, 0, 0, 0, 0, null);
        }

        List<Rendition> keptVideos = videos.isEmpty() ? videos : selectVideos(videos, config);
        if (keptVideos.isEmpty() && !videos.isEmpty()) keptVideos = videos;

        List<Rendition> keptAudios = audios.isEmpty() ? audios : selectAudios(audios, config);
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

        ActiveCodecTracker.StreamRecord record = buildRecord(videos, keptVideos, audios, keptAudios);
        return new Result(out, videos.size(), keptVideos.size(), audios.size(), keptAudios.size(), record);
    }

    private static List<Rendition> selectVideos(List<Rendition> all, Config config) {
        if (!config.videoFilterActive()) return all;

        // Mode 1: Real resolution cap OFF, only video codec filtering ON -> keep every resolution visible.
        if (!config.limitResolution || config.targetQuality == PlaybackQuality.AUTO) {
            if (config.videoCodec == VideoCodecChoice.LOWEST_BANDWIDTH && config.limitResolution) {
                // Limit ON + target AUTO + lowest bandwidth = single smallest stream across whole manifest.
                Rendition smallest = minBandwidth(all, VideoCodecChoice.AUTO);
                return smallest != null ? Collections.singletonList(smallest) : all;
            }
            if (config.videoCodec == VideoCodecChoice.AUTO) return all;
            return filterPerResolution(all, config.videoCodec);
        }

        // Mode 2: Real resolution cap ON -> strip all resolutions other than target + fallback.
        List<Rendition> pool = narrowByQuality(all, config.targetQuality, config.fallback);
        if (config.videoCodec == VideoCodecChoice.LOWEST_BANDWIDTH) {
            Rendition smallest = minBandwidth(pool, VideoCodecChoice.AUTO);
            return smallest != null ? Collections.singletonList(smallest) : pool;
        }
        if (config.videoCodec != VideoCodecChoice.AUTO) {
            pool = narrowByCodec(pool, config.videoCodec);
            if (pool.size() > 1) {
                Rendition best = minBandwidth(pool, config.videoCodec);
                if (best != null) return Collections.singletonList(best);
            }
        }
        return pool;
    }

    /**
     * Groups renditions by resolution so every resolution remains available in Facebook's Quality
     * menu, narrowing each resolution bucket by preferred codec (or lowest bandwidth).
     */
    private static List<Rendition> filterPerResolution(List<Rendition> pool, VideoCodecChoice codecChoice) {
        if (pool.size() <= 1) return pool;
        Map<Integer, List<Rendition>> byRes = new LinkedHashMap<>();
        for (Rendition r : pool) {
            byRes.computeIfAbsent(r.resolution, k -> new ArrayList<>()).add(r);
        }
        List<Rendition> out = new ArrayList<>(byRes.size());
        for (List<Rendition> bucket : byRes.values()) {
            if (codecChoice == VideoCodecChoice.LOWEST_BANDWIDTH) {
                Rendition min = minBandwidth(bucket, VideoCodecChoice.AUTO);
                if (min != null) out.add(min);
                else out.addAll(bucket);
            } else {
                out.addAll(narrowByCodec(bucket, codecChoice));
            }
        }
        return out.isEmpty() ? pool : out;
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
                                                   QualityFallback fallback) {
        if (pool.size() <= 1 || target == PlaybackQuality.AUTO) return pool;
        List<Rendition> known = new ArrayList<>();
        for (Rendition r : pool) {
            if (r.resolution > 0) known.add(r);
        }
        if (known.isEmpty()) return pool;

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

    private static List<Rendition> selectAudios(List<Rendition> all, Config config) {
        if (!config.audioFilterActive()) return all;

        // Preserve each language / role / track group separately so Original Audio is never lost.
        Map<String, List<Rendition>> groups = new LinkedHashMap<>();
        for (Rendition r : all) {
            groups.computeIfAbsent(r.audioGroupKey, k -> new ArrayList<>()).add(r);
        }

        List<Rendition> kept = new ArrayList<>();
        for (List<Rendition> group : groups.values()) {
            List<Rendition> pool = new ArrayList<>(group);

            if (config.audioBitrateCap == AudioBitrateCap.LOWEST
                    || config.audioCodec == AudioCodecChoice.LOWEST_BITRATE) {
                Rendition min = minAudioBandwidth(pool);
                if (min != null) {
                    kept.add(min);
                    continue;
                }
            } else if (config.audioBitrateCap != AudioBitrateCap.AUTO && pool.size() > 1) {
                List<Rendition> fits = new ArrayList<>();
                for (Rendition r : pool) {
                    if (r.bandwidth > 0 && r.bandwidth <= config.audioBitrateCap.maxBps) fits.add(r);
                }
                if (!fits.isEmpty()) {
                    pool = fits;
                } else {
                    Rendition min = minAudioBandwidth(pool);
                    if (min != null) {
                        kept.add(min);
                        continue;
                    }
                }
            }

            if (config.audioCodec != AudioCodecChoice.AUTO && pool.size() > 1) {
                int bestRank = Integer.MAX_VALUE;
                for (Rendition r : pool) {
                    int rank = config.audioCodec.rank(r.audioCodec);
                    if (rank < bestRank) bestRank = rank;
                }
                List<Rendition> byCodec = new ArrayList<>();
                for (Rendition r : pool) {
                    if (config.audioCodec.rank(r.audioCodec) == bestRank) byCodec.add(r);
                }
                if (!byCodec.isEmpty()) pool = byCodec;
                if (pool.size() > 1) {
                    Rendition min = minAudioBandwidth(pool);
                    if (min != null) {
                        kept.add(min);
                        continue;
                    }
                }
            }

            kept.addAll(pool);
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

    private static void parse(String manifest, List<ParsedSet> sets,
                              List<Rendition> videos, List<Rendition> audios) {
        Matcher setMatcher = ADAPTATION_SET.matcher(manifest);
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
                    Rendition r = new Rendition(start, end, res, w, h, bw, fps,
                            codecs, family, AudioCodecChoice.Family.OTHER, 0, 0, hdr, "");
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
                    Rendition r = new Rendition(start, end, 0, 0, 0, bw, 0,
                            codecs, VideoCodecChoice.Family.OTHER, family, sr, ch, false, groupKey);
                    audios.add(r);
                    setManaged.add(r);
                }
            }
            if (!setManaged.isEmpty()) {
                ParsedSet done = new ParsedSet(parsedSet.start, parsedSet.end, totalReps);
                done.managedRenditions.addAll(setManaged);
                sets.add(done);
            }
        }
    }

    @Nullable
    private static ActiveCodecTracker.StreamRecord buildRecord(List<Rendition> allVideos,
                                                               List<Rendition> keptVideos,
                                                               List<Rendition> allAudios,
                                                               List<Rendition> keptAudios) {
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

        TreeSet<Integer> afterSet = new TreeSet<>();
        List<ActiveCodecTracker.ManifestRung> keptRungs = new ArrayList<>(keptVideos.size());
        for (Rendition v : keptVideos) {
            if (v.resolution > 0) afterSet.add(v.resolution);
            keptRungs.add(new ActiveCodecTracker.ManifestRung(
                    v.resolution, v.width, v.height, v.bandwidth, v.videoCodec, v.codecsRaw));
        }
        StringBuilder afterText = new StringBuilder();
        for (Integer q : afterSet) {
            if (afterText.length() > 0) afterText.append(", ");
            afterText.append(q).append('p');
        }

        // Video resolution is exact whenever all kept renditions share a single non-zero label
        // (e.g. cap enforced at 360p — even when multiple codecs/bitrates exist inside 360p).
        boolean exactVideo = keptVideos.size() == 1 || afterSet.size() == 1;
        Rendition vPick = keptVideos.size() == 1 ? keptVideos.get(0) : null;
        int exactRes = vPick != null ? vPick.resolution : (afterSet.size() == 1 ? afterSet.first() : 0);
        int chosenKbps = vPick != null && vPick.bandwidth > 0 ? vPick.bandwidth / 1000 : 0;
        int savedPct = (vPick != null && highestKbps > 0 && chosenKbps > 0 && chosenKbps < highestKbps)
                ? (int) Math.round(100.0 * (highestKbps - chosenKbps) / highestKbps) : 0;

        // Only claim an audio stream when every kept track shares the same single codec/bitrate
        // (or only one audio track exists in the manifest).
        boolean exactAudio = false;
        Rendition aPick = null;
        if (keptAudios.size() == 1) {
            exactAudio = true;
            aPick = keptAudios.get(0);
        } else if (!keptAudios.isEmpty()) {
            AudioCodecChoice.Family firstFam = keptAudios.get(0).audioCodec;
            boolean sameCodec = true;
            for (Rendition a : keptAudios) {
                if (a.audioCodec != firstFam) {
                    sameCodec = false;
                    break;
                }
            }
            if (sameCodec && firstFam != AudioCodecChoice.Family.OTHER) {
                exactAudio = true;
                aPick = keptAudios.get(0);
            }
        }

        return new ActiveCodecTracker.StreamRecord(
                System.currentTimeMillis(),
                vPick != null ? vPick.videoCodec.displayName : "",
                vPick != null ? vPick.codecsRaw : "",
                exactRes,
                vPick != null ? vPick.width : 0,
                vPick != null ? vPick.height : 0,
                chosenKbps,
                vPick != null ? vPick.fps : 0,
                exactVideo,
                aPick != null ? aPick.audioCodec.displayName : "",
                aPick != null ? aPick.codecsRaw : "",
                exactAudio && keptAudios.size() == 1 && aPick.bandwidth > 0 ? aPick.bandwidth / 1000 : 0,
                aPick != null ? aPick.sampleRate : 0,
                aPick != null ? aPick.channels : 0,
                exactAudio,
                vPick != null && vPick.hdr,
                allVideos.size(),
                keptVideos.size(),
                highestKbps,
                savedPct,
                qText.toString(),
                afterText.toString(),
                keptRungs
        );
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
