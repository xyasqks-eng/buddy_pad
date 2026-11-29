package app.buddy.assistant;

/**
 * Pure-Java math helpers for TokenStats (zero Android/org.json dependencies so host JVM tests run directly).
 */
final class TokenStatsCore {
    private TokenStatsCore() {
    }

    /**
     * Compute monotonic incremental {uncachedInput, cacheRead, output} from Codex cumulative total_token_usage.
     * In OpenAI/Codex usage objects, input_tokens includes cached_input_tokens, so uncachedInput = max(0, dIn - dCache).
     */
    static long[] codexDelta(long curIn, long curCache, long curOut,
                             long prevIn, long prevCache, long prevOut) {
        long dIn = Math.max(0L, curIn - Math.max(0L, prevIn));
        long dCache = Math.max(0L, curCache - Math.max(0L, prevCache));
        long dOut = Math.max(0L, curOut - Math.max(0L, prevOut));
        long uncached = Math.max(0L, dIn - dCache);
        return new long[]{uncached, dCache, dOut};
    }

    /** Convert used percentage (e.g. 1.0 or 37.0) to clamped remaining percentage (0..100). */
    static int usedPercentToRemaining(double usedPct) {
        if (Double.isNaN(usedPct) || Double.isInfinite(usedPct)) return 0;
        int used = (int) Math.round(usedPct);
        return Math.max(0, Math.min(100, 100 - used));
    }
}
