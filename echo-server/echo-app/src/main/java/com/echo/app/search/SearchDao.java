package com.echo.app.search;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** search_doc / search_token / embedding 三张表的读写（M6 拥有）。 */
public interface SearchDao {

    /** 一个可检索片段（来自 note_chunk，带绝对时间戳）。 */
    record Doc(String chunkId, String meetingId, int segStart, int segEnd, String text,
               long tsStartMs, long tsEndMs) {
    }

    record Posting(String chunkId, String token, int tf) {
    }

    record Hit(Doc doc, double score) {
    }

    void upsertDoc(Doc doc);

    void deleteByMeeting(String meetingId);

    void insertPostings(String chunkId, Map<String, Integer> tf);

    int countDocs();

    int countPostings();

    /** 某批 token 的所有倒排项；调用方在内存里算分（避免依赖 SQLite 的 log 函数）。 */
    List<Posting> postings(List<String> tokens, int maxRows);

    /** 词出现在多少个切片里（df）；走 (token, chunk_id) 索引，只读索引不回表。 */
    int df(String token);

    List<Doc> findByIds(List<String> chunkIds);

    /** LIKE 兜底：倒排索引不可用或分词失败时还能搜出东西。 */
    List<Doc> likeSearch(String keyword, int limit);

    List<Doc> docsBetween(long fromMs, long toMs, int limit);

    Optional<byte[]> loadVector(String chunkId);

    void saveVector(String chunkId, int dim, byte[] vector);

    void deleteVectorsByMeeting(String meetingId);

    List<String> chunkIdsOf(String meetingId);
}
