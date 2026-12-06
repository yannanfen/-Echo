package com.echo.app.transcribe;

import com.echo.port.model.AsrText;
import com.echo.port.model.AsrWord;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 接缝去重：相邻切片重叠 400ms，词级时间戳能定位"本段第一个新词"，把它之前重复的内容砍掉。
 */
class SeamDedupTest {

    /** 本段从 45_000ms 开始，上一段到 45_400ms 结束；前两个词落在重叠区里，应该被砍掉。 */
    @Test
    void dropsWordsInsideOverlap() {
        List<AsrText> texts = List.of(new AsrText(0, 3000, "上传模块已经完成 第二 转写模块上线",
                List.of(
                        new AsrWord(0, 200, "上传模块已经完成"),
                        new AsrWord(200, 380, "第二"),
                        new AsrWord(600, 1200, "转写模块上线"))));

        String kept = TranscribeJobHandler.dropRepeatedHead(
                "第一 上传模块已经完成", 45_400, 45_000, texts, "上传模块已经完成 第二 转写模块上线");

        assertThat(kept).isEqualTo("转写模块上线");
    }

    /** 没有词级时间戳（老 worker）时原样返回，交给 trimSeamOverlap 的文本比对兜底。 */
    @Test
    void keepsTextWhenNoWordTimestamps() {
        List<AsrText> texts = List.of(new AsrText(0, 2000, "第二 转写模块上线"));
        String kept = TranscribeJobHandler.dropRepeatedHead("第一 上传模块已经完成", 45_400, 45_000, texts,
                "第二 转写模块上线");
        assertThat(kept).isEqualTo("第二 转写模块上线");
    }

    /** 第一段没有上一段，不应裁任何东西。 */
    @Test
    void firstSegmentIsUntouched() {
        List<AsrText> texts = List.of(new AsrText(0, 2000, "大家好 今天我们讨论进度",
                List.of(new AsrWord(0, 400, "大家好"))));
        String kept = TranscribeJobHandler.dropRepeatedHead(null, 0, 0, texts, "大家好 今天我们讨论进度");
        assertThat(kept).isEqualTo("大家好 今天我们讨论进度");
    }
}
