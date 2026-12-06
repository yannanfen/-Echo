package com.echo.app.audit;

import com.echo.app.job.JobHandler;
import com.echo.port.Clock;
import com.echo.port.IdGen;
import com.echo.port.audit.AuditEvent;
import com.echo.port.model.Job;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.MDC;

/**
 * 作业审计切面：每个 JobHandler 执行都留一条记录（成功/失败、耗时、目标 id）。
 *
 * 为什么用切面而不是在每个 handler 里手写：handler 有 5 个，将来会更多，
 * 手写一定会漏；切面是"所有作业自动都有账"。
 *
 * 模型调用的审计不走切面——`ModelRouter` 是唯一出口，直接发事件更准
 * （切面记不到"路由到哪个 provider、花了多少钱"）。
 */
@Aspect
public class AuditAspect {

    private final AuditWriter writer;
    private final IdGen idGen;
    private final Clock clock;
    private final AuditSanitizer sanitizer;

    public AuditAspect(AuditWriter writer, IdGen idGen, Clock clock, AuditSanitizer sanitizer) {
        this.writer = writer;
        this.idGen = idGen;
        this.clock = clock;
        this.sanitizer = sanitizer;
    }

    @Around("execution(* com.echo.app..*.handle(com.echo.port.model.Job))")
    public Object aroundHandler(ProceedingJoinPoint pjp) throws Throwable {
        Job job = (Job) pjp.getArgs()[0];
        String action = pjp.getTarget() instanceof JobHandler handler ? "JOB." + handler.type().name() : "JOB";
        long start = clock.nowMs();
        boolean ok = true;
        String error = null;
        try {
            return pjp.proceed();
        } catch (Throwable t) {
            ok = false;
            error = sanitizer.maskError(t.getClass().getSimpleName() + ": " + t.getMessage(), null);
            throw t;
        } finally {
            writer.offer(AuditEvent.job(idGen.nextId(), action, job.id(), clock.nowMs() - start,
                    ok, error, MDC.get("traceId"), clock.nowMs()));
        }
    }
}
