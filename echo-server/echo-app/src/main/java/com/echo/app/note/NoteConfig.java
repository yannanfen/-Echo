package com.echo.app.note;

import com.echo.app.meeting.MeetingDao;
import com.echo.port.LlmPort;
import com.echo.port.JobQueue;
import com.echo.port.MeetingQueryPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** 笔记模块装配。模型端口由 M7 的 ModelRouter 提供（唯一 LlmPort 实现）。 */
@Configuration
public class NoteConfig {

    @Bean
    public NoteDao noteDao(JdbcTemplate jdbc) {
        return new JdbcNoteDao(jdbc);
    }

    @Bean
    public NoteGenerator noteGenerator(MeetingQueryPort query, LlmPort llm, NoteDao noteDao,
                                       MeetingDao meetingDao) {
        return new NoteGenerator(query, llm, noteDao, meetingDao);
    }

    @Bean
    public SummarizeJobHandler summarizeJobHandler(NoteGenerator generator, JobQueue queue) {
        return new SummarizeJobHandler(generator, queue);
    }

    @Bean
    public NoteService noteService(NoteDao noteDao) {
        return new NoteService(noteDao);
    }
}
