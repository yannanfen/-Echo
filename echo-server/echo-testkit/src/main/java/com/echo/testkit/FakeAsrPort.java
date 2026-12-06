package com.echo.testkit;

import com.echo.port.AsrPort;
import com.echo.port.model.AsrText;

import java.nio.file.Path;
import java.util.List;

/** 按脚本返回转写结果：transcribe 不依赖真实音频内容，只按调用次数取下一段。 */
public class FakeAsrPort implements AsrPort {

    private final List<AsrText> scripted;

    public FakeAsrPort(List<AsrText> scripted) {
        this.scripted = List.copyOf(scripted);
    }

    @Override
    public List<AsrText> transcribe(Path audioFile) {
        return scripted;
    }
}