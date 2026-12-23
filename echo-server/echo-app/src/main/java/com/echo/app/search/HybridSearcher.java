package com.echo.app.search;

import com.echo.port.Clock;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 混合检索：关键词（自建倒排，BM25 式打分）+ 向量（余弦）两路召回，RRF 融合。
 *
 * 为什么 RRF：两路分数量纲不同（BM25 几十、余弦 0–1），直接加权需要调参且换语料就失效；
 * RRF 只用排名，k=60 让第一名与第二名的分差平滑下降，是工业界默认的稳妥选择。
 */
public class HybridSearcher {

    static final int RRF_K = 60;
    static final int KEYWORD_CANDIDATES = 300;
    static final int VECTOR_LIMIT = 200;
    /**
     * 单次查询最多取这么多条倒排项。10 万切片时热门词（"切片""下周"）能命中十万条，
     * 全取回来光排序就 1 秒；取前 5000 条足够凑出 300 个候选，代价是 df 只能按取样估算。
     */
    static final int POSTINGS_LIMIT = 5_000;

    private final SearchDao dao;
    private final EmbeddingStore embeddings;
    private final Reranker reranker;
    private final HitAssembler assembler;
    private final Clock clock;

    public HybridSearcher(SearchDao dao, EmbeddingStore embeddings, Reranker reranker,
                          HitAssembler assembler, Clock clock) {
        this.dao = dao;
        this.embeddings = embeddings;
        this.reranker = reranker;
        this.assembler = assembler;
        this.clock = clock;
    }

    public QueryNormalizer.Query normalize(String raw) {
        return QueryNormalizer.normalize(raw, clock.nowMs());
    }

    /** 完整混合检索（关键词 + 向量 + 重排）。 */
    public List<SearchHit> search(String raw, Long fromMs, Long toMs, int limit) {
        QueryNormalizer.Query query = normalize(raw);
        long from = fromMs != null ? fromMs : (query.fromMs() == null ? 0 : query.fromMs());
        long to = toMs != null ? toMs : (query.toMs() == null ? Long.MAX_VALUE : query.toMs());

        Map<String, SearchDao.Hit> keyword = keywordHits(query.text(), from, to);
        List<SearchDao.Hit> vector = embeddings.hasModel()
                ? vectorHits(query.text(), keyword)
                : List.of();
        Map<String, Double> fused = rrf(keyword, vector);

        Map<String, SearchDao.Hit> vectorById = new HashMap<>();
        for (SearchDao.Hit v : vector) {
            vectorById.put(v.doc().chunkId(), v);
        }
        List<SearchDao.Hit> merged = new ArrayList<>();
        for (Map.Entry<String, Double> e : fused.entrySet()) {
            SearchDao.Hit hit = keyword.get(e.getKey());
            if (hit == null) {
                // 关键词路没覆盖到的向量命中也要能出来
                hit = vectorById.get(e.getKey());
            }
            if (hit != null) {
                merged.add(new SearchDao.Hit(hit.doc(), e.getValue()));
            }
        }
        List<SearchDao.Hit> ranked = reranker.rerank(merged, query.text(),
                query.fromMs(), query.toMs());
        List<SearchHit> hits = assembler.assemble(ranked, query.text());
        List<SearchHit> top = hits.size() > limit ? new ArrayList<>(hits.subList(0, limit)) : new ArrayList<>(hits);
        // 对外只给 0–1 的相对相关度（第一名 = 1.00）：RRF 原始分是 1/61 这种量级，
        // 直接展示 0.02 会让人以为检索坏了；排序仍然完全按原始融合分。
        double max = 0;
        for (SearchHit h : top) {
            max = Math.max(max, h.score());
        }
        if (max > 0) {
            List<SearchHit> normalized = new ArrayList<>(top.size());
            for (SearchHit h : top) {
                normalized.add(new SearchHit(h.chunkId(), h.meetingId(), h.meetingTitle(), h.startMs(),
                        h.endMs(), h.snippet(), h.text(), h.score() / max));
            }
            return normalized;
        }
        return top;
    }

    /** 只走关键词的基线（评测里用来对比混合检索的提升）。 */
    public List<SearchHit> keywordOnly(String raw, int limit) {
        QueryNormalizer.Query query = normalize(raw);
        Map<String, SearchDao.Hit> keyword = keywordHits(query.text(), 0, Long.MAX_VALUE);
        List<SearchDao.Hit> ordered = new ArrayList<>(keyword.values());
        ordered.sort(Comparator.comparingDouble((SearchDao.Hit h) -> h.score()).reversed());
        List<SearchHit> hits = assembler.assemble(ordered, query.text());
        return hits.size() > limit ? hits.subList(0, limit) : hits;
    }

