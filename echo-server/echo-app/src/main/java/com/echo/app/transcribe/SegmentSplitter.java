package com.echo.app.transcribe;

import java.util.ArrayList;
import java.util.List;

/**
 * 按能量找静音点切段：目标 45s，最短 30s，最长 120s，相邻段重叠 400ms。
 * 切点落在能量低谷（静音中点），避免把一句话切成两半。
 */
public class SegmentSplitter {

    public record Span(long startMs, long endMs) {
        public long durationMs() {
            return endMs - startMs;
        }
    }

    private static final int FRAME_MS = 20;
    private static final long MIN_SILENCE_MS = 200;

    private final long targetMs;
    private final long minMs;
    private final long maxMs;
    private final long overlapMs;

    public SegmentSplitter(long targetMs, long minMs, long maxMs, long overlapMs) {
        this.targetMs = targetMs;
        this.minMs = minMs;
        this.maxMs = maxMs;
        this.overlapMs = overlapMs;
    }

    public List<Span> split(WavPcm pcm) {
        long total = pcm.durationMs();
        if (total <= 0) {
            return List.of(new Span(0, 0));
        }
        if (total <= minMs) {
            return List.of(new Span(0, total));
        }
        double[] rms = pcm.frameRms(FRAME_MS);
        double[] sorted = rms.clone();
        java.util.Arrays.sort(sorted);
        double noise = sorted[(int) (sorted.length * 0.10)];
        double threshold = Math.max(noise * 2.5, 0.006);
        boolean anySpeech = false;
        for (double v : rms) {
            if (v >= threshold) {
                anySpeech = true;
                break;
            }
        }
        if (!anySpeech) {
            // 整段静音：返回一段占位，由上层写 [静音或无法识别]，而不是 0 段。
            return List.of(new Span(0, total));
        }
        List<Long> cuts = silenceCutPoints(rms);
        if (cuts.isEmpty()) {
            return chopEvenly(total);
        }
        List<Span> spans = new ArrayList<>();
        long cursor = 0;
        while (cursor < total) {
            // 剩下的不够最短段，就并进最后一段，别切出 3 秒的碎片。
            if (total - cursor <= minMs) {
                spans.add(new Span(cursor, total));
                break;
            }
            long latest = Math.min(cursor + maxMs, total);
            long ideal = cursor + targetMs;
            long cut = nearestCut(cuts, ideal, cursor + minMs, latest);
            if (cut <= cursor) {
                // 找不到静音点（连续说话）：按目标长度硬切，而不是一路拖到 120 秒。
                cut = Math.min(ideal, total);
            }
            if (cut >= total) {
                spans.add(new Span(cursor, total));
                break;
            }
            spans.add(new Span(cursor, cut));
            long next = cut - overlapMs;
            cursor = Math.max(next, cursor + 1);
        }
        return spans;
    }

    private List<Long> silenceCutPoints(double[] rms) {
        double[] sorted = rms.clone();
        java.util.Arrays.sort(sorted);
        double noise = sorted[(int) (sorted.length * 0.10)];
        double threshold = Math.max(noise * 2.5, 0.006);
        List<Long> cuts = new ArrayList<>();
        long runStart = -1;
        for (int i = 0; i < rms.length; i++) {
            boolean silent = rms[i] < threshold;
            if (silent && runStart < 0) {
                runStart = i;
            } else if (!silent && runStart >= 0) {
                long runMs = (i - runStart) * FRAME_MS;
                if (runMs >= MIN_SILENCE_MS) {
                    cuts.add(((runStart + i) / 2) * FRAME_MS);
                }
                runStart = -1;
            }
        }
        return cuts;
    }

    private static long nearestCut(List<Long> cuts, long ideal, long min, long max) {
        long best = -1;
        long bestDist = Long.MAX_VALUE;
        for (long c : cuts) {
            if (c < min || c > max) {
                continue;
            }
            long d = Math.abs(c - ideal);
            if (d < bestDist) {
                bestDist = d;
                best = c;
            }
        }
        return best;
    }

    private List<Span> chopEvenly(long total) {
        List<Span> spans = new ArrayList<>();
        long cursor = 0;
        while (cursor < total) {
            long end = Math.min(cursor + targetMs, total);
            spans.add(new Span(cursor, end));
            if (end >= total) {
                break;
            }
            cursor = Math.max(end - overlapMs, cursor + 1);
        }
        return spans;
    }
}