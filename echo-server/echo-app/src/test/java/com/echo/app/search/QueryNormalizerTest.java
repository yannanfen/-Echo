package com.echo.app.search;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.time.DayOfWeek;

import static org.assertj.core.api.Assertions.assertThat;

class QueryNormalizerTest {

    /** 2026-12-06 是周日；用固定时刻避免测试随运行日期漂移。 */
    private static final long NOW = Instant.parse("2026-12-06T10:00:00Z").toEpochMilli();

    private static final ZoneId ZONE = ZoneId.systemDefault();

    private static long startOf(LocalDate date) {
        return date.atStartOfDay(ZONE).toInstant().toEpochMilli();
    }

    private static LocalDate today() {
        return Instant.ofEpochMilli(NOW).atZone(ZONE).toLocalDate();
    }

    @Test
    void todayWrapsCurrentDay() {
        QueryNormalizer.Query q = QueryNormalizer.normalize("报销流程 今天", NOW);

        assertThat(q.text()).isEqualTo("报销流程");
        assertThat(q.fromMs()).isEqualTo(startOf(today()));
        assertThat(q.toMs()).isGreaterThan(q.fromMs());
        assertThat(NOW).isBetween(q.fromMs(), q.toMs() - 1);
    }

    @Test
    void yesterdayIsPreviousDay() {
        QueryNormalizer.Query q = QueryNormalizer.normalize("昨天 站会结论", NOW);

        assertThat(q.text()).isEqualTo("站会结论");
        assertThat(q.toMs()).isEqualTo(startOf(today()));
        assertThat(q.fromMs()).isEqualTo(startOf(today().minusDays(1)));
    }

    @Test
    void dayBeforeYesterdayAndLastOne() {
        QueryNormalizer.Query q = QueryNormalizer.normalize("前天", NOW);

        assertThat(q.text()).isEqualTo("前天");
        assertThat(q.fromMs()).isEqualTo(startOf(today().minusDays(2)));
        assertThat(q.toMs()).isEqualTo(startOf(today().minusDays(1)));
    }

    @Test
    void lastWeekIsFullMondayToMonday() {
        QueryNormalizer.Query q = QueryNormalizer.normalize("上周 上线计划", NOW);

        LocalDate monday = today().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        assertThat(q.text()).isEqualTo("上线计划");
        assertThat(q.fromMs()).isEqualTo(startOf(monday.minusWeeks(1)));
        assertThat(q.toMs()).isEqualTo(startOf(monday));
    }

    @Test
    void twoWeeksAgoKeepsHeadTextIntact() {
        // 回归：之前"上周"会抢在"上上周"前面匹配，把 head 削成"上"
        QueryNormalizer.Query q = QueryNormalizer.normalize("上上周 报销", NOW);

        assertThat(q.text()).isEqualTo("报销");
        LocalDate monday = today().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        assertThat(q.fromMs()).isEqualTo(startOf(monday.minusWeeks(2)));
    }

    @Test
    void lastMonthIsCalendarMonth() {
        QueryNormalizer.Query q = QueryNormalizer.normalize("上个月 预算", NOW);

        LocalDate firstOfThisMonth = today().withDayOfMonth(1);
        assertThat(q.text()).isEqualTo("预算");
        assertThat(q.fromMs()).isEqualTo(startOf(firstOfThisMonth.minusMonths(1)));
        assertThat(q.toMs()).isEqualTo(startOf(firstOfThisMonth));
    }

    @Test
    void weekdaySuffixResolvesToSingleDay() {
        QueryNormalizer.Query q = QueryNormalizer.normalize("上周三 复盘", NOW);

        LocalDate monday = today().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate wednesday = monday.minusWeeks(1).plusDays(2);
        assertThat(q.text()).isEqualTo("复盘");
        assertThat(q.fromMs()).isEqualTo(startOf(wednesday));
        assertThat(q.toMs()).isEqualTo(startOf(wednesday.plusDays(1)));
    }

    @Test
    void noTimeWordLeavesRangeEmpty() {
        QueryNormalizer.Query q = QueryNormalizer.normalize("灰度发布节奏", NOW);

        assertThat(q.text()).isEqualTo("灰度发布节奏");
        assertThat(q.fromMs()).isNull();
        assertThat(q.toMs()).isNull();
    }

    @Test
    void fullWidthAndExtraSpacesAreNormalized() {
        QueryNormalizer.Query q = QueryNormalizer.normalize("  报销　流程  ", NOW);

        assertThat(q.text()).isEqualTo("报销 流程");
    }
}
