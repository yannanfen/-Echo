package com.echo.app.transcribe;

import com.echo.port.model.AsrText;

import java.util.ArrayList;
import java.util.List;

/** 把"相对段起点"的时间戳换算成"相对整场录音"，并保证严格单调递增。 */
public final class TimestampCalibrator {

    private TimestampCalibrator() {
    }

    public static List<AsrText> shift(List<AsrText> local, long offsetMs) {
        List<AsrText> out = new ArrayList<>(local.size());
        long prevEnd = offsetMs;
        for (AsrText t : local) {
            long start = Math.max(offsetMs + t.startMs(), prevEnd);
            long end = Math.max(offsetMs + t.endMs(), start + 1);
            out.add(new AsrText(start, end, t.text()));
            prevEnd = end;
        }
        return out;
    }
}