package app.buddy.assistant;

public final class TokenStatsTest {
    private static void assertEq(String label, long expected, long actual) {
        if (expected != actual) {
            throw new AssertionError(label + ": expected=" + expected + " actual=" + actual);
        }
    }

    public static void main(String[] args) {
        // Turn 1: total in=23510, cache=13952, out=152 => uncached=9558, cache=13952, out=152
        long[] d1 = TokenStatsCore.codexDelta(23510, 13952, 152, 0, 0, 0);
        assertEq("d1 uncached", 9558, d1[0]);
        assertEq("d1 cache", 13952, d1[1]);
        assertEq("d1 out", 152, d1[2]);

        // Duplicate repeated token_count event with identical totals => all zeros
        long[] dup = TokenStatsCore.codexDelta(23510, 13952, 152, 23510, 13952, 152);
        assertEq("dup uncached", 0, dup[0]);
        assertEq("dup cache", 0, dup[1]);
        assertEq("dup out", 0, dup[2]);

        // Turn 2: total in=48367, cache=37376, out=189 => dIn=24857, dCache=23424, uncached=1433, out=37
        long[] d2 = TokenStatsCore.codexDelta(48367, 37376, 189, 23510, 13952, 152);
        assertEq("d2 uncached", 1433, d2[0]);
        assertEq("d2 cache", 23424, d2[1]);
        assertEq("d2 out", 37, d2[2]);

        assertEq("rem 1%", 99, TokenStatsCore.usedPercentToRemaining(1.0));
        assertEq("rem 37%", 63, TokenStatsCore.usedPercentToRemaining(37.0));
        assertEq("rem clamp high", 0, TokenStatsCore.usedPercentToRemaining(120.0));
        assertEq("rem clamp low", 100, TokenStatsCore.usedPercentToRemaining(-5.0));

        System.out.println("TokenStatsTest passed.");
    }
}
