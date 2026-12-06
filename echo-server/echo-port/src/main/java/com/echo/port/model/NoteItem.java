package com.echo.port.model;

/** 笔记里的一条要点，必须带出处（不允许无引用的编造）。 */
public record NoteItem(String text, Evidence evidence) {
}