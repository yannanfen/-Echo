package com.echo.port;

import com.echo.port.model.AsrText;

import java.nio.file.Path;
import java.util.List;

/** 语音识别端口：一段音频 → 若干带时间戳的文本。时间戳相对于传入音频的起点。 */
public interface AsrPort {
    List<AsrText> transcribe(Path audioFile);
}