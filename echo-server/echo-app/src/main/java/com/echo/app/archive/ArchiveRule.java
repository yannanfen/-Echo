package com.echo.app.archive;

/**
 * 归档规则。优先级数字越小越优先（100 是默认兜底规则的优先级）。
 * matchKind: ALL / PROJECT / TAG / DURATION；matchValue 对 DURATION 形如 ">=600000"。
 */
public record ArchiveRule(
        String id,
        String name,
        int priority,
        String matchKind,
        String matchValue,
        String dirTemplate,
        boolean enabled) {

    public static final int DEFAULT_PRIORITY = 100;

    /** 规则越具体，优先级数字越小，从而先被 pick 选中。 */
    public int specificity() {
        return switch (matchKind) {
            case "ALL" -> 3;
            case "DURATION" -> 2;
            case "PROJECT" -> 1;
            case "TAG" -> 0;
            default -> 9;
        };
    }
}
