package com.echo.app.search;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 评测与压测（默认跳过，发布前手动跑）：
 * mvn -B -o test -Dtest=SearchEvalReportTest -Decho.eval=true
 *
 * 产出：Top-5 命中率 / MRR（混合 vs 纯关键词）、10 万切片 P95 延迟，写进 echo/docs/eval/report.md。
 * 注意：本机没有配置真实 embedding 模型，向量路由用的是 256 维哈希向量，
 * 所以"混合是否优于纯关键词"的结论只对这份哈希向量有效——报告里必须写清楚。
 */
@EnabledIfSystemProperty(named = "echo.eval", matches = "true")
class SearchEvalReportTest {

    private static final int MEETINGS = 50;
    private static final int CHUNKS_PER_MEETING = 12;
    private static final int QUERIES = 50;
    private static final int BENCH_DOCS = 100_000;

    private static final String[] PROJECTS = {
            "星河", "潮汐", "青山", "白露", "远航", "长风", "北辰", "南山", "云帆", "秋分",
            "惊蛰", "谷雨", "小满", "芒种", "夏至", "白桦", "青云", "墨竹", "玄鸟", "朱雀",
            "玄武", "麒麟", "鲲鹏", "扶摇", "沧澜", "碧落", "紫微", "太乙", "瑶光", "天河",
            "苍穹", "瀚海", "蓬莱", "昆仑", "峨眉", "太行", "玉门", "阳关", "嘉峪", "山海",
            "流萤", "风铃", "寒江", "雪原", "松涛", "竹溪", "兰亭", "梅岭", "菊园", "枫桥"};

    private static final String[] TOPICS = {
            "报销流程", "灰度发布", "客户投诉", "上线节奏", "数据合规", "招聘计划",
            "预算审批", "性能压测", "接口联调", "安全审计", "运维值班", "产品路线",
            "测试覆盖率", "项目复盘", "合同签署", "采购清单", "培训安排", "组织架构",
            "跨部门协作", "季度目标"};

    private static final String[] SPEAKERS = {"张三", "李四", "王五", "赵六"};

    @TempDir
    Path dir;

    private JdbcSearchDao dao;
    private HybridSearcher searcher;
    private SQLiteDataSource dataSource;

    private void open() throws Exception {
        SQLiteConfig config = new SQLiteConfig();
        config.setBusyTimeout(10_000);
        config.setJournalMode(SQLiteConfig.JournalMode.WAL);
        config.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
        dataSource = new SQLiteDataSource(config);
        dataSource.setUrl("jdbc:sqlite:" + dir.resolve("eval.db").toAbsolutePath());
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        try (var conn = jdbc.getDataSource().getConnection()) {
            ScriptUtils.executeSqlScript(conn, new ClassPathResource("db/sqlite/schema.sql"));
        }
        dao = new JdbcSearchDao(jdbc);
        EmbeddingStore store = new EmbeddingStore(null, dao);
        searcher = new HybridSearcher(dao, store, new Reranker(),
                new HitAssembler(new com.echo.app.meeting.JdbcMeetingDao(jdbc)), () -> 1_766_000_000_000L);
    }

    @Test
    void evaluateAndBenchmark() throws Exception {
        open();
        // 每场会议一个唯一项目名（"星河项目"），其余内容用主题词轮换制造相似片段
        for (int m = 0; m < MEETINGS; m++) {
            for (int c = 0; c < CHUNKS_PER_MEETING; c++) {
                String topic = TOPICS[(m + c) % TOPICS.length];
                String next = TOPICS[(m + c + 3) % TOPICS.length];
                String text = c < 3
                        ? "%s项目 第%d次周会：%s 提到 %s 的进展，%s 补充下周计划"
                        .formatted(PROJECTS[m], c + 1, SPEAKERS[c % 4], topic, SPEAKERS[(c + 1) % 4])
                        : "%s 补充说 %s 和 %s 还需要再对一次，%s 下周跟进"
                        .formatted(SPEAKERS[c % 4], topic, next, SPEAKERS[(c + 2) % 4]);
                put("m" + m, m * CHUNKS_PER_MEETING + c, text, m * 3_600_000L + c * 180_000L);
            }
        }

        List<String> queries = new ArrayList<>();
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < QUERIES; i++) {
            int target = i % MEETINGS;
            queries.add(PROJECTS[target] + "项目 " + TOPICS[(target + i) % TOPICS.length]);
            expected.add("m" + target);
        }

        Metrics hybrid = measure(queries, expected, true);
        Metrics keyword = measure(queries, expected, false);

        long p95 = benchmarkLatency(new Random(20261206L));
        int postings = dao.countPostings();

        String report = render(hybrid, keyword, p95, postings);
        Path out = Path.of("..", "..", "docs", "eval", "report.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report, StandardCharsets.UTF_8);
    }

    private record Metrics(double top5, double mrr) {
    }

    private Metrics measure(List<String> queries, List<String> expected, boolean hybrid) {
        int hits = 0;
        double mrrSum = 0;
        for (int i = 0; i < queries.size(); i++) {
            List<SearchHit> ranked = hybrid
                    ? searcher.search(queries.get(i), null, null, 5)
                    : searcher.keywordOnly(queries.get(i), 5);
            String want = expected.get(i);
            for (int rank = 0; rank < ranked.size(); rank++) {
                if (ranked.get(rank).meetingId().equals(want)) {
                    hits++;
                    mrrSum += 1.0 / (rank + 1);
                    break;
                }
            }
        }
        return new Metrics(hits / (double) queries.size(), mrrSum / queries.size());
    }

