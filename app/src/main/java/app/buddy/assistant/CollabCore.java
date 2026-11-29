package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java core for multi-model collaboration (zero Android/org.json dependencies so host JVM tests run directly).
 */
final class CollabCore {
    static final String MODE_BRAIN_HAND = "brain_hand";
    static final String MODE_ROUNDTABLE = "roundtable";
    static final String MODE_AUTO = "auto";

    static final String ROLE_BRAIN = "brain";
    static final String ROLE_HAND = "hand";
    static final String ROLE_REVIEWER = "reviewer";

    static final int MAX_LOG_ENTRIES = 60;
    static final int MAX_ENTRY_CHARS = 4000;

    private CollabCore() {
    }

    static class RoleSpec {
        String role;
        String agent;
        String model;
        String effort;
        String specialty;

        RoleSpec(String role, String agent, String model, String effort, String specialty) {
            this.role = role == null ? "" : role;
            this.agent = agent == null ? "" : agent;
            this.model = model == null ? "" : model;
            this.effort = effort == null ? "" : effort;
            this.specialty = specialty == null ? "" : specialty;
        }
    }

    static class Config {
        final Set<String> allowedAgents = new LinkedHashSet<>();
        final Map<String, RoleSpec> roles = new LinkedHashMap<>();
    }

    static class Entry {
        final long ts;
        final String fromAgent;
        final String fromModel;
        final String fromRole;
        final String toRole;
        final int round;
        final String text;

        Entry(long ts, String fromAgent, String fromModel, String fromRole, String toRole, int round, String text) {
            this.ts = ts;
            this.fromAgent = fromAgent == null ? "" : fromAgent;
            this.fromModel = fromModel == null ? "" : fromModel;
            this.fromRole = fromRole == null ? "" : fromRole;
            this.toRole = toRole == null ? "" : toRole;
            this.round = round;
            String t = text == null ? "" : text;
            this.text = t.length() > MAX_ENTRY_CHARS ? t.substring(0, MAX_ENTRY_CHARS) + "\n…(truncated)" : t;
        }
    }

    static int clampRounds(int r) {
        return Math.max(1, Math.min(5, r));
    }

    static String normalizeMode(String m) {
        if (MODE_ROUNDTABLE.equals(m) || MODE_AUTO.equals(m) || MODE_BRAIN_HAND.equals(m)) return m;
        return MODE_BRAIN_HAND;
    }

    static String defaultSpecialty(String role) {
        if (ROLE_HAND.equals(role)) {
            return "Writing & editing code, scripts, debugging, shell commands, and verification tests";
        }
        if (ROLE_REVIEWER.equals(role)) {
            return "Code review, bug hunting, verifying derivations, and challenging assumptions";
        }
        return "Architecture, planning, math/reasoning, multimodal analysis, and synthesis";
    }

    /** Smart default role mapping given signed-in agents (prefers agy=Brain/Reviewer, codex=Hand). */
    static Config defaultConfig(List<String> signedInAgents) {
        Config c = new Config();
        List<String> pool = new ArrayList<>();
        if (signedInAgents != null) {
            for (String a : signedInAgents) {
                if (a != null && !a.isEmpty() && !pool.contains(a)) pool.add(a);
            }
        }
        if (pool.isEmpty()) {
            pool.add("agy");
            pool.add("codex");
        }
        c.allowedAgents.addAll(pool);

        String brain = pool.contains("agy") ? "agy"
                : (pool.contains("claude") ? "claude" : pool.get(0));
        String hand = pool.contains("codex") ? "codex"
                : (pool.contains("claude") && !brain.equals("claude") ? "claude"
                : (pool.size() > 1 ? firstOther(pool, brain) : brain));
        String reviewer = !brain.equals(hand) ? brain
                : (pool.size() > 1 ? firstOther(pool, hand) : hand);

        c.roles.put(ROLE_BRAIN, new RoleSpec(ROLE_BRAIN, brain, "", "", defaultSpecialty(ROLE_BRAIN)));
        c.roles.put(ROLE_HAND, new RoleSpec(ROLE_HAND, hand, "", "", defaultSpecialty(ROLE_HAND)));
        c.roles.put(ROLE_REVIEWER, new RoleSpec(ROLE_REVIEWER, reviewer, "", "", defaultSpecialty(ROLE_REVIEWER)));
        return c;
    }

    private static String firstOther(List<String> pool, String exclude) {
        for (String a : pool) if (!a.equals(exclude)) return a;
        return pool.get(0);
    }

    static String formatBoard(List<? extends Entry> log, int maxEntries, int maxChars) {
        if (log == null || log.isEmpty()) return "";
        List<? extends Entry> snap;
        synchronized (log) {
            int start = Math.max(0, log.size() - Math.max(1, maxEntries));
            snap = new ArrayList<>(log.subList(start, log.size()));
        }
        StringBuilder sb = new StringBuilder();
        for (Entry e : snap) {
            StringBuilder line = new StringBuilder();
            line.append('[');
            if (!e.fromRole.isEmpty()) line.append(roleTag(e.fromRole)).append(' ');
            line.append(agentLabel(e.fromAgent));
            if (!e.fromModel.isEmpty()) line.append(" (").append(e.fromModel).append(')');
            if (e.round > 0) line.append(" #R").append(e.round);
            if (!e.toRole.isEmpty()) line.append(" -> ").append(roleTag(e.toRole));
            line.append("]:\n").append(e.text).append("\n\n");
            if (maxChars > 0 && sb.length() + line.length() > maxChars) {
                if (sb.length() == 0) {
                    int keep = Math.max(200, maxChars - 32);
                    sb.append(line.substring(0, Math.min(line.length(), keep))).append("\n…(truncated)");
                }
                break;
            }
            sb.append(line);
        }
        return sb.toString().trim();
    }

