package com.echo.port;

import com.echo.port.model.SpeakerTurn;

import java.nio.file.Path;
import java.util.List;

/** 说话人分离端口：谁在什么时候说话（不关心说了什么）。 */
public interface DiarizePort {
    List<SpeakerTurn> diarize(Path audioFile);
}