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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Aggregates local token usage across Antigravity, Codex, and Claude Code from logs inside Buddy's built-in Linux
 * rootfs. Also syncs the latest Codex 5h/weekly rate limits directly into Usage without spawning proot.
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

    static final class MultiSnapshot {
        final Snapshot all;
        final Map<String, Snapshot> byAgent;
        final List<String> agents;

        MultiSnapshot(Snapshot all, Map<String, Snapshot> byAgent, List<String> agents) {
            this.all = all;
            this.byAgent = byAgent;
            this.agents = agents;
        }

        Snapshot forAgent(String agent) {
            if (agent == null || agent.isEmpty() || "all".equals(agent)) return all;
            Snapshot s = byAgent.get(agent);
            return s != null ? s : emptySnapshot(all.today);
        }
    }

    private static final class Accumulator {
        final TreeMap<LocalDate, DayStat> byDay = new TreeMap<>();
        final Map<String, ModelStat> modelMap = new HashMap<>();
        final Map<String, Integer> effortCounts = new HashMap<>();
        long totalInput, totalCacheRead, totalOutput;
        int totalCalls, sessionCount;
        long longestSessionMs;

        void recordCall(LocalDate day, long inp, long cache, long out, String rawModel, String explicitEffort) {
            totalInput += inp;
            totalCacheRead += cache;
            totalOutput += out;
            totalCalls++;

            DayStat ds = byDay.get(day);
            if (ds == null) {
                ds = new DayStat(day);
                byDay.put(day, ds);
            }
            ds.input += inp;
            ds.cacheRead += cache;
            ds.output += out;
            ds.calls++;

            String eff = (explicitEffort != null && !explicitEffort.isEmpty())
                    ? explicitEffort.toLowerCase(Locale.ROOT)
                    : (rawModel != null && !rawModel.isEmpty() ? extractEffort(rawModel) : null);
            if (eff != null && !eff.isEmpty()) {
                Integer prev = effortCounts.get(eff);
                effortCounts.put(eff, prev == null ? 1 : prev + 1);
            }

            if (rawModel != null && !rawModel.isEmpty()) {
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

        void endSession(boolean hasUsage, long activeMs) {
            if (!hasUsage) return;
            sessionCount++;
            if (activeMs > longestSessionMs) longestSessionMs = activeMs;
        }

        Snapshot build(LocalDate today) {
            int longestStreak = 0;
            int run = 0;
            LocalDate prevDay = null;
            for (LocalDate d : byDay.keySet()) {
                DayStat ds = byDay.get(d);
                if (ds == null || ds.total(true) <= 0) continue;
                if (prevDay != null && ChronoUnit.DAYS.between(prevDay, d) == 1) run++;
                else run = 1;
                if (run > longestStreak) longestStreak = run;
                prevDay = d;
            }

            int currentStreak = 0;
            LocalDate cursor = byDay.containsKey(today) ? today : today.minusDays(1);
            while (byDay.containsKey(cursor) && byDay.get(cursor).total(true) > 0) {
                currentStreak++;
                cursor = cursor.minusDays(1);
            }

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

            return new Snapshot(totalInput, totalCacheRead, totalOutput, totalCalls, sessionCount,
                    longestSessionMs, currentStreak, longestStreak, topEffortLabel, topEffortPct,
                    today, byDay, topModels);
        }
    }

    private static volatile Snapshot cached;
    private static volatile MultiSnapshot cachedMulti;

    private TokenStats() {
    }

    static Snapshot cached() {
        return cached;
    }

    static MultiSnapshot cachedAll() {
        return cachedMulti;
    }

    static Snapshot emptySnapshot(LocalDate today) {
        return new Snapshot(0, 0, 0, 0, 0, 0, 0, 0, "-", 0, today,
                new TreeMap<>(), new ArrayList<>());
    }

    static Snapshot load(Context c) {
        return loadAll(c).all;
    }

    static MultiSnapshot loadAll(Context c) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone);

        Accumulator allAcc = new Accumulator();
        Accumulator agyAcc = new Accumulator();
        Accumulator codexAcc = new Accumulator();
        Accumulator claudeAcc = new Accumulator();

        // 1. Antigravity transcripts
        for (File file : findAgyTranscripts(c)) {
            parseAgyFile(file, zone, agyAcc, allAcc);
        }

        // 2. Codex rollout logs + live rate limits
        long latest5hTs = -1, latestWeekTs = -1, latestPlanTs = -1;
        double latest5h = -1, latestWeek = -1;
        long latest5hReset = 0, latestWeekReset = 0;
        String latestPlan = "";

        for (File file : findCodexLogs(c)) {
            long[] rateOut = new long[5]; // {ts5hMs, tsWeekMs, reset5hMs, resetWeekMs, planTsMs}
            double[] pctOut = {-1, -1};
            String[] planOut = {""};
            parseCodexFile(file, zone, codexAcc, allAcc, rateOut, pctOut, planOut);
            if (pctOut[0] >= 0 && rateOut[0] >= latest5hTs) {
                latest5hTs = rateOut[0];
                latest5h = pctOut[0];
                latest5hReset = rateOut[2];
            }
            if (pctOut[1] >= 0 && rateOut[1] >= latestWeekTs) {
                latestWeekTs = rateOut[1];
                latestWeek = pctOut[1];
                latestWeekReset = rateOut[3];
            }
            if (!planOut[0].isEmpty() && rateOut[4] >= latestPlanTs) {
                latestPlanTs = rateOut[4];
                latestPlan = planOut[0];
            }
        }
        if (latest5h >= 0 || latestWeek >= 0) {
            Usage.updateCodexFromLog(c, latest5h, latest5hReset, latestWeek, latestWeekReset, latestPlan);
        }

        // 3. Claude Code logs
        for (File file : findClaudeLogs(c)) {
            parseClaudeFile(file, zone, claudeAcc, allAcc);
        }

        Map<String, Snapshot> byAgent = new LinkedHashMap<>();
        byAgent.put("agy", agyAcc.build(today));
        byAgent.put("codex", codexAcc.build(today));
        byAgent.put("claude", claudeAcc.build(today));

        List<String> agents = new ArrayList<>();
        agents.add("all");
        if (agyAcc.totalCalls > 0 || SetupState.signedIn(c, "agy")) agents.add("agy");
        if (codexAcc.totalCalls > 0 || SetupState.signedIn(c, "codex")) agents.add("codex");
        if (claudeAcc.totalCalls > 0 || SetupState.signedIn(c, "claude")) agents.add("claude");

        Snapshot allSnap = allAcc.build(today);
        MultiSnapshot multi = new MultiSnapshot(allSnap, byAgent, agents);
        cached = allSnap;
        cachedMulti = multi;
        return multi;
    }

    private static void parseAgyFile(File file, ZoneId zone, Accumulator agentAcc, Accumulator allAcc) {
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
                        if (gap <= 30L * 60_000L) sessionActiveMs += gap;
                    }
                    prevTs = tsMs;
                }
                if (!hasTok) continue;
                long inp = Math.max(0L, obj.optLong("input_tokens", 0L));
                long cache = Math.max(0L, obj.optLong("cache_read_tokens", 0L));
                long out = Math.max(0L, obj.optLong("output_tokens", 0L));
                if (inp == 0 && cache == 0 && out == 0) continue;

                hasUsage = true;
                LocalDate day = tsMs > 0
                        ? Instant.ofEpochMilli(tsMs).atZone(zone).toLocalDate()
                        : Instant.ofEpochMilli(file.lastModified()).atZone(zone).toLocalDate();
                String rawModel = obj.optString("model", "").trim();
                agentAcc.recordCall(day, inp, cache, out, rawModel, null);
                allAcc.recordCall(day, inp, cache, out, rawModel, null);
            }
        } catch (Exception ignored) {
        }
        agentAcc.endSession(hasUsage, sessionActiveMs);
        allAcc.endSession(hasUsage, sessionActiveMs);
    }

    private static void parseCodexFile(File file, ZoneId zone, Accumulator agentAcc, Accumulator allAcc,
                                       long[] rateOut, double[] pctOut, String[] planOut) {
        boolean hasUsage = false;
        long sessionActiveMs = 0;
        long prevTs = -1;
        long prevTotIn = 0, prevTotCache = 0, prevTotOut = 0;
        String curModel = "codex";
        String curEffort = "";

        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8), 32768)) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty()) continue;
                boolean want = line.contains("\"turn_context\"") || line.contains("\"token_count\"");
                if (!want) continue;
                JSONObject obj;
                try {
                    obj = new JSONObject(line);
                } catch (Exception ignored) {
                    continue;
                }
                long tsMs = parseInstantMs(obj.optString("timestamp", ""));
                if (tsMs > 0) {
                    if (prevTs > 0 && tsMs >= prevTs) {
                        long gap = tsMs - prevTs;
                        if (gap <= 30L * 60_000L) sessionActiveMs += gap;
                    }
                    prevTs = tsMs;
                }
                String type = obj.optString("type", "");
                JSONObject payload = obj.optJSONObject("payload");
                if (payload == null) continue;

                if ("turn_context".equals(type)) {
                    String m = payload.optString("model", "").trim();
                    if (!m.isEmpty()) curModel = m;
                    JSONObject cm = payload.optJSONObject("collaboration_mode");
                    JSONObject settings = cm == null ? null : cm.optJSONObject("settings");
                    String eff = settings != null ? settings.optString("reasoning_effort", "") : "";
                    if (eff.isEmpty()) eff = payload.optString("effort", "");
                    if (!eff.isEmpty() && !"null".equals(eff)) curEffort = eff;
                    continue;
                }

                if ("event_msg".equals(type) && "token_count".equals(payload.optString("type", ""))) {
                    JSONObject rl = payload.optJSONObject("rate_limits");
                    if (rl != null) {
                        String limitId = rl.optString("limit_id", "").trim();
                        if (limitId.isEmpty() || "null".equals(limitId) || "codex".equals(limitId)) {
                            long rTs = tsMs > 0 ? tsMs : file.lastModified();
                            JSONObject pri = rl.optJSONObject("primary");
                            JSONObject sec = rl.optJSONObject("secondary");
                            double u5 = pri != null && pri.has("used_percent") ? pri.optDouble("used_percent", -1) : -1;
                            double uw = sec != null && sec.has("used_percent") ? sec.optDouble("used_percent", -1) : -1;
                            if (u5 >= 0 && rTs >= rateOut[0]) {
                                rateOut[0] = rTs;
                                pctOut[0] = u5;
                                rateOut[2] = pri.optLong("resets_at", 0L) * 1000L;
                            }
                            if (uw >= 0 && rTs >= rateOut[1]) {
                                rateOut[1] = rTs;
                                pctOut[1] = uw;
                                rateOut[3] = sec.optLong("resets_at", 0L) * 1000L;
                            }
                            String pt = rl.optString("plan_type", "").trim();
                            if (!pt.isEmpty() && !"null".equals(pt) && rTs >= rateOut[4]) {
                                rateOut[4] = rTs;
                                planOut[0] = pt;
                            }
                        }
                    }

                    JSONObject info = payload.optJSONObject("info");
                    JSONObject tot = info == null ? null : info.optJSONObject("total_token_usage");
                    if (tot == null) continue;
                    long curIn = Math.max(0L, tot.optLong("input_tokens", 0L));
                    long curCache = Math.max(0L, tot.optLong("cached_input_tokens", 0L));
                    long curOut = Math.max(0L, tot.optLong("output_tokens", 0L));

                    long[] delta = TokenStatsCore.codexDelta(curIn, curCache, curOut, prevTotIn, prevTotCache, prevTotOut);
                    prevTotIn = Math.max(prevTotIn, curIn);
                    prevTotCache = Math.max(prevTotCache, curCache);
                    prevTotOut = Math.max(prevTotOut, curOut);

                    if (delta[0] == 0 && delta[1] == 0 && delta[2] == 0) continue;
                    hasUsage = true;
                    LocalDate day = tsMs > 0
                            ? Instant.ofEpochMilli(tsMs).atZone(zone).toLocalDate()
                            : Instant.ofEpochMilli(file.lastModified()).atZone(zone).toLocalDate();
                    agentAcc.recordCall(day, delta[0], delta[1], delta[2], curModel, curEffort);
                    allAcc.recordCall(day, delta[0], delta[1], delta[2], curModel, curEffort);
                }
            }
        } catch (Exception ignored) {
        }
        agentAcc.endSession(hasUsage, sessionActiveMs);
        allAcc.endSession(hasUsage, sessionActiveMs);
    }

    private static void parseClaudeFile(File file, ZoneId zone, Accumulator agentAcc, Accumulator allAcc) {
        boolean hasUsage = false;
        long sessionActiveMs = 0;
        long prevTs = -1;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8), 32768)) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty() || !line.contains("\"usage\"")) continue;
                JSONObject obj;
                try {
                    obj = new JSONObject(line);
                } catch (Exception ignored) {
                    continue;
                }
                JSONObject msg = obj.optJSONObject("message");
                JSONObject usage = msg != null ? msg.optJSONObject("usage") : obj.optJSONObject("usage");
                if (usage == null) continue;
                long inp = Math.max(0L, usage.optLong("input_tokens", 0L));
                long cache = Math.max(0L, usage.optLong("cache_read_input_tokens", 0L));
                long out = Math.max(0L, usage.optLong("output_tokens", 0L));
                if (inp == 0 && cache == 0 && out == 0) continue;

                long tsMs = parseInstantMs(obj.optString("timestamp", ""));
                if (tsMs > 0) {
                    if (prevTs > 0 && tsMs >= prevTs) {
                        long gap = tsMs - prevTs;
                        if (gap <= 30L * 60_000L) sessionActiveMs += gap;
                    }
                    prevTs = tsMs;
                }
                hasUsage = true;
                LocalDate day = tsMs > 0
                        ? Instant.ofEpochMilli(tsMs).atZone(zone).toLocalDate()
                        : Instant.ofEpochMilli(file.lastModified()).atZone(zone).toLocalDate();
                String rawModel = msg != null ? msg.optString("model", "").trim() : obj.optString("model", "").trim();
                agentAcc.recordCall(day, inp, cache, out, rawModel, null);
                allAcc.recordCall(day, inp, cache, out, rawModel, null);
            }
        } catch (Exception ignored) {
        }
        agentAcc.endSession(hasUsage, sessionActiveMs);
        allAcc.endSession(hasUsage, sessionActiveMs);
    }

    private static List<File> findAgyTranscripts(Context c) {
        List<File> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        File root = Linux.root(c);
        if (!root.isDirectory()) return out;

        File sessionsDir = new File(root, "root/.buddy/sessions");
        File[] sessions = sessionsDir.listFiles();
        if (sessions != null) {
            for (File s : sessions) {
                if (!s.isDirectory()) continue;
                collectBrainTranscripts(new File(s, "agy-home/.gemini/antigravity-cli/brain"), out, seen);
            }
        }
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
            addUniqueFile(t, out, seen);
        }
    }

    private static List<File> findCodexLogs(Context c) {
        List<File> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        File root = Linux.root(c);
        if (!root.isDirectory()) return out;
        collectJsonlRecursive(new File(root, "root/.codex/sessions"), out, seen, 5);
        File sessionsDir = new File(root, "root/.buddy/sessions");
        File[] sessions = sessionsDir.listFiles();
        if (sessions != null) {
            for (File s : sessions) {
                if (!s.isDirectory()) continue;
                collectJsonlRecursive(new File(s, "codex-home/sessions"), out, seen, 5);
            }
        }
        return out;
    }

    private static List<File> findClaudeLogs(Context c) {
        List<File> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        File root = Linux.root(c);
        if (!root.isDirectory()) return out;
        collectJsonlRecursive(new File(root, "root/.claude/projects"), out, seen, 4);
        File sessionsDir = new File(root, "root/.buddy/sessions");
        File[] sessions = sessionsDir.listFiles();
        if (sessions != null) {
            for (File s : sessions) {
                if (!s.isDirectory()) continue;
                collectJsonlRecursive(new File(s, "claude-home/.claude/projects"), out, seen, 4);
            }
        }
        return out;
    }

    private static void collectJsonlRecursive(File dir, List<File> out, Set<String> seen, int depth) {
        if (depth < 0 || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) collectJsonlRecursive(f, out, seen, depth - 1);
            else if (f.isFile() && f.getName().endsWith(".jsonl")) addUniqueFile(f, out, seen);
        }
    }

    private static void addUniqueFile(File f, List<File> out, Set<String> seen) {
        try {
            String key = f.getCanonicalPath();
            if (seen.add(key)) out.add(f);
        } catch (Exception e) {
            if (seen.add(f.getAbsolutePath())) out.add(f);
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
        try {
            String pretty = Models.readable(baseId);
            if (pretty != null && !pretty.isEmpty()) return pretty;
        } catch (Exception ignored) {
        }
        return baseId;
    }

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
