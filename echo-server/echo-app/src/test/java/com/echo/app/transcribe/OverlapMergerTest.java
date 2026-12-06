package com.echo.app.transcribe;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OverlapMergerTest {

    @Test
    void fullyDuplicatedTailIsDropped() {
        String merged = OverlapMerger.merge("今天讨论三个事情：预算、排期、人力", "预算、排期、人力还有风险");

        assertThat(merged).isEqualTo("今天讨论三个事情：预算、排期、人力还有风险");
    }

    @Test
    void partialOverlapKeepsTheRemainder() {
        String merged = OverlapMerger.merge("第二季度预算要压缩", "预算要压缩百分之十");

        assertThat(merged).isEqualTo("第二季度预算要压缩百分之十");
    }

    @Test
    void noOverlapJoinsWithSpace() {
        String merged = OverlapMerger.merge("先说结论", "再说原因");

        assertThat(merged).isEqualTo("先说结论 再说原因");
    }

    @Test
    void blankSideIsHandled() {
        assertThat(OverlapMerger.merge("", "只有右边")).isEqualTo("只有右边");
        assertThat(OverlapMerger.merge("只有左边", "  ")).isEqualTo("只有左边");
    }
}