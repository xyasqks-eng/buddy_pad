package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateUtils;
import org.json.JSONObject;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * How much of the plan is used: the 5-hour and weekly windows from Claude Code's rate_limit_event, Codex's session log,
 * and Antigravity's `agy -p /usage`, kept per agent and account (another account's numbers never show after a sign-in
 * change). Scheduled tasks and rules spend the plan unattended, so a chat says once per window when it passes 80% and 95%.
 */
final class Usage {
    private static final String FIVE = "five_hour", WEEK = "seven_day";
    private static final AtomicBoolean agyRefreshing = new AtomicBoolean(false);
    private static final java.util.List<Runnable> agyCallbacks = new java.util.ArrayList<>();

    static boolean isAgyRefreshing() {
        return agyRefreshing.get();
    }

    private Usage() {
    }

    private static SharedPreferences sp(Context c, String agent) {
        return c.getSharedPreferences("usage_" + agent, Context.MODE_PRIVATE);
    }

    private static String acctEmail(String agent) {
        String e = Account.of(agent).email;
        return e == null ? "" : e;
    }

    private static boolean emailMatches(SharedPreferences p, String agent) {
        String cur = acctEmail(agent);
        String saved = p.getString("email", "");
        return cur.isEmpty() || saved.isEmpty() || cur.equals(saved);
    }

    /** Persist Codex 5h & weekly rate-limit snapshots read from local Codex rollout logs. */
    static void updateCodexFromLog(Context c, double used5h, long reset5hMs,
                                   double usedWeek, long resetWeekMs, String planType) {
        if (c == null || (used5h < 0 && usedWeek < 0)) return;
        SharedPreferences.Editor e = sp(c, "codex").edit()
                .putString("email", acctEmail("codex"))
                .putLong("at", System.currentTimeMillis());
        if (used5h >= 0) {
            e.putInt(FIVE, (int) Math.round(used5h)).putLong(FIVE + "_reset", reset5hMs);
        }
        if (usedWeek >= 0) {
            e.putInt(WEEK, (int) Math.round(usedWeek)).putLong(WEEK + "_reset", resetWeekMs);
        }
        if (planType != null && !planType.isEmpty()) {
            e.putString("plan_type", planType);
        }
        e.apply();
    }

    static String planType(Context c, String agent) {
        if (c == null || agent == null) return "";
        return sp(c, agent).getString("plan_type", "");
    }

    /** The agents that report their plan's limits (the others' tools don't say). */
    static boolean reports(String agent) {
        return "claude".equals(agent) || "codex".equals(agent) || "agy".equals(agent);
    }

    /**
     * A rate_limit_event from Claude Code / Codex / Antigravity: {rate_limit_info: {unifiedWindows: {five_hour|seven_day: {utilization,
     * resetsAt}}, agyGroups?: {gemini_5h, gemini_week, claude_5h, claude_week}}}. Returns the warning to show in the chat, or null.
     */
    static String onEvent(Context c, String agent, JSONObject ev) {
        if (!reports(agent)) return null;
        JSONObject info = ev.optJSONObject("rate_limit_info");
        JSONObject windows = info == null ? null : info.optJSONObject("unifiedWindows");
        JSONObject groups = info == null ? null : info.optJSONObject("agyGroups");
        if (windows == null && groups == null) return null;
        SharedPreferences.Editor e = sp(c, agent).edit().putString("email", acctEmail(agent))
                .putLong("at", System.currentTimeMillis());
        if (groups != null) {
            for (String k : new String[]{"gemini_5h", "gemini_week", "claude_5h", "claude_week"}) {
                if (groups.has(k)) e.putInt(k, groups.optInt(k, -1));
            }
        }
        String warning = null;
        if (windows != null) {
            for (String w : new String[]{FIVE, WEEK}) {
                JSONObject o = windows.optJSONObject(w);
                if (o == null || !o.has("utilization")) continue;
                double u = o.optDouble("utilization", 0);
                int pct = (int) Math.round(u > 1 ? u : u * 100);
                long reset = o.optLong("resetsAt", 0) * 1000;
                e.putInt(w, pct).putLong(w + "_reset", reset);
                int level = pct >= 95 ? 95 : pct >= 80 ? 80 : 0;
                String last = sp(c, agent).getString(w + "_warned", "");
                int warned = last.startsWith(reset + ":") ? Integer.parseInt(last.substring(last.indexOf(':') + 1)) : 0;
                if (level > warned) {
                    e.putString(w + "_warned", reset + ":" + level);
                    if (warning == null) warning = c.getString(FIVE.equals(w) ? R.string.usage_warn_five
                            : R.string.usage_warn_week, pct, when(c, reset));
                }
            }
        }
        e.apply();
        return warning;
    }

