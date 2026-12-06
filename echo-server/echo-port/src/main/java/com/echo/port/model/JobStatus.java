package com.echo.port.model;

/** 任务状态机：PENDING → RUNNING → SUCCEEDED / FAILED → PENDING（重试）/ DEAD（死信）。 */
public enum JobStatus {
    PENDING,
    RUNNING,
    SUCCEEDED,
    FAILED,
    DEAD
}