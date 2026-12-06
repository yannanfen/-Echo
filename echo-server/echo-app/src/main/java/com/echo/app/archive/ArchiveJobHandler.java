package com.echo.app.archive;

import com.echo.port.JobQueue;
import com.echo.port.model.Job;
import com.echo.port.model.JobType;
import com.echo.app.job.JobHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** job.archive{meetingId} → 归档一场会议。 */
public class ArchiveJobHandler implements JobHandler {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ArchiveService service;

    public ArchiveJobHandler(ArchiveService service) {
        this.service = service;
    }

    @Override
    public JobType type() {
        return JobType.ARCHIVE;
    }

    @Override
    public void handle(Job job) throws Exception {
        JsonNode payload = MAPPER.readTree(job.payload());
        String meetingId = payload.path("meetingId").asText();
        service.archive(meetingId);
    }

    /** 供控制器/其它模块投递归档任务。 */
    public static String enqueue(JobQueue queue, String meetingId) {
        return queue.enqueue(com.echo.port.model.JobSpec.idempotent(
                JobType.ARCHIVE, "{\"meetingId\":\"" + meetingId + "\"}", "archive:" + meetingId));
    }
}
