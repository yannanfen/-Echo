package com.echo.app.search;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class HybridSearchTest {

    @TempDir
    Path dir;

    private SearchEnv env;

    @BeforeEach
    void setUp() throws Exception {
        env = SearchEnv.create(dir.resolve("search.db"))
                .meeting("m1", "周会", 1_766_000_000_000L)
                .meeting("m2", "客户访谈", 1_766_100_000_000L)
                .doc("m1", 0, "这周把报销流程上线，灰度百分之十", 1_766_000_000_000L, 1_766_000_030_000L)
                .doc("m1", 1, "上线后观察错误率和投诉量", 1_766_000_060_000L, 1_766_000_090_000L)
                .doc("m2", 0, "客户希望下周看到报销流程的演示", 1_766_100_000_000L, 1_766_100_030_000L);
    }

    @Test
    void keywordSearchFindsChunksAndFillsMeetingTitle() {
        List<SearchHit> hits = env.searcher.search("报销流程", null, null, 10);

        assertThat(hits).isNotEmpty();
        assertThat(hits).allSatisfy(h -> {
            assertThat(h.meetingTitle()).isNotBlank();
            assertThat(h.text()).contains("报销");
        });
        assertThat(hits.get(0).snippet().length()).isLessThanOrEqualTo(HitAssembler.SNIPPET_CHARS + 2);
    }

    @Test
    void asciiQueryWithoutBigramsFallsBackToLike() {
        // "x" 不是合法 token（英文单词至少 2 个字符），倒排检索必然空转，只能走 LIKE
        env.doc("m2", 1, "临时备注 x 标记", 1_766_100_060_000L, 1_766_100_090_000L);

        List<SearchHit> hits = env.searcher.search("x", null, null, 10);

        assertThat(hits).isNotEmpty();
        assertThat(hits.get(0).text()).contains("x 标记");
    }

    @Test
    void timeOnlyQueryReturnsThatWindow() {
        long from = 1_766_000_000_000L;
        long to = 1_766_000_040_000L;

        List<SearchHit> hits = env.searcher.search("随便说点什么", from, to, 10);

        assertThat(hits).isNotEmpty();
        // 返回给前端的是"音频内的相对偏移"，不能是绝对时间戳（否则界面会显示成 499041:59:54）
        assertThat(hits).allSatisfy(h -> assertThat(h.startMs()).isBetween(0L, 3_600_000L));
    }

    @Test
    void unknownTextYieldsNoHitsInsteadOfError() {
        assertThat(env.searcher.search("量子纠缠退火机", null, null, 10)).isEmpty();
    }

    @Test
    void rrfGivesEqualWeightToBothRanks() {
        Map<String, SearchDao.Hit> keyword = new LinkedHashMap<>();
        keyword.put("a", new SearchDao.Hit(doc("a"), 9));
        keyword.put("b", new SearchDao.Hit(doc("b"), 5));
        List<SearchDao.Hit> vector = List.of(
                new SearchDao.Hit(doc("b"), 0.9), new SearchDao.Hit(doc("a"), 0.5));

        Map<String, Double> fused = HybridSearcher.rrf(keyword, vector);

        assertThat(fused.get("a")).isCloseTo(1.0 / 61 + 1.0 / 62, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(fused.get("b")).isCloseTo(1.0 / 62 + 1.0 / 61, org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    void keywordOnlyBaselineStillReturnsHits() {
        assertThat(env.searcher.keywordOnly("报销流程", 10)).isNotEmpty();
    }

    @Test
    void limitIsRespected() {
        assertThat(env.searcher.search("上线", null, null, 1)).hasSize(1);
    }

    private static SearchDao.Doc doc(String id) {
        return new SearchDao.Doc(id, "m1", 0, 0, "text", 0, 1);
    }
}
