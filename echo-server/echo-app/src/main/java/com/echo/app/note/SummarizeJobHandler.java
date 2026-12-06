package com.echo.app.note;

import com.echo.app.job.JobHandler;
import com.echo.port.model.Job;
import com.echo.port.model.JobType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** SUMMARIZE 任务：转写完成后由 M3 投递，产出笔记与切片。 */
public class SummarizeJobHandler implements JobHandler {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final NoteGenerator generator;

    public SummarizeJobHandler(NoteGenerator generator) {
        this.generator = generator;
    }

    @Override
    public JobType type() {
        return JobType.SUMMARIZE;
    }

    @Override
    public void handle(Job job) {
        generator.generate(meetingIdOf(job.payload()));
    }

    static String meetingIdOf(String payload) {
        try {
            JsonNode node = MAPPER.readTree(payload);
            String id = node.path("meetingId").asText("");
            if (id.isBlank()) {
                throw new IllegalArgumentException("payload 缺少 meetingId：" + payload);
            }
            return id;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("payload 不是合法 JSON：" + payload, e);
        }
    }
}