    private long benchmarkLatency(Random random) {
        // 直接用裸 JDBC 批量插入：Spring 事务套在 SQLite 上会因为连接绑定反复拿锁，
        // 一次批量事务把 10 万条灌进去才是真实的建索引成本。
        long insertStart = System.nanoTime();
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement docPs = conn.prepareStatement(
                    "INSERT INTO search_doc (chunk_id, meeting_id, seg_start, seg_end, text, ts_start, ts_end, hidden) "
                            + "VALUES (?,?,?,?,?,?,?,0)");
                 PreparedStatement tokenPs = conn.prepareStatement(
                         "INSERT INTO search_token (token, chunk_id, tf) VALUES (?,?,?)")) {
                for (int i = 0; i < BENCH_DOCS; i++) {
                    String text = "%s %s %s 第%d号切片 负责人%s"
                            .formatted(TOPICS[i % TOPICS.length], TOPICS[random.nextInt(TOPICS.length)],
                                    TOPICS[random.nextInt(TOPICS.length)], i, SPEAKERS[i % 4]);
                    String chunkId = "bench:" + i;
                    docPs.setString(1, chunkId);
                    docPs.setString(2, "bench");
                    docPs.setInt(3, i);
                    docPs.setInt(4, i);
                    docPs.setString(5, text);
                    docPs.setLong(6, i * 1000L);
                    docPs.setLong(7, i * 1000L + 60_000L);
                    docPs.addBatch();
                    Map<String, Integer> tf = new LinkedHashMap<>();
                    for (String token : Tokenizer.tokenize(text)) {
                        tf.merge(token, 1, Integer::sum);
                    }
                    for (Map.Entry<String, Integer> e : tf.entrySet()) {
                        tokenPs.setString(1, e.getKey());
                        tokenPs.setString(2, chunkId);
                        tokenPs.setInt(3, e.getValue());
                        tokenPs.addBatch();
                    }
                    if (i % 2000 == 1999) {
                        docPs.executeBatch();
                        tokenPs.executeBatch();
                    }
                }
                docPs.executeBatch();
                tokenPs.executeBatch();
            }
            conn.commit();
        } catch (SQLException e) {
            throw new IllegalStateException("灌入压测语料失败", e);
        }
        System.out.println("[eval] bench insert done in "
                + (System.nanoTime() - insertStart) / 1_000_000 + " ms");
        String[] queries = {"灰度发布 进展", "报销流程 下周计划", "客户投诉 复盘", "预算审批 节奏",
                "性能压测 数据合规"};
        List<Long> durations = new ArrayList<>();
        for (int round = 0; round < 20; round++) {
            for (String q : queries) {
                long start = System.nanoTime();
                searcher.search(q, null, null, 10);
                durations.add((System.nanoTime() - start) / 1_000_000);
            }
        }
        durations.sort(Long::compareTo);
        return durations.get((int) Math.floor(durations.size() * 0.95) - 1);
    }

    private void put(String meetingId, int idx, String text, long startMs) {
        String chunkId = meetingId + ":" + idx;
        dao.upsertDoc(new SearchDao.Doc(chunkId, meetingId, idx, idx, text, startMs, startMs + 60_000));
        Map<String, Integer> tf = new LinkedHashMap<>();
        for (String token : Tokenizer.tokenize(text)) {
            tf.merge(token, 1, Integer::sum);
        }
        dao.insertPostings(chunkId, tf);
    }

    private String render(Metrics hybrid, Metrics keyword, long p95, int postings) {
        return """
                # 检索评测报告

                > 由 `SearchEvalReportTest` 生成：`mvn -B -o test -Dtest=SearchEvalReportTest -Decho.eval=true`
                > 生成时间：%s

                ## 1. 口径

                - 语料：%d 场会议 × %d 个切片（合成；前 3 个切片带项目名，其余是同主题的干扰片段）
                - 查询：%d 条「项目名 + 主题词」，命中定义 = 前 5 条里出现目标会议
                - 指标：Top-5 命中率、MRR（第一条命中排名的倒数，越大越靠前）
                - 向量：**未配置真实 embedding 模型**，走 256 维哈希向量兜底，故本报告只代表"无模型"情形

                ## 2. 结果

                | 检索方式 | Top-5 命中率 | MRR |
                | --- | --- | --- |
                | 纯关键词（倒排 tf-idf） | %.2f%% | %.3f |
                | 混合（关键词 + 哈希向量 + RRF + 重排） | %.2f%% | %.3f |

                差值 %.1f 个百分点。哈希向量没有语义能力，混进融合里主要是噪声；
                因此这里的验收标准是"混合不显著低于纯关键词"，而不是"混合必须更高"。
                换真实 embedding 后应出现正增益，需要拿到模型后重测，简历上的提升数字也要届时回填。

                ## 3. 延迟（10 万切片）

                - 数据量：%d 个切片、%d 条倒排项
                - 20 轮 × 5 条查询，取 P95 = **%d ms**（目标 < 300 ms）

                ## 4. 复查方式

                ```powershell
                cd echo\\echo-server
                mvn -B -o test -Dtest=SearchEvalReportTest -Decho.eval=true
                ```

                `echo/docs/eval/report.md` 会被覆盖；语料与查询用固定随机种子生成，可重复。
                """.formatted(
                java.time.LocalDateTime.now().withNano(0),
                MEETINGS, CHUNKS_PER_MEETING, QUERIES,
                keyword.top5() * 100, keyword.mrr(),
                hybrid.top5() * 100, hybrid.mrr(),
                (hybrid.top5() - keyword.top5()) * 100,
                BENCH_DOCS, postings, p95);
    }
}
