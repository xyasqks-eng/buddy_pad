package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class CollabTest {
    private static void assertEq(String label, Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(label + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void assertTrue(String label, boolean cond) {
        if (!cond) throw new AssertionError(label + ": expected true");
    }

    public static void main(String[] args) {
        CollabCore.Config cfg = CollabCore.defaultConfig(Arrays.asList("agy", "codex"));
        assertEq("brain", "agy", cfg.roles.get(CollabCore.ROLE_BRAIN).agent);
        assertEq("hand", "codex", cfg.roles.get(CollabCore.ROLE_HAND).agent);
        assertEq("reviewer", "agy", cfg.roles.get(CollabCore.ROLE_REVIEWER).agent);
        assertEq("fast role", "agy", cfg.roles.get(CollabCore.ROLE_FAST).agent);
        assertEq("tier fast", "agy", cfg.tiers.get(CollabCore.TIER_FAST).agent);
        assertEq("tier standard", "codex", cfg.tiers.get(CollabCore.TIER_STANDARD).agent);
        assertEq("tier deep", "agy", cfg.tiers.get(CollabCore.TIER_DEEP).agent);
        assertTrue("allowed agy", cfg.allowedAgents.contains("agy"));
        assertTrue("allowed codex", cfg.allowedAgents.contains("codex"));

        assertEq("clamp low", 1, CollabCore.clampRounds(0));
        assertEq("clamp mid", 2, CollabCore.clampRounds(2));
        assertEq("clamp high", 5, CollabCore.clampRounds(99));

        assertEq("mode brain_hand", CollabCore.MODE_BRAIN_HAND, CollabCore.normalizeMode("brain_hand"));
        assertEq("mode roundtable", CollabCore.MODE_ROUNDTABLE, CollabCore.normalizeMode("roundtable"));
        assertEq("mode auto", CollabCore.MODE_AUTO, CollabCore.normalizeMode("auto"));
        assertEq("mode unknown", CollabCore.MODE_BRAIN_HAND, CollabCore.normalizeMode("bogus"));

        List<CollabCore.Entry> log = new ArrayList<>();
        log.add(new CollabCore.Entry(1L, "agy", "gemini-4", "brain", "hand", 0, "First plan"));
        log.add(new CollabCore.Entry(2L, "codex", "gpt-5", "hand", "coordinator", 1, "Second impl " + repeat("x", 300)));
        String board = CollabCore.formatBoard(log, 10, 260);
        assertTrue("board has brain entry", board.contains("First plan"));
        assertTrue("board truncated within limit", board.length() <= 260);

        String p1 = CollabCore.buildCoordinatorPrompt(
                CollabCore.MODE_BRAIN_HAND, cfg, Arrays.asList("agy", "codex"), 2, true, false, true, "agy", true, true);
        assertTrue("brain_hand prompt mentions mode", p1.contains("mode: brain_hand"));
        assertTrue("brain_hand prompt mentions Auto-Review ON", p1.contains("Auto-Review ON"));
        assertTrue("brain_hand prompt mentions difficulty tiers", p1.contains("Difficulty tiers"));
        assertTrue("brain_hand prompt mentions fast role", p1.contains("- fast:"));
        assertTrue("brain_hand prompt mentions team_ask", p1.contains("team_ask"));
        assertTrue("brain_hand prompt mentions read-only", p1.contains("isolated sub-agent folders"));

        String p2 = CollabCore.buildCoordinatorPrompt(
                CollabCore.MODE_ROUNDTABLE, cfg, Arrays.asList("agy", "codex"), 3, true, true, true, "codex", false, false);
        assertTrue("roundtable prompt mentions mode", p2.contains("mode: roundtable"));
        assertTrue("roundtable prompt mentions team_discuss", p2.contains("team_discuss"));
        assertTrue("roundtable prompt mentions 3 rounds", p2.contains("3 round(s)"));
        assertTrue("roundtable prompt omits tiers when disabled", !p2.contains("Difficulty tiers"));

        String p3 = CollabCore.buildCoordinatorPrompt(
                CollabCore.MODE_AUTO, cfg, Arrays.asList("agy", "codex"), 2, false, false, false, "agy");
        assertTrue("auto prompt mentions mode", p3.contains("mode: auto"));
        assertTrue("auto prompt mentions team_discuss disabled", p3.contains("team_discuss is disabled"));

        System.out.println("CollabTest passed.");
    }

    private static String repeat(String s, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(s);
        return b.toString();
    }
}
