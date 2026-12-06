package com.echo.web.api;

import com.echo.app.meeting.MeetingService;
import com.echo.app.meeting.ProgressWriter;
import com.echo.common.ApiResponse;
import com.echo.port.model.TranscriptView;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

@RestController
@RequestMapping("/api/meetings")
public class MeetingController {

    private final MeetingService service;
    private final ProgressWriter progress;

    public MeetingController(MeetingService service, ProgressWriter progress) {
        this.service = service;
        this.progress = progress;
    }

    @GetMapping
    public ApiResponse<List<MeetingService.MeetingSummary>> list(
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return ApiResponse.ok(service.list(limit, offset));
    }

    @GetMapping("/{id}")
    public ApiResponse<MeetingService.MeetingSummary> get(@PathVariable String id) {
        return ApiResponse.ok(service.get(id));
    }

    @GetMapping("/{id}/transcript")
    public ApiResponse<TranscriptView> transcript(@PathVariable String id) {
        return ApiResponse.ok(service.transcript(id));
    }

    @GetMapping("/{id}/progress")
    public ApiResponse<ProgressWriter.Progress> progress(@PathVariable String id) {
        return ApiResponse.ok(service.progress(id));
    }

    /** 转写进度推送：前端拿到"12/40 段"这种实时数。断线重连会先补发最后一条。 */
    @GetMapping(value = "/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable String id) {
        return progress.subscribe(id);
    }
}