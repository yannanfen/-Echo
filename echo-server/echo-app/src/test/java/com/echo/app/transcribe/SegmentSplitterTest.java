package com.echo.app.transcribe;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SegmentSplitterTest {

    private static final int RATE = 16000;
    private final SegmentSplitter splitter = new SegmentSplitter(45_000, 30_000, 120_000, 400);

    /** 造一段"说话 6s / 静音 1s"交替的 13 分钟音频。 */
    private static WavPcm longMeeting(int minutes) {
        int totalSamples = RATE * 60 * minutes;
        short[] samples = new short[totalSamples];
        int period = RATE * 7;
        for (int i = 0; i < totalSamples; i++) {
            boolean speaking = (i % period) < RATE * 6;
            samples[i] = speaking
                    ? (short) (6000 * Math.sin(2 * Math.PI * 220 * i / RATE))
                    : 0;
        }
        return WavPcm.of(RATE, samples);
    }

    @Test
    void thirteenMinuteAudioGetsBoundedOverlappingSegments() {
        List<SegmentSplitter.Span> spans = splitter.split(longMeeting(13));

        assertThat(spans).hasSizeGreaterThan(5);
        for (SegmentSplitter.Span s : spans) {
            assertThat(s.durationMs()).isLessThanOrEqualTo(120_000);
        }
        for (int i = 1; i < spans.size(); i++) {
            assertThat(spans.get(i).startMs())
                    .as("相邻段必须重叠 %d ms", 400)
                    .isEqualTo(spans.get(i - 1).endMs() - 400);
        }
        assertThat(spans.get(spans.size() - 1).endMs()).isEqualTo(13L * 60_000);
    }

    /** 100 秒左右（比 max 短、比 target 长）的会也要切成多段——曾经这里只出一段。 */
    @Test
    void hundredSecondAudioIsSplitEvenBelowMaxSize() {
        short[] samples = new short[RATE * 104];
        int period = RATE * 7;
        for (int i = 0; i < samples.length; i++) {
            boolean speaking = (i % period) < RATE * 6;
            samples[i] = speaking ? (short) (6000 * Math.sin(2 * Math.PI * 220 * i / RATE)) : (short) 0;
        }
        List<SegmentSplitter.Span> spans = splitter.split(WavPcm.of(RATE, samples));

        assertThat(spans).hasSizeGreaterThanOrEqualTo(2);
        assertThat(spans.get(0).durationMs()).isBetween(30_000L, 120_000L);
        assertThat(spans.get(spans.size() - 1).endMs()).isEqualTo(104_000);
    }

    @Test
    void allSilenceReturnsSinglePlaceholderSpan() {
        WavPcm silence = WavPcm.of(RATE, new short[RATE * 120]);

        List<SegmentSplitter.Span> spans = splitter.split(silence);

        assertThat(spans).hasSize(1);
        assertThat(spans.get(0).endMs()).isEqualTo(120_000);
    }

    @Test
    void threeSecondAudioIsNotSplit() {
        WavPcm shortAudio = WavPcm.of(RATE, new short[RATE * 3]);

        List<SegmentSplitter.Span> spans = splitter.split(shortAudio);

        assertThat(spans).hasSize(1);
        assertThat(spans.get(0).durationMs()).isEqualTo(3000);
    }

    @Test
    void continuousSpeechWithoutSilenceIsChoppedAtTargetSize() {
        short[] samples = new short[RATE * 60];
        for (int i = 0; i < samples.length; i++) {
            samples[i] = (short) (8000 * Math.sin(2 * Math.PI * 200 * i / RATE));
        }
        WavPcm continuous = WavPcm.of(RATE, samples);

        List<SegmentSplitter.Span> spans = splitter.split(continuous);
        List<Long> starts = new ArrayList<>();
        for (SegmentSplitter.Span s : spans) {
            starts.add(s.startMs());
        }

        assertThat(starts).isSorted();
        assertThat(spans.get(spans.size() - 1).endMs()).isEqualTo(60_000);
        assertThat(spans.size()).isBetween(1, 3);
    }
}