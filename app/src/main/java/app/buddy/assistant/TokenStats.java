package app.buddy.assistant;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Aggregates local Antigravity token usage from transcript.jsonl logs inside Buddy's built-in Linux rootfs.
 * Reads directly from Android app files without spawning proot so the settings screen opens smoothly.
 */
final class TokenStats {

    static final class DayStat {
        final LocalDate date;
        long input;
        long cacheRead;
        long output;
        int calls;

        DayStat(LocalDate date) {
            this.date = date;
        }

        long total(boolean includeCache) {
            return includeCache ? (input + cacheRead + output) : (input + output);
        }
    }

    static final class ModelStat {
        final String rawId;
        final String displayName;
        int calls;
        long totalTokens;
        long nonCacheTokens;

        ModelStat(String rawId, String displayName) {
            this.rawId = rawId;
            this.displayName = displayName;
        }
    }

    static final class Snapshot {
        final long totalInput;
        final long totalCacheRead;
        final long totalOutput;
        final int totalCalls;
        final int sessionCount;
        final long longestSessionMs;
        final int currentStreakDays;
        final int longestStreakDays;
        final String topEffortLabel;
        final int topEffortPct;
        final LocalDate today;
        final TreeMap<LocalDate, DayStat> byDay;
        final List<ModelStat> topModels;

        Snapshot(long totalInput, long totalCacheRead, long totalOutput, int totalCalls, int sessionCount,
                 long longestSessionMs, int currentStreakDays, int longestStreakDays,
                 String topEffortLabel, int topEffortPct, LocalDate today,
                 TreeMap<LocalDate, DayStat> byDay, List<ModelStat> topModels) {
            this.totalInput = totalInput;
            this.totalCacheRead = totalCacheRead;
            this.totalOutput = totalOutput;
            this.totalCalls = totalCalls;
            this.sessionCount = sessionCount;
            this.longestSessionMs = longestSessionMs;
            this.currentStreakDays = currentStreakDays;
            this.longestStreakDays = longestStreakDays;
            this.topEffortLabel = topEffortLabel;
            this.topEffortPct = topEffortPct;
            this.today = today;
            this.byDay = byDay;
            this.topModels = topModels;
        }

        long totalTokens(boolean includeCache) {
            return includeCache ? (totalInput + totalCacheRead + totalOutput) : (totalInput + totalOutput);
        }

        DayStat todayStat() {
            DayStat d = byDay.get(today);
            return d != null ? d : new DayStat(today);
        }

        long peakDayTokens(boolean includeCache) {
            long peak = 0;
            for (DayStat d : byDay.values()) {
                long v = d.total(includeCache);
                if (v > peak) peak = v;
            }
            return peak;
        }

        int cacheHitPct() {
            long denom = totalInput + totalCacheRead;
            if (denom <= 0) return 0;
            return (int) Math.round(totalCacheRead * 100.0 / denom);
        }
    }

    private static volatile Snapshot cached;

    private TokenStats() {
    }

    static Snapshot cached() {
        return cached;
    }

