package com.echo.port.upload;

import java.io.InputStream;

/**
 * 上传模块对外契约（M1）。四个动作：init 决定秒传/续传/新建，putChunk 写一片，
 * complete 边合并边算哈希，resume 让刷新后的页面能接着传。
 */
public interface UploadApi {

    InitResult init(InitCmd cmd);

    void putChunk(String sessionId, int index, InputStream data, long length);

    CompleteResult complete(String sessionId);

    ResumeInfo resume(String sessionId);
}