package com.echo.app.search;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RerankerTest {

    private final Reranker reranker = new Reranker();

    private static SearchDao.Hit hit(String meetingId, String text, long start, long end, double score) {
        return new SearchDao.Hit(
                new SearchDao.Doc(meetingId + ":" + start, meetingId, 0, 0, text, start, end), score);
    }

    @Test
    void thirdHitFromSameMeetingIsDemoted() {
        List<SearchDao.Hit> ranked = reranker.rerank(List.of(
                hit("m1", "第一条", 0, 1000, 3.0),
                hit("m1", "第二条", 1000, 2000, 2.0),
                hit("m1", "第三条", 2000, 3000, 1.9),
                hit("m2", "别处的一条", 3000, 4000, 1.5)), "", null, null);

        assertThat(ranked.get(0).doc().text()).isEqualTo("第一条");
        for (SearchDao.Hit h : ranked) {
            if (h.doc().text().equals("第三条")) {
                assertThat(h.score()).isLessThan(1.9);
            }
        }
    }

    @Test
    void hitInsideTimeWindowGetsBonus() {
        List<SearchDao.Hit> ranked = reranker.rerank(List.of(
                hit("m1", "早期", 0, 1000, 1.0),
                hit("m1", "区间内", 5000, 6000, 1.0)), "", 4000L, 7000L);

        assertThat(ranked.get(0).doc().text()).isEqualTo("区间内");
    }

    @Test
    void verbatimQueryBoostWins() {
        List<SearchDao.Hit> ranked = reranker.rerank(List.of(
                hit("m1", "报销流程上线", 0, 1000, 1.0),
                hit("m1", "别的内容", 1000, 2000, 1.0)), "报销流程", null, null);

        assertThat(ranked.get(0).doc().text()).isEqualTo("报销流程上线");
    }

    @Test
    void emptyQueryKeepsOriginalOrder() {
        List<SearchDao.Hit> ranked = reranker.rerank(List.of(
                hit("m1", "a", 0, 1, 2.0), hit("m2", "b", 2, 3, 1.0)), "", null, null);

        assertThat(ranked).extracting(h -> h.doc().text()).containsExactly("a", "b");
    }
}
