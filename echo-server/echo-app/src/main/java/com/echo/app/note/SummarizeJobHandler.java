package com.echo.app.note;

import com.echo.app.job.JobHandler;
import com.echo.app.search.IndexJobHandler;
import com.echo.port.JobQueue;
import com.echo.port.model.Job;
import com.echo.port.model.JobType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** SUMMARIZE 任务：转写完成后由 M3 投递，产出笔记与切片，然后顺手排一个建索引任务。 */
public class SummarizeJobHandler implements JobHandler {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final NoteGenerator generator;
    private final JobQueue queue;

    public SummarizeJobHandler(NoteGenerator generator, JobQueue queue) {
        this.generator = generator;
        this.queue = queue;
    }

    @Override
    public JobType type() {
        return JobType.SUMMARIZE;
    }

    @Override
    public void handle(Job job) {
        String meetingId = meetingIdOf(job.payload());
        generator.generate(meetingId);
        // 笔记写完才建索引；幂等键让重复投递不会重复建
        IndexJobHandler.enqueue(queue, meetingId);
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
