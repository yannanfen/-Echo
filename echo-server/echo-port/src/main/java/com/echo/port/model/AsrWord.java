package com.echo.port.model;

/** ASR 的词级时间戳，时间相对于传入的那段音频。 */
public record AsrWord(long startMs, long endMs, String text) {
}
