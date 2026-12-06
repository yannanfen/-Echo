package com.echo.port.model;

/** 任务类型。新增类型必须同时更新 JobHandler 分派表与 docs/dev-log.md。 */
public enum JobType {
    TRANSCRIBE,
    SUMMARIZE,
    ARCHIVE,
    INDEX
}