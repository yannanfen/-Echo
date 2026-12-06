package com.echo.port.upload;

/** 客户端开传前先问一次：这个文件我是不是已经有了？传到哪了？ */
public record InitCmd(String filename, long size, String sha256, Long chunkSize) {
}