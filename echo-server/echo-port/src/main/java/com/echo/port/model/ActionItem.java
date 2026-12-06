package com.echo.port.model;

/** 待办。owner / dueDate 允许为 null（原文没说就是不知道，不许猜）。 */
public record ActionItem(String text, String owner, String dueDate, Evidence evidence) {
}