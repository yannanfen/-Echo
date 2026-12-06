package com.echo.app.search;

import com.echo.port.JobQueue;
import org.springframework.stereotype.Service;

import java.util.List;

/** 检索模块对外入口（控制器只依赖它，不直接摸 DAO）。 */
@Service
public class SearchService {

    private final HybridSearcher searcher;
    private final AskService askService;
    private final JobQueue queue;

    public SearchService(HybridSearcher searcher, AskService askService, JobQueue queue) {
        this.searcher = searcher;
        this.askService = askService;
        this.queue = queue;
    }

    public List<SearchHit> search(String query, Long fromMs, Long toMs, int limit) {
        return searcher.search(query, fromMs, toMs, limit <= 0 ? 20 : limit);
    }

    public AskAnswer ask(String question, Integer limit) {
        return askService.ask(question, limit);
    }

    /** 手动重建索引（正常由 SUMMARIZE 任务自动投递）。 */
    public void indexMeeting(String meetingId) {
        IndexJobHandler.enqueueFresh(queue, meetingId);
    }
}
