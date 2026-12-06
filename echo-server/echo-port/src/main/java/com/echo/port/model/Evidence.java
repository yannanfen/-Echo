package com.echo.port.model;

/** 一条结论的出处：哪一段、第几毫秒、原文是什么。UI 点它就能跳转播放。 */
public record Evidence(String segmentId, long startMs, String text) {
}