package com.echo.port.model;

/** ASR 端口返回的裸文本片段，时间相对于传入的那段音频。 */
public record AsrText(long startMs, long endMs, String text) {
}