    static Snapshot load(Context c) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone);
        TreeMap<LocalDate, DayStat> byDay = new TreeMap<>();
        Map<String, ModelStat> modelMap = new HashMap<>();
        Map<String, Integer> effortCounts = new HashMap<>();

        long totalInput = 0, totalCacheRead = 0, totalOutput = 0;
        int totalCalls = 0, sessionCount = 0;
        long longestSessionMs = 0;

        List<File> transcripts = findTranscripts(c);
        for (File file : transcripts) {
            boolean hasUsage = false;
            long sessionActiveMs = 0;
            long prevTs = -1;

            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8), 32768)) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.isEmpty()) continue;
                    boolean hasTok = line.contains("\"input_tokens\"") || line.contains("\"output_tokens\"");
                    boolean hasTs = line.contains("\"created_at\"");
                    if (!hasTok && !hasTs) continue;

                    JSONObject obj;
                    try {
                        obj = new JSONObject(line);
                    } catch (Exception ignored) {
                        continue;
                    }

                    long tsMs = parseInstantMs(obj.optString("created_at", ""));
                    if (tsMs > 0) {
                        if (prevTs > 0 && tsMs >= prevTs) {
                            long gap = tsMs - prevTs;
                            // Count contiguous active work spans (gaps under 30 minutes)
                            if (gap <= 30L * 60_000L) {
                                sessionActiveMs += gap;
                            }
                        }
                        prevTs = tsMs;
                    }

                    if (!hasTok) continue;
                    long inp = Math.max(0L, obj.optLong("input_tokens", 0L));
                    long cache = Math.max(0L, obj.optLong("cache_read_tokens", 0L));
                    long out = Math.max(0L, obj.optLong("output_tokens", 0L));
                    if (inp == 0 && cache == 0 && out == 0) continue;

                    hasUsage = true;
                    totalInput += inp;
                    totalCacheRead += cache;
                    totalOutput += out;
                    totalCalls++;

                    LocalDate day = tsMs > 0
                            ? Instant.ofEpochMilli(tsMs).atZone(zone).toLocalDate()
                            : Instant.ofEpochMilli(file.lastModified()).atZone(zone).toLocalDate();
                    DayStat ds = byDay.get(day);
                    if (ds == null) {
                        ds = new DayStat(day);
                        byDay.put(day, ds);
                    }
                    ds.input += inp;
                    ds.cacheRead += cache;
                    ds.output += out;
                    ds.calls++;

                    String rawModel = obj.optString("model", "").trim();
                    if (!rawModel.isEmpty()) {
                        String effort = extractEffort(rawModel);
                        if (effort != null) {
                            Integer prev = effortCounts.get(effort);
                            effortCounts.put(effort, prev == null ? 1 : prev + 1);
                        }
                        String baseKey = stripEffort(rawModel);
                        ModelStat ms = modelMap.get(baseKey);
                        if (ms == null) {
                            ms = new ModelStat(baseKey, friendlyModelName(baseKey));
                            modelMap.put(baseKey, ms);
                        }
                        ms.calls++;
                        ms.totalTokens += (inp + cache + out);
                        ms.nonCacheTokens += (inp + out);
                    }
                }
            } catch (Exception ignored) {
            }

            if (hasUsage) {
                sessionCount++;
                if (sessionActiveMs > longestSessionMs) longestSessionMs = sessionActiveMs;
            }
        }

        // Compute streaks from active days
        int longestStreak = 0;
        int run = 0;
        LocalDate prevDay = null;
        for (LocalDate d : byDay.keySet()) {
            DayStat ds = byDay.get(d);
            if (ds == null || ds.total(true) <= 0) continue;
            if (prevDay != null && ChronoUnit.DAYS.between(prevDay, d) == 1) {
                run++;
            } else {
                run = 1;
            }
            if (run > longestStreak) longestStreak = run;
            prevDay = d;
        }

        int currentStreak = 0;
        LocalDate cursor = byDay.containsKey(today) ? today : today.minusDays(1);
        while (byDay.containsKey(cursor) && byDay.get(cursor).total(true) > 0) {
            currentStreak++;
            cursor = cursor.minusDays(1);
        }

        // Most frequent reasoning effort
        String topEffortLabel = "-";
        int topEffortPct = 0;
        int effortTotal = 0;
        for (int cnt : effortCounts.values()) effortTotal += cnt;
        if (effortTotal > 0) {
            String bestKey = null;
            int bestCnt = 0;
            for (Map.Entry<String, Integer> e : effortCounts.entrySet()) {
                if (e.getValue() > bestCnt) {
                    bestCnt = e.getValue();
                    bestKey = e.getKey();
                }
            }
            if (bestKey != null) {
                topEffortLabel = effortLabelZh(bestKey);
                topEffortPct = (int) Math.round(bestCnt * 100.0 / effortTotal);
            }
        }

        List<ModelStat> topModels = new ArrayList<>(modelMap.values());
        Collections.sort(topModels, (a, b) -> {
            int c1 = Integer.compare(b.calls, a.calls);
            return c1 != 0 ? c1 : Long.compare(b.totalTokens, a.totalTokens);
        });

        Snapshot snap = new Snapshot(totalInput, totalCacheRead, totalOutput, totalCalls, sessionCount,
                longestSessionMs, currentStreak, longestStreak, topEffortLabel, topEffortPct,
                today, byDay, topModels);
        cached = snap;
        return snap;
    }

    private static List<File> findTranscripts(Context c) {
        List<File> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        File root = Linux.root(c);
        if (!root.isDirectory()) return out;

        // 1. Buddy per-chat sessions: /root/.buddy/sessions/<id>/agy-home/.gemini/antigravity-cli/brain/<conv>/.system_generated/logs/transcript.jsonl
        File sessionsDir = new File(root, "root/.buddy/sessions");
        File[] sessions = sessionsDir.listFiles();
        if (sessions != null) {
            for (File s : sessions) {
                if (!s.isDirectory()) continue;
                collectBrainTranscripts(new File(s, "agy-home/.gemini/antigravity-cli/brain"), out, seen);
            }
        }
        // 2. Default home brain (if agy was ever run directly in terminal)
        collectBrainTranscripts(new File(root, "root/.gemini/antigravity-cli/brain"), out, seen);
        return out;
    }

    private static void collectBrainTranscripts(File brainDir, List<File> out, Set<String> seen) {
        if (!brainDir.isDirectory()) return;
        File[] convs = brainDir.listFiles();
        if (convs == null) return;
        for (File conv : convs) {
            if (!conv.isDirectory()) continue;
            File t = new File(conv, ".system_generated/logs/transcript.jsonl");
            if (!t.isFile()) continue;
            try {
                String key = t.getCanonicalPath();
                if (seen.add(key)) out.add(t);
            } catch (Exception e) {
                if (seen.add(t.getAbsolutePath())) out.add(t);
            }
        }
    }

    private static long parseInstantMs(String iso) {
        if (iso == null || iso.isEmpty()) return 0L;
        try {
            return Instant.parse(iso).toEpochMilli();
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private static String extractEffort(String rawModel) {
        String lower = rawModel.toLowerCase(Locale.ROOT);
        String[] levels = {"xhigh", "minimal", "ultra", "medium", "high", "low", "max"};
        for (String lv : levels) {
            if (lower.endsWith("-" + lv) || lower.endsWith("_" + lv)) return lv;
        }
        return null;
    }

    private static String stripEffort(String rawModel) {
        String eff = extractEffort(rawModel);
        if (eff == null) return rawModel;
        return rawModel.substring(0, rawModel.length() - eff.length() - 1);
    }

    private static String effortLabelZh(String code) {
        switch (code) {
            case "minimal": return "极低";
            case "low": return "低";
            case "medium": return "中";
            case "high": return "高";
            case "xhigh": return "极高";
            case "max": return "最大";
            case "ultra": return "超强";
            default: return code;
        }
    }

    static String friendlyModelName(String baseId) {
        if (baseId == null || baseId.isEmpty()) return "未知模型";
        // Reuse Models.readable so names look clean like "Gemini 4 Neon" or "Opus 5.5"
        try {
            String pretty = Models.readable(baseId);
            if (pretty != null && !pretty.isEmpty()) return pretty;
        } catch (Exception ignored) {
        }
        return baseId;
    }

    /** Formats token counts cleanly in Chinese units (e.g. 9,942万 / 79.6万 / 1.3亿 / 8,520). */
    static String formatCount(long n) {
        if (n >= 100_000_000L) {
            double v = n / 100_000_000.0;
            return v >= 100 ? String.format(Locale.CHINA, "%.0f亿", v)
                    : String.format(Locale.CHINA, "%.1f亿", v);
        }
        if (n >= 10_000L) {
            double v = n / 10_000.0;
            return v >= 100 ? String.format(Locale.CHINA, "%,.0f万", v)
                    : String.format(Locale.CHINA, "%.1f万", v);
        }
        return String.format(Locale.CHINA, "%,d", n);
    }

    static String formatDuration(long ms) {
        if (ms <= 0) return "< 1 分";
        long totalMin = Math.max(1L, ms / 60_000L);
        long h = totalMin / 60L;
        long m = totalMin % 60L;
        if (h > 0) return m > 0 ? (h + " 小时 " + m + " 分") : (h + " 小时");
        return m + " 分钟";
    }
}