    /** Parse TSV or space-aligned output from `agy -p /usage` and save remaining & used percentages. Returns true if any row was parsed. */
    static boolean parseAgyOutput(Context c, String stdout) {
        if (stdout == null || stdout.isEmpty()) return false;
        int g5 = -1, gw = -1, c5 = -1, cw = -1;
        long g5r = 0, gwr = 0, c5r = 0, cwr = 0;
        long fiveReset = 0, weekReset = 0;
        int min5 = 101, minW = 101;
        for (String line : stdout.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            String[] p = trimmed.split("\t");
            if (p.length < 4) p = trimmed.split("\\s{2,}");
            if (p.length < 4 || !p[2].trim().endsWith("%")) continue;
            String group = p[0].trim();
            String kind = p[1].trim();
            int rem;
            try {
                rem = Integer.parseInt(p[2].trim().replace("%", ""));
            } catch (NumberFormatException ignored) {
                continue;
            }
            long resetMs = 0;
            String rawTs = p[3].trim();
            try {
                String iso = rawTs.endsWith(" UTC") ? rawTs.replace(" UTC", ":00Z").replace(" ", "T") : rawTs;
                long parsed = Instant.parse(iso).toEpochMilli();
                // 1970-01-01 means full / unstarted window, treat as 0 (no active countdown)
                resetMs = parsed >= 946_684_800_000L ? parsed : 0L;
            } catch (Exception ignored) {
                resetMs = 0L;
            }
            boolean isFive = kind.contains("Five");
            boolean isWeek = kind.contains("Week");
            boolean isGemini = group.toLowerCase(java.util.Locale.ROOT).contains("gemini");
            if (isFive) {
                if (isGemini) { g5 = rem; g5r = resetMs; } else { c5 = rem; c5r = resetMs; }
                if (rem < min5) { min5 = rem; fiveReset = resetMs; }
            } else if (isWeek) {
                if (isGemini) { gw = rem; gwr = resetMs; } else { cw = rem; cwr = resetMs; }
                if (rem < minW) { minW = rem; weekReset = resetMs; }
            }
        }
        if (g5 < 0 && gw < 0 && c5 < 0 && cw < 0) return false;
        SharedPreferences.Editor e = sp(c, "agy").edit()
                .putString("email", acctEmail("agy"))
                .putLong("at", System.currentTimeMillis());
        if (g5 >= 0) e.putInt("gemini_5h", g5).putLong("gemini_5h_reset", g5r);
        if (gw >= 0) e.putInt("gemini_week", gw).putLong("gemini_week_reset", gwr);
        if (c5 >= 0) e.putInt("claude_5h", c5).putLong("claude_5h_reset", c5r);
        if (cw >= 0) e.putInt("claude_week", cw).putLong("claude_week_reset", cwr);
        if (min5 <= 100) e.putInt(FIVE, Math.max(0, 100 - min5)).putLong(FIVE + "_reset", fiveReset);
        if (minW <= 100) e.putInt(WEEK, Math.max(0, 100 - minW)).putLong(WEEK + "_reset", weekReset);
        e.apply();
        return true;
    }

