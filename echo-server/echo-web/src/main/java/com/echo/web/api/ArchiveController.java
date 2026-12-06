package com.echo.web.api;

import com.echo.app.archive.ArchiveDao;
import com.echo.app.archive.ArchiveRule;
import com.echo.app.archive.ArchiveRuleDao;
import com.echo.app.archive.ArchiveService;
import com.echo.app.meeting.MeetingDao;
import com.echo.common.ApiResponse;
import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.JobQueue;
import com.echo.port.model.Meeting;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 归档与回收站接口（M5）。 */
@RestController
public class ArchiveController {

    private final ArchiveService service;
    private final ArchiveRuleDao ruleDao;
    private final MeetingDao meetingDao;
    private final JobQueue queue;

    public ArchiveController(ArchiveService service, ArchiveRuleDao ruleDao, MeetingDao meetingDao, JobQueue queue) {
        this.service = service;
        this.ruleDao = ruleDao;
        this.meetingDao = meetingDao;
        this.queue = queue;
    }

    /** 触发归档：立刻执行一次（同步），失败抛业务异常。 */
    @PostMapping("/api/meetings/{id}/archive")
    public ApiResponse<Map<String, Object>> archive(@PathVariable("id") String meetingId) {
        ArchiveDao.ArchiveRow row = service.archive(meetingId);
        return ApiResponse.ok(Map.of("meetingId", row.meetingId(), "path", row.path()));
    }

    /** 归档列表（带标题，前端目录树用）。 */
    @GetMapping("/api/archives")
    public ApiResponse<Map<String, Object>> list(@RequestParam(name = "limit", defaultValue = "100") int limit,
                                                 @RequestParam(name = "offset", defaultValue = "0") int offset) {
        List<ArchiveDao.ArchiveRow> rows = service.list(limit, offset);
        List<Map<String, Object>> items = new ArrayList<>();
        for (ArchiveDao.ArchiveRow row : rows) {
            String title = meetingDao.findById(row.meetingId()).map(Meeting::title).orElse("(已删除的会议)");
            items.add(Map.of("meetingId", row.meetingId(), "path", row.path(), "title", title,
                    "archivedAtMs", row.createdAtMs(),
                    "fileName", Path.of(row.path()).getFileName().toString()));
        }
        return ApiResponse.ok(Map.of("total", service.count(), "items", items));
    }

    /** 下载/预览 Markdown：`?download=1` 时带 attachment 头。 */
    @GetMapping("/api/archives/{meetingId}/export")
    public ResponseEntity<byte[]> export(@PathVariable("meetingId") String meetingId,
                                         @RequestParam(name = "download", defaultValue = "0") int download) {
        ArchiveDao.ArchiveRow row = service.list(1000, 0).stream()
                .filter(r -> r.meetingId().equals(meetingId)).findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "这场会议还没有归档：" + meetingId));
        Path path = Path.of(row.path());
        byte[] body;
        try {
            body = Files.readAllBytes(path);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.STORAGE_ERROR, "读取归档文件失败：" + path, e);
        }
        String name = path.getFileName().toString();
        String disposition = download == 1
                ? "attachment; filename*=UTF-8''" + java.net.URLEncoder.encode(name, StandardCharsets.UTF_8)
                : "inline";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                .contentType(new MediaType("text", "markdown", StandardCharsets.UTF_8))
                .body(body);
    }

    @DeleteMapping("/api/archives/{meetingId}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable("meetingId") String meetingId) {
        service.softDelete(meetingId);
        return ApiResponse.ok(Map.of("meetingId", meetingId, "deleted", true));
    }

    @PostMapping("/api/archives/{meetingId}/restore")
    public ApiResponse<Map<String, Object>> restore(@PathVariable("meetingId") String meetingId) {
        ArchiveDao.ArchiveRow row = service.restore(meetingId);
        return ApiResponse.ok(Map.of("meetingId", row.meetingId(), "path", row.path()));
    }

    @GetMapping("/api/recycle-bin")
    public ApiResponse<Map<String, Object>> recycle(@RequestParam(name = "limit", defaultValue = "100") int limit) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (ArchiveDao.RecycleRow row : service.recycleItems(limit)) {
            String title = meetingDao.findById(row.meetingId()).map(Meeting::title).orElse("(未知会议)");
            items.add(Map.of("meetingId", row.meetingId(), "title", title, "originPath", row.originPath(),
                    "deletedAtMs", row.deletedAtMs(), "purgeAtMs", row.purgeAtMs()));
        }
        return ApiResponse.ok(Map.of("items", items));
    }

    /** 规则列表（前端"设置"页可编辑目录模板）。 */
    @GetMapping("/api/archive-rules")
    public ApiResponse<List<Map<String, Object>>> rules() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (ArchiveRule r : ruleDao.listAll()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.id());
            m.put("name", r.name());
            m.put("priority", r.priority());
            m.put("matchKind", r.matchKind());
            m.put("matchValue", r.matchValue());
            m.put("dirTemplate", r.dirTemplate());
            m.put("enabled", r.enabled());
            items.add(m);
        }
        return ApiResponse.ok(items);
    }

    /** 整体替换规则集（简单起见不做增量编辑）。 */
    @PostMapping("/api/archive-rules")
    public ApiResponse<Map<String, Object>> saveRules(@RequestBody List<ArchiveRule> rules) {
        List<ArchiveRule> clean = new ArrayList<>();
        int index = 0;
        for (ArchiveRule r : rules) {
            String id = r.id() == null || r.id().isBlank() ? "rule-" + (++index) : r.id();
            clean.add(new ArchiveRule(id, r.name() == null ? id : r.name(), r.priority(),
                    r.matchKind() == null ? "ALL" : r.matchKind(), r.matchValue(), r.dirTemplate(),
                    r.enabled()));
        }
        ruleDao.deleteAll();
        for (ArchiveRule r : clean) {
            ruleDao.insert(r);
        }
        return ApiResponse.ok(Map.of("count", clean.size()));
    }
}
