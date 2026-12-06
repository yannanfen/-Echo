package com.echo.app.note;

import com.echo.app.llm.OpenAiLlmPort;
import com.echo.app.meeting.JdbcMeetingDao;
import com.echo.app.meeting.MeetingDao;
import com.echo.port.LlmPort;
import com.echo.port.MeetingQueryPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;

/** 笔记模块装配。模型端口在这里先给一个可用实现，M7 再包路由/熔断/预算。 */
@Configuration
public class NoteConfig {

    @Bean
    public NoteDao noteDao(JdbcTemplate jdbc) {
        return new JdbcNoteDao(jdbc);
    }

    @Bean
    public LlmPort llmPort(
            @Value("${echo.llm.base-url:https://api.deepseek.com}") String baseUrl,
            @Value("${echo.llm.api-key:}") String apiKey,
            @Value("${echo.llm.model:deepseek-chat}") String model) {
        return new OpenAiLlmPort(baseUrl, apiKey, model, Duration.ofSeconds(120));
    }

    @Bean
    public NoteGenerator noteGenerator(MeetingQueryPort query, LlmPort llm, NoteDao noteDao,
                                       MeetingDao meetingDao) {
        return new NoteGenerator(query, llm, noteDao, meetingDao);
    }

    @Bean
    public SummarizeJobHandler summarizeJobHandler(NoteGenerator generator) {
        return new SummarizeJobHandler(generator);
    }

    @Bean
    public NoteService noteService(NoteDao noteDao) {
        return new NoteService(noteDao);
    }
}
