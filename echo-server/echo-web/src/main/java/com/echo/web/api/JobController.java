package com.echo.web.api;

import com.echo.app.job.DeadLetter;
import com.echo.app.job.JobDao;
import com.echo.common.ApiResponse;
import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.JobQueue;
import com.echo.port.model.Job;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 任务看板：看队列状态、看死信、失败任务一键重跑（建新任务，原记录留着查账）。 */
@RestController
@RequestMapping("/api/jobs")
public class JobController {

    private final JobDao jobDao;
    private final JobQueue queue;

    public JobController(JobDao jobDao, JobQueue queue) {
        this.jobDao = jobDao;
        this.queue = queue;
    }

    @GetMapping
    public ApiResponse<List<Job>> list(@RequestParam(required = false) String status,
                                       @RequestParam(defaultValue = "50") int limit) {
        JobStatus st = null;
        if (status != null && !status.isBlank()) {
            try {
                st = JobStatus.valueOf(status.toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "未知状态: " + status);
            }
        }
        return ApiResponse.ok(jobDao.list(st, Math.min(Math.max(limit, 1), 500)));
    }

    @GetMapping("/stats")
    public ApiResponse<Map<String, Integer>> stats() {
        return ApiResponse.ok(jobDao.countByStatus());
    }

    @GetMapping("/dead")
    public ApiResponse<List<DeadLetter>> deadLetters(@RequestParam(defaultValue = "50") int limit) {
        return ApiResponse.ok(jobDao.listDeadLetters(Math.min(Math.max(limit, 1), 500)));
    }

    @PostMapping("/{id}/rerun")
    public ApiResponse<Map<String, String>> rerun(@PathVariable String id) {
        Job job = jobDao.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "任务不存在: " + id));
        if (job.status() != JobStatus.DEAD && job.status() != JobStatus.FAILED) {
            throw new BusinessException(ErrorCode.CONFLICT, "只有失败/死信任务可以重跑，当前状态 " + job.status());
        }
        String newId = queue.enqueue(JobSpec.of(job.type(), job.payload()));
        return ApiResponse.ok(Map.of("jobId", newId, "from", id));
    }
}