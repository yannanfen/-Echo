package com.echo.app.note;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import com.echo.port.model.Evidence;
import com.echo.port.model.NoteItem;
import com.echo.port.model.Segment;

import static org.assertj.core.api.Assertions.assertThat;

class CitationValidatorTest {

    private final Segment seg = new Segment("s-1", "m1", 0, 0, 5000,
            "第二，转写模块本周上线，负责人张三，下周一发布。", "S1", 0.9);
    private final Map<String, Segment> index = Map.of("s-1", seg);

    @Test
    void keepsClaimThatAppearsVerbatim() {
        List<NoteItem> kept = CitationValidator.filter(
                List.of(new NoteItem("转写模块本周上线", new Evidence("s-1", 0, ""))), index);

        assertThat(kept).hasSize(1);
        assertThat(kept.get(0).evidence().segmentId()).isEqualTo("s-1");
        assertThat(kept.get(0).evidence().startMs()).isZero();
    }

    @Test
    void keepsClaimThatDiffersOnlyInPunctuationAndSpacing() {
        List<NoteItem> kept = CitationValidator.filter(
                List.of(new NoteItem("第二 转写模块本周上线，负责人：张三", new Evidence("s-1", 0, ""))), index);

        assertThat(kept).hasSize(1);
    }

    @Test
    void tolleratesSmallParaphraseAboveThreshold() {
        // 改了三个字（约 15% 差异），仍在 0.82 以上
        List<NoteItem> kept = CitationValidator.filter(
                List.of(new NoteItem("转写模块本周就要上线", new Evidence("s-1", 0, ""))), index);

        assertThat(kept).hasSize(1);
    }

    @Test
    void keepsPolishedClaimFromGarbledAsrTranscript() {
        // 真实录音的 ASR 转写（同音错字、口头禅一堆）；要点是模型改成通顺中文后的版本。
        // 字面覆盖率约 0.54：旧的 0.75 会误杀，导致整篇笔记降级。
        Segment garbled = new Segment("s-9", "m1", 0, 12000, 26000,
                "我想我们软件工程专业的系统办的同学应该都有收到了。那么我们从下个礼拜开始,要为期两周的到企业的时序,"
                        + "是按照这个表格的这样一个时间表来安排的。", "S1", 0.9);
        String claim = "实训从下周开始，为期两周，软件工程专业系统办同学应已收到时间表，按表格安排到企业。";

        List<NoteItem> kept = CitationValidator.filter(
                List.of(new NoteItem(claim, new Evidence("s-9", 0, ""))), Map.of("s-9", garbled));

        assertThat(kept).hasSize(1);
    }

    @Test
    void dropsClaimThatIsNotInSource() {
        List<NoteItem> kept = CitationValidator.filter(
                List.of(new NoteItem("老板决定下季度裁员三十人", new Evidence("s-1", 0, ""))), index);

        assertThat(kept).isEmpty();
    }

    @Test
    void dropsClaimWithUnknownSegmentId() {
        List<NoteItem> kept = CitationValidator.filter(
                List.of(new NoteItem("转写模块本周上线", new Evidence("s-999", 0, ""))), index);

        assertThat(kept).isEmpty();
    }

    @Test
    void dropsTooShortClaim() {
        List<NoteItem> kept = CitationValidator.filter(
                List.of(new NoteItem("好", new Evidence("s-1", 0, ""))), index);

        assertThat(kept).isEmpty();
    }

    @Test
    void coverageCountsHowMuchOfClaimIsInSource() {
        assertThat(CitationValidator.similarity("abcd", "abcd")).isEqualTo(1.0);
        assertThat(CitationValidator.similarity("abcd", "abce")).isEqualTo(0.75);
        assertThat(CitationValidator.similarity("abcd", "")).isZero();
        // 要点是原文的一句、原文是一整段：覆盖率按要点长度归一，不会被长原文稀释
        assertThat(CitationValidator.similarity("转写模块本周就要上线",
                "第二转写模块本周上线负责人张三下周一发布")).isGreaterThanOrEqualTo(0.75);
    }
}
