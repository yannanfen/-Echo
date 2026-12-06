package com.echo.testkit;

import com.echo.port.DiarizePort;
import com.echo.port.model.SpeakerTurn;

import java.nio.file.Path;
import java.util.List;

/** 按脚本返回说话人分段。 */
public class FakeDiarizePort implements DiarizePort {

    private final List<SpeakerTurn> scripted;

    public FakeDiarizePort(List<SpeakerTurn> scripted) {
        this.scripted = List.copyOf(scripted);
    }

    @Override
    public List<SpeakerTurn> diarize(Path audioFile) {
        return scripted;
    }
}