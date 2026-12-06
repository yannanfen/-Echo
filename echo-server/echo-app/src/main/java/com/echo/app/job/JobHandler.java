package com.echo.app.job;

import com.echo.port.model.Job;
import com.echo.port.model.JobType;

/** 任务处理器：声明自己负责的类型，抛异常 → 队列按退避重试；正常返回 → SUCCEEDED。 */
public interface JobHandler {

    JobType type();

    void handle(Job job) throws Exception;
}