    /** Refresh Antigravity quota in the background via `agy -p /usage` and run all queued callbacks on the main thread. */
    static void refreshAgyAsync(Context c, Runnable onDone) {
        synchronized (agyCallbacks) {
            if (onDone != null) agyCallbacks.add(onDone);
        }
        if (!agyRefreshing.compareAndSet(false, true)) return;
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                if (Linux.installed(app)) {
                    String out = Linux.exec(app, "timeout 22 /root/.local/bin/agy -p /usage --print-timeout 15s </dev/null 2>/dev/null", 28);
                    parseAgyOutput(app, out);
                }
            } catch (Exception ignored) {
            } finally {
                agyRefreshing.set(false);
                java.util.List<Runnable> runNow;
                synchronized (agyCallbacks) {
                    runNow = new java.util.ArrayList<>(agyCallbacks);
                    agyCallbacks.clear();
                }
                if (!runNow.isEmpty()) {
                    new Handler(Looper.getMainLooper()).post(() -> {
                        for (Runnable r : runNow) r.run();
                    });
                }
            }
        }, "agy-usage").start();
    }

    /** Compact remaining-quota badge for the floating Pad input bar, e.g. "G 79%/92% · C 56%/78%". */
    static String padBadge(Context c, String agent) {
        if (!reports(agent)) return null;
        SharedPreferences p = sp(c, agent);
        if (!p.contains("at") || !emailMatches(p, agent)) {
            return "agy".equals(agent) ? "额度 ↻" : null;
        }
        if ("agy".equals(agent)) {
            int g5 = p.getInt("gemini_5h", -1), gw = p.getInt("gemini_week", -1);
            int c5 = p.getInt("claude_5h", -1), cw = p.getInt("claude_week", -1);
            StringBuilder sb = new StringBuilder();
            if (g5 >= 0 || gw >= 0) {
                sb.append("G ");
                sb.append(g5 >= 0 ? g5 + "%" : "-").append("/").append(gw >= 0 ? gw + "%" : "-");
            }
            if (c5 >= 0 || cw >= 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append("C ");
                sb.append(c5 >= 0 ? c5 + "%" : "-").append("/").append(cw >= 0 ? cw + "%" : "-");
            }
            return sb.length() > 0 ? sb.toString() : "额度 ↻";
        }
        StringBuilder sb = new StringBuilder();
        long now = System.currentTimeMillis();
        if (p.contains(FIVE)) {
            long r5 = p.getLong(FIVE + "_reset", 0);
            int rem5 = (r5 > 0 && r5 < now) ? 100 : Math.max(0, 100 - p.getInt(FIVE, 0));
            sb.append("5h ").append(rem5).append("%");
        }
        if (p.contains(WEEK)) {
            long rw = p.getLong(WEEK + "_reset", 0);
            int remW = (rw > 0 && rw < now) ? 100 : Math.max(0, 100 - p.getInt(WEEK, 0));
            if (sb.length() > 0) sb.append(" · ");
            sb.append("周 ").append(remW).append("%");
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    /** Detailed multi-line quota + exact reset times when the user taps the quota pill. */
    static String detailText(Context c, String agent) {
        if (!reports(agent)) return null;
        SharedPreferences p = sp(c, agent);
        if (!p.contains("at") || !emailMatches(p, agent)) return "正在获取最新额度…";
        if ("agy".equals(agent)) {
            int g5 = p.getInt("gemini_5h", -1), gw = p.getInt("gemini_week", -1);
            int c5 = p.getInt("claude_5h", -1), cw = p.getInt("claude_week", -1);
            long g5r = p.getLong("gemini_5h_reset", 0), gwr = p.getLong("gemini_week_reset", 0);
            long c5r = p.getLong("claude_5h_reset", 0), cwr = p.getLong("claude_week_reset", 0);
            StringBuilder sb = new StringBuilder();
            if (g5 >= 0 || gw >= 0) {
                sb.append("Gemini  5h: ").append(g5 >= 0 ? g5 + "%" : "-");
                if (g5r > 0) sb.append(" (").append(when(c, g5r)).append("重置)");
                sb.append(" · 周: ").append(gw >= 0 ? gw + "%" : "-");
                if (gwr > 0) sb.append(" (").append(when(c, gwr)).append(")");
            }
            if (c5 >= 0 || cw >= 0) {
                if (sb.length() > 0) sb.append("\n");
                sb.append("Claude  5h: ").append(c5 >= 0 ? c5 + "%" : "-");
                if (c5r > 0) sb.append(" (").append(when(c, c5r)).append("重置)");
                sb.append(" · 周: ").append(cw >= 0 ? cw + "%" : "-");
                if (cwr > 0) sb.append(" (").append(when(c, cwr)).append(")");
            }
            return sb.length() > 0 ? sb.toString() : "正在刷新额度…";
        }
        String l = line(c, agent);
        return l != null ? l : "暂无额度记录";
    }

    /** Structured quota rows for visual progress-bar panel: [group, windowLabel, remainingPctStr, resetTimeText]. */
    static java.util.List<String[]> bars(Context c, String agent) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        if (!reports(agent)) return out;
        SharedPreferences p = sp(c, agent);
        if (!p.contains("at") || !emailMatches(p, agent)) return out;
        if ("agy".equals(agent)) {
            addBar(c, out, "Gemini 模型", "5 小时剩余", p.getInt("gemini_5h", -1), p.getLong("gemini_5h_reset", 0));
            addBar(c, out, "Gemini 模型", "一周剩余", p.getInt("gemini_week", -1), p.getLong("gemini_week_reset", 0));
            addBar(c, out, "Claude / GPT", "5 小时剩余", p.getInt("claude_5h", -1), p.getLong("claude_5h_reset", 0));
            addBar(c, out, "Claude / GPT", "一周剩余", p.getInt("claude_week", -1), p.getLong("claude_week_reset", 0));
            return out;
        }
        String plan = p.getString("plan_type", "");
        String grp = "claude".equals(agent) ? "Claude 套餐"
                : ("codex".equals(agent) && !plan.isEmpty() ? ("Codex · " + Character.toUpperCase(plan.charAt(0)) + plan.substring(1)) : "Codex 套餐");
        long now = System.currentTimeMillis();
        if (p.contains(FIVE)) {
            long r5 = p.getLong(FIVE + "_reset", 0);
            if (r5 > 0 && r5 < now) {
                out.add(new String[]{grp, "5 小时剩余", "100", c.getString(R.string.quota_window_reset_full)});
            } else {
                addBar(c, out, grp, "5 小时剩余", Math.max(0, 100 - p.getInt(FIVE, 0)), r5);
            }
        }
        if (p.contains(WEEK)) {
            long rw = p.getLong(WEEK + "_reset", 0);
            if (rw > 0 && rw < now) {
                out.add(new String[]{grp, "一周剩余", "100", c.getString(R.string.quota_window_reset_full)});
            } else {
                addBar(c, out, grp, "一周剩余", Math.max(0, 100 - p.getInt(WEEK, 0)), rw);
            }
        }
        return out;
    }

    private static void addBar(Context c, java.util.List<String[]> out, String group, String label, int rem, long resetMs) {
        if (rem < 0) return;
        String reset = resetMs >= 946_684_800_000L ? when(c, resetMs) + " 重置" : (rem == 100 ? "满额" : "");
        out.add(new String[]{group, label, String.valueOf(rem), reset});
    }

    /** "5-hour 62% · resets 16:40 / weekly 30% · resets Fri 09:00" for the signed-in account, or null when not known. */
    static String line(Context c, String agent) {
        return text(c, agent, false);
    }

    /** "5h 62% · week 30%", for under a chat's title, or null when not known. */
    static String shortLine(Context c, String agent) {
        return text(c, agent, true);
    }

    /** The higher of the two windows' use (percent), or -1 when not known. */
    static int peak(Context c, String agent) {
        if (!reports(agent)) return -1;
        SharedPreferences p = sp(c, agent);
        if (!p.contains("at") || !emailMatches(p, agent)) return -1;
        int max = -1;
        for (String w : new String[]{FIVE, WEEK}) {
            if (p.contains(w) && p.getLong(w + "_reset", 0) >= System.currentTimeMillis()) max = Math.max(max, p.getInt(w, 0));
        }
        return max;
    }

    /** Tightest (minimum) remaining quota percentage (0..100) across active windows for agent, or -1 if unknown. */
    static int tightestRemaining(Context c, String agent) {
        if (c == null || !reports(agent)) return -1;
        SharedPreferences p = sp(c, agent);
        if (!p.contains("at") || !emailMatches(p, agent)) return -1;
        if ("agy".equals(agent)) {
            int min = 101;
            for (String k : new String[]{"gemini_5h", "gemini_week", "claude_5h", "claude_week"}) {
                int v = p.getInt(k, -1);
                if (v >= 0) min = Math.min(min, Math.max(0, Math.min(100, v)));
            }
            return min <= 100 ? min : -1;
        }
        long now = System.currentTimeMillis();
        int min = 101;
        for (String w : new String[]{FIVE, WEEK}) {
            if (!p.contains(w)) continue;
            long reset = p.getLong(w + "_reset", 0);
            int rem = (reset > 0 && reset < now) ? 100 : Math.max(0, Math.min(100, 100 - p.getInt(w, 0)));
            min = Math.min(min, rem);
        }
        return min <= 100 ? min : -1;
    }

    /** Best available remaining quota percentage across preferredBackend then agy/codex/claude, or -1. */
    static int bestRemaining(Context c, String preferredBackend) {
        int r = tightestRemaining(c, preferredBackend);
        if (r >= 0) return r;
        for (String a : new String[]{"agy", "codex", "claude"}) {
            r = tightestRemaining(c, a);
            if (r >= 0) return r;
        }
        return -1;
    }

    private static String text(Context c, String agent, boolean brief) {
        if (!reports(agent)) return null;
        SharedPreferences p = sp(c, agent);
        if (!p.contains("at") || !emailMatches(p, agent)) return null;
        if ("agy".equals(agent) && brief) {
            String b = padBadge(c, agent);
            if (b != null && !"额度 ↻".equals(b)) return b;
        }
        StringBuilder b = new StringBuilder();
        for (String w : new String[]{FIVE, WEEK}) {
            long reset = p.getLong(w + "_reset", 0);
            if (!p.contains(w) || reset < System.currentTimeMillis()) continue; // a window that ended says nothing now
            if (b.length() > 0) b.append(brief ? " · " : " / ");
            boolean five = FIVE.equals(w);
            b.append(brief ? c.getString(five ? R.string.usage_five_short : R.string.usage_week_short, p.getInt(w, 0))
                    : c.getString(five ? R.string.usage_five : R.string.usage_week, p.getInt(w, 0), when(c, reset)));
        }
        return b.length() == 0 ? null : b.toString();
    }

    /** The reset time in the phone's format: the time today, otherwise with the weekday. */
    private static String when(Context c, long t) {
        int flags = DateUtils.FORMAT_SHOW_TIME;
        if (!DateUtils.isToday(t)) flags |= DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_WEEKDAY;
        return DateUtils.formatDateTime(c, t, flags);
    }
}