    static String roleTag(String role) {
        if (ROLE_BRAIN.equals(role)) return "Brain";
        if (ROLE_HAND.equals(role)) return "Hand";
        if (ROLE_REVIEWER.equals(role)) return "Reviewer";
        if ("coordinator".equals(role)) return "Coordinator";
        if ("topic".equals(role)) return "Topic";
        return role == null || role.isEmpty() ? "Teammate" : role;
    }

    static String agentLabel(String agent) {
        if ("agy".equals(agent)) return "Antigravity";
        if ("codex".equals(agent)) return "Codex";
        if ("claude".equals(agent)) return "Claude Code";
        if ("opencode".equals(agent)) return "OpenCode";
        if ("grok".equals(agent)) return "Grok";
        if ("copilot".equals(agent)) return "Copilot";
        if ("pi".equals(agent)) return "Pi";
        return agent == null || agent.isEmpty() ? "Agent" : agent;
    }

    static String roleEmoji(String role) {
        if (ROLE_BRAIN.equals(role)) return "🧠";
        if (ROLE_HAND.equals(role)) return "🛠️";
        if (ROLE_REVIEWER.equals(role)) return "🔍";
        if ("coordinator".equals(role)) return "📋";
        return "🤖";
    }

    static String buildCoordinatorPrompt(String mode, Config cfg, List<String> signedInAgents,
                                         int maxRounds, boolean discussOn, boolean writeProject,
                                         boolean devOn, String activeAgent) {
        String m = normalizeMode(mode);
        StringBuilder sb = new StringBuilder();
        sb.append("[TEAM_COLLAB]\n");
        sb.append("Multi-model collaboration is ON for this chat (mode: ").append(m)
                .append(", you are currently running as ").append(agentLabel(activeAgent)).append(").\n");
        sb.append("Team roles & specialties:\n");
        Set<String> avail = new LinkedHashSet<>();
        if (signedInAgents != null) avail.addAll(signedInAgents);
        for (String role : Arrays.asList(ROLE_BRAIN, ROLE_HAND, ROLE_REVIEWER)) {
            RoleSpec rs = cfg == null ? null : cfg.roles.get(role);
            if (rs == null) continue;
            boolean ok = avail.contains(rs.agent) && cfg.allowedAgents.contains(rs.agent);
            sb.append("- ").append(role).append(": agent=").append(rs.agent)
                    .append(" (").append(agentLabel(rs.agent)).append(')')
                    .append(rs.model.isEmpty() ? "" : ", model=" + rs.model)
                    .append(rs.effort.isEmpty() ? "" : ", effort=" + rs.effort)
                    .append(ok ? "" : " [unavailable/disabled]")
                    .append(" — ").append(rs.specialty.isEmpty() ? defaultSpecialty(role) : rs.specialty)
                    .append('\n');
        }
        sb.append("Enabled teammate agents: ");
        List<String> enabled = new ArrayList<>();
        if (cfg != null) {
            for (String a : cfg.allowedAgents) if (avail.contains(a)) enabled.add(a);
        }
        sb.append(enabled.isEmpty() ? "(none)" : joinComma(enabled)).append(".\n");
        sb.append("Tools:\n");
        sb.append("- team_ask(role?, agent?, task, name?, continue_session?, share_board?): Delegate a task or follow-up to a teammate (keeps their conversation memory across turns when continue_session=true).\n");
        if (discussOn) {
            sb.append("- team_discuss(topic, context?, participants?, rounds?): Have multiple models discuss and critique each other across up to ")
                    .append(clampRounds(maxRounds)).append(" round(s) on the shared board.\n");
        } else {
            sb.append("- Note: team_discuss is disabled in Settings; coordinate teammates via team_ask.\n");
        }
        if (devOn) {
            sb.append("- File workspace for Hand: ")
                    .append(writeProject ? "Hand may edit files directly inside the chat's project folder."
                            : "Teammates work in isolated sub-agent folders and report proposals/diffs back for you to review and apply.")
                    .append('\n');
        }
        sb.append("Workflow rules:\n");
        if (MODE_BRAIN_HAND.equals(m)) {
            sb.append("- Mode brain_hand: For non-trivial tasks, plan the architecture/steps first, send implementation/debugging to `hand` via team_ask, inspect the result (and optionally ask `reviewer` or follow up with `hand` to fix issues), then synthesize the final answer.\n");
        } else if (MODE_ROUNDTABLE.equals(m)) {
            sb.append("- Mode roundtable: For substantive problems, call team_discuss")
                    .append(discussOn ? "" : " (or team_ask each teammate)")
                    .append(" so participating models independently analyze and critique each other's reasoning, then synthesize consensus, key disagreements, and your recommended solution.\n");
        } else {
            sb.append("- Mode auto: Choose freely whether to invoke `hand`, `reviewer`, `brain`, or team_discuss based on the task.\n");
        }
        sb.append("- Guardrail: For simple greetings or trivial one-line questions, answer directly without calling teammates.");
        return sb.toString();
    }

    static String joinComma(List<String> items) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) b.append(", ");
            b.append(items.get(i));
        }
        return b.toString();
    }
}
