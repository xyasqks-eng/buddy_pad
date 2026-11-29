package app.buddy.assistant;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Android/JSON bridge for multi-model collaboration ("多模型协同"), delegating pure-Java core logic to CollabCore.
 */
final class Collab {
    static final String MODE_BRAIN_HAND = CollabCore.MODE_BRAIN_HAND;
    static final String MODE_ROUNDTABLE = CollabCore.MODE_ROUNDTABLE;
    static final String MODE_AUTO = CollabCore.MODE_AUTO;

    static final String ROLE_BRAIN = CollabCore.ROLE_BRAIN;
    static final String ROLE_HAND = CollabCore.ROLE_HAND;
    static final String ROLE_REVIEWER = CollabCore.ROLE_REVIEWER;
    static final String ROLE_FAST = CollabCore.ROLE_FAST;

    static final String TIER_FAST = CollabCore.TIER_FAST;
    static final String TIER_STANDARD = CollabCore.TIER_STANDARD;
    static final String TIER_DEEP = CollabCore.TIER_DEEP;

    static final int MAX_LOG_ENTRIES = CollabCore.MAX_LOG_ENTRIES;
    static final int MAX_ENTRY_CHARS = CollabCore.MAX_ENTRY_CHARS;

    private Collab() {
    }

    static final class RoleSpec extends CollabCore.RoleSpec {
        RoleSpec(String role, String agent, String model, String effort, String specialty) {
            super(role, agent, model, effort, specialty);
        }

        RoleSpec copy() {
            return new RoleSpec(role, agent, model, effort, specialty);
        }

        JSONObject toJson() throws org.json.JSONException {
            return new JSONObject()
                    .put("role", role)
                    .put("agent", agent)
                    .put("model", model)
                    .put("effort", effort)
                    .put("specialty", specialty);
        }

        static RoleSpec fromJson(String roleKey, JSONObject o) {
            if (o == null) return null;
            String r = o.optString("role", roleKey);
            if (r == null || r.isEmpty()) r = roleKey;
            return new RoleSpec(
                    r,
                    o.optString("agent", ""),
                    o.optString("model", ""),
                    o.optString("effort", ""),
                    o.optString("specialty", "")
            );
        }
    }

    static final class Config {
        final Set<String> allowedAgents = new LinkedHashSet<>();
        final Map<String, RoleSpec> roles = new LinkedHashMap<>();
        final Map<String, RoleSpec> tiers = new LinkedHashMap<>();

        CollabCore.Config toCore() {
            CollabCore.Config c = new CollabCore.Config();
            c.allowedAgents.addAll(allowedAgents);
            c.roles.putAll(roles);
            c.tiers.putAll(tiers);
            return c;
        }

        static Config fromCore(CollabCore.Config core) {
            Config c = new Config();
            c.allowedAgents.addAll(core.allowedAgents);
            for (Map.Entry<String, CollabCore.RoleSpec> e : core.roles.entrySet()) {
                CollabCore.RoleSpec rs = e.getValue();
                if (rs != null) c.roles.put(e.getKey(), new RoleSpec(rs.role, rs.agent, rs.model, rs.effort, rs.specialty));
            }
            for (Map.Entry<String, CollabCore.RoleSpec> e : core.tiers.entrySet()) {
                CollabCore.RoleSpec rs = e.getValue();
                if (rs != null) c.tiers.put(e.getKey(), new RoleSpec(rs.role, rs.agent, rs.model, rs.effort, rs.specialty));
            }
            return c;
        }

        JSONObject toJson() throws org.json.JSONException {
            JSONObject r = new JSONObject();
            for (Map.Entry<String, RoleSpec> e : roles.entrySet()) {
                if (e.getValue() != null) r.put(e.getKey(), e.getValue().toJson());
            }
            JSONObject t = new JSONObject();
            for (Map.Entry<String, RoleSpec> e : tiers.entrySet()) {
                if (e.getValue() != null) t.put(e.getKey(), e.getValue().toJson());
            }
            return new JSONObject()
                    .put("allowed", new JSONArray(allowedAgents))
                    .put("roles", r)
                    .put("tiers", t);
        }

