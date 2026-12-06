package com.echo.app.archive;

import com.echo.port.model.MeetingMeta;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 规则匹配：条件为空的规则视为通配；同条件下"更具体"的规则优先。
 * 匹配不到任何规则时用默认规则（ALL），保证归档永远有去处。
 */
public final class ArchiveRuleMatcher {

    private ArchiveRuleMatcher() {
    }

    public static Optional<ArchiveRule> pick(List<ArchiveRule> rules, MeetingMeta meta, Set<String> tags) {
        return rules.stream()
                .filter(ArchiveRule::enabled)
                .filter(r -> matches(r, meta, tags))
                .min(Comparator.comparingInt(ArchiveRule::specificity)
                        .thenComparingInt(ArchiveRule::priority));
    }

    static boolean matches(ArchiveRule rule, MeetingMeta meta, Set<String> tags) {
        return switch (rule.matchKind()) {
            case "ALL" -> true;
            case "PROJECT" -> meta.title() != null && meta.title().contains(rule.matchValue());
            case "TAG" -> tags.stream().anyMatch(t -> t.equalsIgnoreCase(rule.matchValue()));
            case "DURATION" -> durationMatches(rule.matchValue(), meta.durationMs());
            default -> false;
        };
    }

    /** 只支持 ">=1000" / "<600000" 这种单边比较：够用，且写错时安静地不匹配。 */
    static boolean durationMatches(String expr, long durationMs) {
        if (expr == null) {
            return false;
        }
        String e = expr.trim();
        try {
            if (e.startsWith(">=")) {
                return durationMs >= Long.parseLong(e.substring(2).trim());
            }
            if (e.startsWith("<=")) {
                return durationMs <= Long.parseLong(e.substring(2).trim());
            }
            if (e.startsWith(">")) {
                return durationMs > Long.parseLong(e.substring(1).trim());
            }
            if (e.startsWith("<")) {
                return durationMs < Long.parseLong(e.substring(1).trim());
            }
            return durationMs >= Long.parseLong(e);
        } catch (NumberFormatException ex) {
            return false;
        }
    }
}
