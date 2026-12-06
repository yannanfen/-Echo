package com.echo.app.archive;

import com.echo.port.model.MeetingMeta;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArchiveRuleMatcherTest {

    private static final MeetingMeta META = new MeetingMeta("m1", "周会", 1_700_000_000_000L, 3_600_000, 3);

    private static ArchiveRule rule(String id, String kind, String value, int priority) {
        return new ArchiveRule(id, id, priority, kind, value, "dir/" + id, true);
    }

    @Test
    void mostSpecificRuleWins() {
        List<ArchiveRule> rules = List.of(
                rule("all", "ALL", "", 999),
                rule("duration", "DURATION", ">=3600000", 50),
                rule("project", "PROJECT", "回声", 10),
                rule("tag", "TAG", "例会", 1));
        Optional<ArchiveRule> picked = ArchiveRuleMatcher.pick(rules, META, java.util.Set.of("例会"));
        assertTrue(picked.isPresent());
        assertEquals("tag", picked.get().id());
    }

    @Test
    void disabledRulesAreIgnored() {
        ArchiveRule tag = new ArchiveRule("tag", "tag", 1, "TAG", "例会", "dir/tag", false);
        List<ArchiveRule> rules = List.of(tag, rule("duration", "DURATION", ">=3600000", 50));
        assertEquals("duration", ArchiveRuleMatcher.pick(rules, META, java.util.Set.of("例会")).orElseThrow().id());
    }

    @Test
    void fallsBackToAllRuleWhenNothingMatches() {
        List<ArchiveRule> rules = List.of(
                rule("project", "PROJECT", "团建", 10),
                rule("all", "ALL", "", 999));
        assertEquals("all", ArchiveRuleMatcher.pick(rules, META, java.util.Set.of()).orElseThrow().id());
    }

    @Test
    void durationComparisonSupportsGreaterEqual() {
        assertTrue(ArchiveRuleMatcher.matches(rule("d", "DURATION", ">=600000", 1), META, java.util.Set.of()));
        assertEquals(false, ArchiveRuleMatcher.matches(rule("d", "DURATION", ">=7200000", 1), META, java.util.Set.of()));
    }

    @Test
    void noRuleAtAllMeansEmpty() {
        assertTrue(ArchiveRuleMatcher.pick(List.of(), META, java.util.Set.of()).isEmpty());
    }
}
