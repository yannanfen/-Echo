package com.echo.app.search;

import com.echo.app.meeting.MeetingDao;
import com.echo.port.Clock;
import com.echo.port.EmbeddingPort;
import com.echo.port.LlmPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** M6 装配。EmbeddingPort 是可选件：没有就用哈希向量兜底（见 EmbeddingStore）。 */
@Configuration
public class SearchConfig {

    @Bean
    public SearchDao searchDao(JdbcTemplate jdbc) {
        return new JdbcSearchDao(jdbc);
    }

    @Bean
    public EmbeddingStore embeddingStore(SearchDao dao, ObjectProvider<EmbeddingPort> port) {
        return new EmbeddingStore(port.getIfAvailable(), dao);
    }

    @Bean
    public HitAssembler hitAssembler(MeetingDao meetingDao) {
        return new HitAssembler(meetingDao);
    }

    @Bean
    public HybridSearcher hybridSearcher(SearchDao dao, EmbeddingStore embeddings,
                                         HitAssembler assembler, Clock clock) {
        return new HybridSearcher(dao, embeddings, new Reranker(), assembler, clock);
    }

    @Bean
    public AskService askService(HybridSearcher searcher, LlmPort llm) {
        return new AskService(searcher, llm);
    }

    @Bean
    public IndexJobHandler indexJobHandler(com.echo.app.meeting.MeetingDao meetingDao,
                                           com.echo.app.note.NoteDao noteDao,
                                           SearchDao dao, EmbeddingStore embeddings) {
        return new IndexJobHandler(meetingDao, noteDao, dao, embeddings);
    }
}
