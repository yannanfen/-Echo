package com.echo.app.audit;

import com.echo.app.model.ModelCallEvent;
import com.echo.port.Clock;
import com.echo.port.IdGen;
import com.echo.port.audit.AuditEvent;
import org.slf4j.MDC;

/** 把 M7 的模型调用事件接到审计写入器上（异步，不阻塞调用方）。 */
public class AuditSink implements ModelCallEvent.Sink {

    private final AuditWriter writer;
    private final IdGen idGen;
    private final Clock clock;
    private final AuditSanitizer sanitizer;

    public AuditSink(AuditWriter writer, IdGen idGen, Clock clock, AuditSanitizer sanitizer) {
        this.writer = writer;
        this.idGen = idGen;
        this.clock = clock;
        this.sanitizer = sanitizer;
    }

    @Override
    public void accept(ModelCallEvent event) {
        writer.offer(new AuditEvent(
                idGen.nextId(),
                "LLM",
                null,
                event.provider(),
                event.model(),
                event.inTokens(),
                event.outTokens(),
                event.costCny(),
                event.latencyMs(),
                event.ok(),
                sanitizer.maskError(event.error(), null),
                MDC.get("traceId"),
                clock.nowMs()));
    }
}
