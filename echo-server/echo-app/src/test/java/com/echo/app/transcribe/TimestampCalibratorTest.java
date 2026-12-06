package com.echo.app.transcribe;

import com.echo.port.model.AsrText;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TimestampCalibratorTest {

    @Test
    void offsetsAreAdded() {
        List<AsrText> shifted = TimestampCalibrator.shift(
                List.of(new AsrText(0, 1200, "第一句"), new AsrText(1200, 3000, "第二句")), 45_000);

        assertThat(shifted.get(0).startMs()).isEqualTo(45_000);
        assertThat(shifted.get(1).endMs()).isEqualTo(48_000);
    }

    @Test
    void timestampsStayStrictlyIncreasing() {
        List<AsrText> shifted = TimestampCalibrator.shift(
                List.of(new AsrText(5000, 4000, "乱序"), new AsrText(3000, 3900, "更乱")), 10_000);

        long prev = Long.MIN_VALUE;
        for (AsrText t : shifted) {
            assertThat(t.startMs()).isGreaterThanOrEqualTo(prev);
            assertThat(t.endMs()).isGreaterThan(t.startMs());
            prev = t.endMs();
        }
    }
}