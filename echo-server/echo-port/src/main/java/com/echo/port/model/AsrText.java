package com.echo.port.model;

/** ASR 端口返回的裸文本片段，时间相对于传入的那段音频。 */
public record AsrText(long startMs, long endMs, String text, java.util.List<AsrWord> words) {

    public AsrText {
        words = words == null ? java.util.List.of() : java.util.List.copyOf(words);
    }

    /** 兼容旧调用：只有句子级时间、没有词级时间。 */
    public AsrText(long startMs, long endMs, String text) {
        this(startMs, endMs, text, java.util.List.of());
    }
}
