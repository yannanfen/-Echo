package com.echo.port.model;

/** 说话人分离的一段：某人在 [startMs, endMs) 说话。 */
public record SpeakerTurn(long startMs, long endMs, String speaker) {
}