        static Config fromJson(String json, List<String> fallbackAgents) {
            Config def = defaultConfig(fallbackAgents);
            if (json == null || json.trim().isEmpty()) return def;
            try {
                JSONObject o = new JSONObject(json);
                Config c = new Config();
                if (o.has("allowed")) {
                    JSONArray arr = o.optJSONArray("allowed");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            String a = arr.optString(i, "").trim();
                            if (!a.isEmpty()) c.allowedAgents.add(a);
                        }
                    }
                } else {
                    c.allowedAgents.addAll(def.allowedAgents);
                }
                JSONObject r = o.optJSONObject("roles");
                for (String key : Arrays.asList(ROLE_BRAIN, ROLE_HAND, ROLE_REVIEWER, ROLE_FAST)) {
                    RoleSpec parsed = r == null ? null : RoleSpec.fromJson(key, r.optJSONObject(key));
                    RoleSpec base = def.roles.get(key);
                    if (parsed == null) {
                        if (base != null) c.roles.put(key, base.copy());
                    } else {
                        if (parsed.agent.isEmpty() && base != null) parsed.agent = base.agent;
                        if (parsed.specialty.isEmpty() && base != null) parsed.specialty = base.specialty;
                        c.roles.put(key, parsed);
                    }
                }
                JSONObject t = o.optJSONObject("tiers");
                for (String key : Arrays.asList(TIER_FAST, TIER_STANDARD, TIER_DEEP)) {
                    RoleSpec parsed = t == null ? null : RoleSpec.fromJson(key, t.optJSONObject(key));
                    RoleSpec base = def.tiers.get(key);
                    if (parsed == null) {
                        if (base != null) c.tiers.put(key, base.copy());
                    } else {
                        if (parsed.agent.isEmpty() && base != null) parsed.agent = base.agent;
                        if (parsed.specialty.isEmpty() && base != null) parsed.specialty = base.specialty;
                        c.tiers.put(key, parsed);
                    }
                }
                return c;
            } catch (Exception e) {
                return def;
            }
        }
    }

    static final class Entry extends CollabCore.Entry {
        Entry(long ts, String fromAgent, String fromModel, String fromRole, String toRole, int round, String text) {
            super(ts, fromAgent, fromModel, fromRole, toRole, round, text);
        }

        JSONObject toJson() throws org.json.JSONException {
            return new JSONObject()
                    .put("ts", ts)
                    .put("fa", fromAgent)
                    .put("fm", fromModel)
                    .put("fr", fromRole)
                    .put("tr", toRole)
                    .put("rd", round)
                    .put("tx", text);
        }

        static Entry fromJson(JSONObject o) {
            if (o == null) return null;
            return new Entry(
                    o.optLong("ts", 0),
                    o.optString("fa", ""),
                    o.optString("fm", ""),
                    o.optString("fr", ""),
                    o.optString("tr", ""),
                    o.optInt("rd", 0),
                    o.optString("tx", "")
            );
        }
    }

    static int clampRounds(int r) {
        return CollabCore.clampRounds(r);
    }

    static String normalizeMode(String m) {
        return CollabCore.normalizeMode(m);
    }

    static String defaultSpecialty(String role) {
        return CollabCore.defaultSpecialty(role);
    }

    static String defaultTierSpecialty(String tier) {
        return CollabCore.defaultTierSpecialty(tier);
    }

    static Config defaultConfig(List<String> signedInAgents) {
        return Config.fromCore(CollabCore.defaultConfig(signedInAgents));
    }

    static void appendLog(Sessions.Session ses, Entry e) {
        if (ses == null || e == null) return;
        synchronized (ses.collabLog) {
            ses.collabLog.add(e);
            while (ses.collabLog.size() > MAX_LOG_ENTRIES) ses.collabLog.remove(0);
        }
    }

    static String formatBoard(List<? extends CollabCore.Entry> log, int maxEntries, int maxChars) {
        return CollabCore.formatBoard(log, maxEntries, maxChars);
    }

    static String roleTag(String role) {
        return CollabCore.roleTag(role);
    }

    static String agentLabel(String agent) {
        return CollabCore.agentLabel(agent);
    }

    static String roleEmoji(String role) {
        return CollabCore.roleEmoji(role);
    }

    static String tierEmoji(String tier) {
        return CollabCore.tierEmoji(tier);
    }

    static boolean activeFor(Context c, Sessions.Session ses) {
        return c != null && ses != null && ses.parent.isEmpty() && !ses.sideChat
                && Prefs.collabEnabled(c) && ses.collab;
    }

    static String effectiveMode(Context c, Sessions.Session ses) {
        if (ses != null && ses.collabMode != null && !ses.collabMode.isEmpty()) {
            return normalizeMode(ses.collabMode);
        }
        return Prefs.collabMode(c);
    }

    static List<String> signedInAgents(Context c) {
        List<String> out = new ArrayList<>();
        for (Account a : Account.ALL) {
            if (SetupState.signedIn(c, a.agent)) out.add(a.agent);
        }
        return out;
    }

    static Config loadConfig(Context c) {
        return Config.fromJson(Prefs.collabConfigJson(c), signedInAgents(c));
    }

    static void saveConfig(Context c, Config cfg) {
        if (cfg == null) return;
        try {
            Prefs.setCollabConfigJson(c, cfg.toJson().toString());
        } catch (Exception ignored) {
        }
    }

    static void resetConfig(Context c) {
        saveConfig(c, defaultConfig(signedInAgents(c)));
    }

    static String buildCoordinatorPrompt(Context c, Sessions.Session ses) {
        return CollabCore.buildCoordinatorPrompt(
                effectiveMode(c, ses),
                loadConfig(c).toCore(),
                signedInAgents(c),
                Prefs.collabMaxRounds(c),
                Prefs.collabDiscuss(c),
                Prefs.collabWriteProject(c),
                ses != null && ses.dev,
                ses == null ? "" : ses.backend,
                Prefs.collabTierRouting(c),
                Prefs.collabAutoReview(c)
        );
    }

    static RoleSpec resolveTarget(Context c, String roleIn, String agentIn, String modelIn, String effortIn, String[] errorOut) {
        return resolveTarget(c, roleIn, agentIn, modelIn, effortIn, "", errorOut);
    }

    static RoleSpec resolveTarget(Context c, String roleIn, String agentIn, String modelIn, String effortIn,
                                  String tierIn, String[] errorOut) {
        Config cfg = loadConfig(c);
        List<String> ready = signedInAgents(c);
        String role = roleIn == null ? "" : roleIn.trim().toLowerCase(java.util.Locale.ROOT);
        String tier = tierIn == null ? "" : tierIn.trim().toLowerCase(java.util.Locale.ROOT);
        RoleSpec roleBase = role.isEmpty() ? null : cfg.roles.get(role);
        RoleSpec tierBase = (!tier.isEmpty() && Prefs.collabTierRouting(c)) ? cfg.tiers.get(tier) : null;
        RoleSpec base = tierBase != null ? tierBase : roleBase;

        String agent = agentIn == null ? "" : agentIn.trim().toLowerCase(java.util.Locale.ROOT);
        if (agent.isEmpty() && base != null) agent = base.agent;
        if (agent.isEmpty()) {
            for (String a : cfg.allowedAgents) {
                if (ready.contains(a)) {
                    agent = a;
                    break;
                }
            }
        }
        if (agent.isEmpty() || !Account.known(agent)) {
            if (errorOut != null) errorOut[0] = "Unknown or missing target agent/role. Available agents: "
                    + CollabCore.joinComma(enabledAgents(cfg, ready));
            return null;
        }
        if (!cfg.allowedAgents.contains(agent)) {
            if (errorOut != null) errorOut[0] = agentLabel(agent)
                    + " is disabled in Multi-Model Collaboration settings. Enabled: "
                    + CollabCore.joinComma(enabledAgents(cfg, ready));
            return null;
        }
        if (!ready.contains(agent)) {
            if (errorOut != null) errorOut[0] = agentLabel(agent)
                    + " is not signed in. Enabled & ready: "
                    + CollabCore.joinComma(enabledAgents(cfg, ready));
            return null;
        }
        String model = modelIn != null && !modelIn.trim().isEmpty() ? modelIn.trim()
                : (base != null && agent.equals(base.agent) ? base.model : "");
        String effort = effortIn != null && !effortIn.trim().isEmpty() ? effortIn.trim()
                : (base != null && agent.equals(base.agent) ? base.effort : "");
        if (model.isEmpty()) model = Models.agentDefault(agent);
        if (effort.isEmpty()) effort = Models.agentDefaultEffort(agent);
        String resolvedRole = !role.isEmpty() ? role : inferRole(cfg, agent);
        String specText = roleBase != null ? roleBase.specialty
                : (base != null ? base.specialty : defaultSpecialty(resolvedRole));
        return new RoleSpec(resolvedRole, agent, model, effort, specText);
    }

    private static String inferRole(Config cfg, String agent) {
        for (String role : Arrays.asList(ROLE_BRAIN, ROLE_HAND, ROLE_REVIEWER, ROLE_FAST)) {
            RoleSpec rs = cfg.roles.get(role);
            if (rs != null && agent.equals(rs.agent)) return role;
        }
        return "";
    }

    static List<String> enabledAgents(Config cfg, List<String> ready) {
        List<String> out = new ArrayList<>();
        for (String a : cfg.allowedAgents) if (ready.contains(a)) out.add(a);
        return out;
    }

    static List<RoleSpec> roundtableParticipants(Context c, JSONArray requested, String[] errorOut) {
        Config cfg = loadConfig(c);
        List<String> ready = signedInAgents(c);
        List<RoleSpec> out = new ArrayList<>();
        Set<String> seenAgents = new LinkedHashSet<>();

        if (requested != null && requested.length() > 0) {
            for (int i = 0; i < requested.length(); i++) {
                String tok = requested.optString(i, "").trim().toLowerCase(java.util.Locale.ROOT);
                if (tok.isEmpty()) continue;
                String[] err = {null};
                RoleSpec spec;
                if (ROLE_BRAIN.equals(tok) || ROLE_HAND.equals(tok) || ROLE_REVIEWER.equals(tok) || ROLE_FAST.equals(tok)) {
                    spec = resolveTarget(c, tok, "", "", "", "", err);
                } else {
                    spec = resolveTarget(c, "", tok, "", "", "", err);
                }
                if (spec != null && seenAgents.add(spec.agent)) {
                    out.add(spec);
                }
            }
        }

        if (out.isEmpty()) {
            for (String role : Arrays.asList(ROLE_BRAIN, ROLE_HAND, ROLE_REVIEWER, ROLE_FAST)) {
                RoleSpec rs = cfg.roles.get(role);
                if (rs != null && cfg.allowedAgents.contains(rs.agent) && ready.contains(rs.agent)
                        && seenAgents.add(rs.agent)) {
                    String[] err = {null};
                    RoleSpec resolved = resolveTarget(c, role, "", "", "", "", err);
                    if (resolved != null) out.add(resolved);
                }
            }
            for (String a : enabledAgents(cfg, ready)) {
                if (seenAgents.add(a)) {
                    String[] err = {null};
                    RoleSpec resolved = resolveTarget(c, "", a, "", "", "", err);
                    if (resolved != null) out.add(resolved);
                }
            }
        }

        if (out.size() < 2) {
            if (errorOut != null) {
                errorOut[0] = "Multi-model discussion needs at least 2 enabled & signed-in agents (currently ready: "
                        + CollabCore.joinComma(enabledAgents(cfg, ready))
                        + "). Enable another agent in Settings → Multi-Model Collaboration or use team_ask.";
            }
            return Collections.emptyList();
        }
        return out;
    }

    static String modeLabel(Context c, String mode) {
        String m = normalizeMode(mode);
        if (MODE_ROUNDTABLE.equals(m)) return c.getString(R.string.collab_mode_roundtable_short);
        if (MODE_AUTO.equals(m)) return c.getString(R.string.collab_mode_auto_short);
        return c.getString(R.string.collab_mode_brain_hand_short);
    }
}
