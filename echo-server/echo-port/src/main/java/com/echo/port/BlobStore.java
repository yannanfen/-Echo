package com.echo.port;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

/**
 * 内容寻址的本地文件存储。key 是内容的 sha256，同一份文件只存一份（秒传的基础）。
 * 实现负责原子写：先写 .tmp 再 rename，避免断电留下半截文件。
 */
public interface BlobStore {
    boolean exists(String sha256);

    long size(String sha256);

    /** 写入；expectedSize 用于校验，-1 表示不校验。 */
    void put(String sha256, InputStream in, long expectedSize) throws IOException;

    InputStream open(String sha256) throws IOException;

    /** 给 ffmpeg / 模型进程用的真实路径。 */
    Path path(String sha256) throws IOException;

    void delete(String sha256);
}