    Map<String, SearchDao.Hit> keywordHits(String text, long fromMs, long toMs) {
        List<String> tokens = Tokenizer.tokenize(text);
        Map<String, SearchDao.Hit> byChunk = new LinkedHashMap<>();
        if (!tokens.isEmpty()) {
            int total = Math.max(1, dao.countDocs());
            List<SearchDao.Posting> postings = dao.postings(tokens, POSTINGS_LIMIT);
            // df 走索引精确计数：倒排只取了前 5000 条，用取样数当 df 会把热门词算得过于稀有
            Map<String, Integer> df = new HashMap<>();
            for (String token : tokens) {
                df.put(token, Math.max(1, dao.df(token)));
            }
            Map<String, Double> scores = new HashMap<>();
            for (SearchDao.Posting p : postings) {
                double idf = Math.log(1.0 + (double) total / Math.max(1, df.getOrDefault(p.token(), 1)));
                scores.merge(p.chunkId(), p.tf() * idf, Double::sum);
            }
            List<Map.Entry<String, Double>> sorted = new ArrayList<>(scores.entrySet());
            sorted.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
            List<String> ids = sorted.stream().limit(KEYWORD_CANDIDATES).map(Map.Entry::getKey).toList();
            for (SearchDao.Doc doc : dao.findByIds(ids)) {
                if (doc.tsEndMs() < fromMs || doc.tsStartMs() > toMs) {
                    continue;
                }
                byChunk.put(doc.chunkId(), new SearchDao.Hit(doc, scores.get(doc.chunkId())));
            }
        }
        if (byChunk.isEmpty()) {
            // 降级 1：倒排没命中（生僻词/分词失配）→ LIKE
            List<SearchDao.Doc> docs = dao.likeSearch(text, 50);
            int rank = 0;
            for (SearchDao.Doc doc : docs) {
                byChunk.put(doc.chunkId(), new SearchDao.Hit(doc, 1.0 / (++rank)));
            }
        }
        if (byChunk.isEmpty() && fromMs > 0 && toMs < Long.MAX_VALUE) {
            // 降级 2：只给了时间范围——按时间回放
            int rank = 0;
            for (SearchDao.Doc doc : dao.docsBetween(fromMs, toMs, 50)) {
                byChunk.put(doc.chunkId(), new SearchDao.Hit(doc, 1.0 / (++rank)));
            }
        }
        return byChunk;
    }

    List<SearchDao.Hit> vectorHits(String text, Map<String, SearchDao.Hit> candidates) {
        if (text == null || text.isBlank() || candidates.isEmpty()) {
            return List.of();
        }
        float[] queryVec;
        try {
            queryVec = embeddings.embedForQuery(text);
        } catch (RuntimeException e) {
            // 降级：向量不可用就只保留关键词路
            return List.of();
        }
        List<SearchDao.Hit> scored = new ArrayList<>();
        int n = 0;
        for (SearchDao.Hit candidate : candidates.values()) {
            if (n++ >= VECTOR_LIMIT) {
                break;
            }
            float[] vec = embeddings.vectorOf(candidate.doc().chunkId(), candidate.doc().text());
            scored.add(new SearchDao.Hit(candidate.doc(), EmbeddingStore.cosine(queryVec, vec)));
        }
        scored.sort((a, b) -> Double.compare(b.score(), a.score()));
        return scored;
    }

    /** Reciprocal Rank Fusion：score = Σ 1/(k + rank)，rank 从 1 开始。 */
    static Map<String, Double> rrf(Map<String, SearchDao.Hit> keyword, List<SearchDao.Hit> vector) {
        Map<String, Double> fused = new LinkedHashMap<>();
        int rank = 0;
        for (SearchDao.Hit hit : keyword.values()) {
            fused.merge(hit.doc().chunkId(), 1.0 / (RRF_K + (++rank)), Double::sum);
        }
        rank = 0;
        for (SearchDao.Hit hit : vector) {
            fused.merge(hit.doc().chunkId(), 1.0 / (RRF_K + (++rank)), Double::sum);
        }
        return fused;
    }
}
