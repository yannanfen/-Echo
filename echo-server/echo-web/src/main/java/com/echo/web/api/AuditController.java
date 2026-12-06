package com.echo.web.api;

import com.echo.app.audit.AuditWriter;
import com.echo.app.audit.CostService;
import com.echo.app.audit.JdbcAuditDao;
import com.echo.common.ApiResponse;
import com.echo.port.audit.AuditEvent;
import com.echo.port.audit.CostSummary;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 审计与成本：分页查询、按天汇总、CSV 导出。 */
@RestController
@RequestMapping("/api/audit")
public class AuditController {

    private static final int PAGE_SIZE = 100;

    private final JdbcAuditDao dao;
    private final CostService costService;
    private final AuditWriter writer;

    public AuditController(JdbcAuditDao dao, CostService costService, AuditWriter writer) {
        this.dao = dao;
        this.costService = costService;
        this.writer = writer;
    }

    public record AuditPage(List<AuditEvent> items, long total, int page, int pageSize, long dropped, long written) {
    }

    @GetMapping
    public ApiResponse<AuditPage> list(@RequestParam(required = false) String date,
                                       @RequestParam(required = false) String action,
                                       @RequestParam(required = false) Boolean ok,
                                       @RequestParam(defaultValue = "0") int page) {
        ZoneId zone = ZoneId.systemDefault();
        Long from = null;
        Long to = null;
        if (date != null && !date.isBlank()) {
            LocalDate day = LocalDate.parse(date);
            from = day.atStartOfDay(zone).toInstant().toEpochMilli();
            to = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        }
        int safePage = Math.max(0, page);
        List<AuditEvent> items = dao.query(from, to, action, ok, safePage * PAGE_SIZE, PAGE_SIZE);
        long total = dao.count(from, to, action, ok);
        return ApiResponse.ok(new AuditPage(items, total, safePage, PAGE_SIZE, writer.dropped(), writer.written()));
    }

    @GetMapping("/summary")
    public ApiResponse<Map<String, Object>> summary(@RequestParam(required = false) String date) {
        LocalDate day = date == null || date.isBlank() ? LocalDate.now() : LocalDate.parse(date);
        CostSummary summary = costService.day(day);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("day", summary.day());
        out.put("totalCost", summary.totalCost());
        out.put("calls", summary.calls());
        out.put("failures", summary.failures());
        out.put("failureRate", summary.failureRate());
        out.put("byModel", summary.costByModel());
        out.put("dropped", writer.dropped());
        out.put("written", writer.written());
        return ApiResponse.ok(out);
    }

    /** CSV 带 BOM，Excel 直接打开不乱码。 */
    @GetMapping("/export.csv")
    public org.springframework.http.ResponseEntity<byte[]> export(@RequestParam(required = false) String date) {
        ZoneId zone = ZoneId.systemDefault();
        Long from = null;
        Long to = null;
        if (date != null && !date.isBlank()) {
            LocalDate day = LocalDate.parse(date);
            from = day.atStartOfDay(zone).toInstant().toEpochMilli();
            to = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        }
        List<AuditEvent> items = dao.query(from, to, null, null, 0, 10_000);
        StringBuilder csv = new StringBuilder("时间,动作,提供方,模型,入token,出token,成本(元),耗时(ms),结果,错误\n");
        for (AuditEvent e : items) {
            csv.append(java.time.Instant.ofEpochMilli(e.createdAtMs()).atZone(zone)
                            .toLocalDateTime().withNano(0)).append(',')
                    .append(e.action()).append(',')
                    .append(nullToEmpty(e.provider())).append(',')
                    .append(nullToEmpty(e.model())).append(',')
                    .append(e.inTokens()).append(',')
                    .append(e.outTokens()).append(',')
                    .append(String.format(java.util.Locale.ROOT, "%.6f", e.cost())).append(',')
                    .append(e.latencyMs()).append(',')
                    .append(e.ok() ? "成功" : "失败").append(',')
                    .append(nullToEmpty(e.error())).append('\n');
        }
        byte[] bom = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] body = csv.toString().getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, out, 0, bom.length);
        System.arraycopy(body, 0, out, bom.length, body.length);
        return org.springframework.http.ResponseEntity.ok()
                .header("content-type", "text/csv; charset=utf-8")
                .header("content-disposition", "attachment; filename=\"audit.csv\"")
                .body(out);
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s.replace(',', '，');
    }
}
