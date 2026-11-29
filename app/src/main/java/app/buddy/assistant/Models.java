package app.buddy.assistant;

/** Models offered per agent. "" means the agent's own default. */
final class Models {
    /**
     * Each agent's own models as the agent itself reported them (the helper's ping): rows {id, name, effort levels
     * ("low,high", "" when it has none or didn't say)}, "" (its default) first. Nothing is built in: a model that
     * comes out tomorrow shows up as soon as the agent knows it.
     */
    private static final java.util.Map<String, String[][]> live = new java.util.concurrent.ConcurrentHashMap<>();
    private static final String[][] NONE = {{"", "Default", ""}};
    /** The model Claude Code's own default is right now (an id), "" until it has said. */
    private static volatile String claudeDefault = "";

    private Models() {
    }

    private static long refreshedAt;

    /** Re-reads the agents' model lists (new free OpenCode models appear often) when the picker opens, at most every
     *  10 minutes; the helper's answer updates the lists. The services' lists too. */
    static void refresh(android.content.Context c) {
        refresh(c, null);
    }

    /** changed: a service's list came back different (see Providers.refresh). */
    static void refresh(android.content.Context c, Runnable changed) {
        Providers.refresh(c, changed);
        long now = System.currentTimeMillis();
        if (now - refreshedAt < 600_000 || !Linux.installed(c)) return;
        refreshedAt = now;
        try {
            Helper.run(c, "ping");
        } catch (Exception ignored) {
        }
    }

    private static String key(String backend) {
        return "codex".equals(backend) || "opencode".equals(backend) || "agy".equals(backend) || "grok".equals(backend)
                || "copilot".equals(backend) || "pi".equals(backend) ? backend : "claude";
    }

    /** The agent's own models (its plan's, or OpenCode's), "" (its default) first; only that until it has reported. */
    static String[][] forBackend(String backend) {
        String[][] l = live.get(key(backend));
        return withDefault(l != null ? l : NONE);
    }

    /** Does the agent's own list have this model? */
    static boolean has(String backend, String id) {
        return row(backend, id) != null;
    }

    /** A real model id of this agent, as an example for the "other" field ("…" until it has reported). */
    static String example(String backend) {
        String[][] l = live.get(key(backend));
        return l != null && l.length > 1 ? l[1][0] : "…";
    }

    /** The row of a model in the agent's list; a dated id ("claude-opus-5-5-20261001") finds its undated row. */
    private static String[] row(String backend, String id) {
        String[][] l = live.get(key(backend));
        if (l == null || id == null || id.isEmpty()) return null;
        for (String[] m : l) if (m[0].equals(id)) return m;
        String[] best = null; // the longest match: "claude-opus-5-5-2026…" is Opus 5.5's, not Opus 5's
        for (String[] m : l)
            if (!m[0].isEmpty() && id.startsWith(m[0] + "-") && (best == null || m[0].length() > best[0].length())) best = m;
        return best;
    }

    /**
     * Everything a model picker offers for this agent: Default, its plan's models (when it's signed in to a plan, or
     * OpenCode's own), then each service saved in Buddy that it can use, under the service's name: rows {id, name}, a heading
     * {null, service name}. Service models are "@service/model".
     */
    static java.util.List<String[]> options(String backend, boolean services) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        String[][] own = forBackend(backend);
        // (Claude Code, Codex and Pi can be there for the services alone: then they have no models of their own)
        boolean plan = !("claude".equals(backend) || "codex".equals(backend) || "pi".equals(backend))
                || SetupState.ownModels(BuddyApp.context(), backend);
        boolean byProvider = "pi".equals(backend) || "opencode".equals(backend);
        java.util.List<Providers.P> svcs = services ? Providers.forAgent(backend) : new java.util.ArrayList<>();
        // the agent's own models under the sign-in they come from, where services' models follow (Pi's and OpenCode's
        // under each of theirs, below)
        String own1 = byProvider || svcs.isEmpty() ? null : signIn(backend);
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (String[] m : own) ids.add(m[0]);
        // Pi's and OpenCode's models are "provider/model": in a group per provider, under its sign-in (Claude, GitHub
        // Copilot…) or OpenCode's free models
        java.util.Map<String, java.util.List<String[]>> groups = new java.util.LinkedHashMap<>();
        for (String[] m : own) {
            if (!m[0].isEmpty() && !plan) continue;
            // a dated copy of a model that's there undated ("…-4-5-20251001" next to "…-4-5") says nothing new
            if (m[0].matches(".*-\\d{8}") && ids.contains(m[0].replaceAll("-\\d{8}$", ""))) continue;
            int slash = byProvider ? m[0].indexOf('/') : -1;
            if (slash > 0) {
                String provider = m[0].substring(0, slash), id = m[0].substring(slash + 1);
                String name = m[1] == null || m[1].isEmpty() || m[1].equals(m[0]) || m[1].equals(id) ? readable(id)
                        : m[1].startsWith(provider + "/") ? m[1].substring(slash + 1) : m[1];
                groups.computeIfAbsent(provider, k -> new java.util.ArrayList<>()).add(new String[]{m[0], name, m.length > 2 ? m[2] : ""});
                continue;
            }
            if (!m[0].isEmpty() && own1 != null) {
                out.add(new String[]{null, BuddyApp.str(R.string.models_pi_group, own1)});
                own1 = null;
            }
            // (an agent that names its models by their ids: a name people read)
            out.add(!m[0].isEmpty() && m[0].equals(m[1]) && m[0].matches("[a-z][a-z0-9.-]+")
                    ? new String[]{m[0], readable(m[0]), m.length > 2 ? m[2] : ""} : m);
        }
        for (java.util.Map.Entry<String, java.util.List<String[]>> g : groups.entrySet()) {
            String provider = g.getKey();
            out.add(new String[]{null, "opencode".equals(provider) ? BuddyApp.str(R.string.models_opencode_free)
                    : BuddyApp.str(R.string.models_pi_group, Account.piName(provider))});
            java.util.List<String[]> l = g.getValue();
            l.sort(Models::newestFirst);
            out.addAll(l);
        }
        if (!services) return out;
        for (Providers.P p : svcs) {
            org.json.JSONArray models = p.offered();
            if (models.length() == 0) continue;
            out.add(new String[]{null, p.name});
            for (int i = 0; i < models.length(); i++) {
                org.json.JSONObject m = models.optJSONObject(i);
                out.add(new String[]{Providers.ref(p, m.optString("id")), m.optString("name")});
            }
        }
        return out;
    }

    /**
     * A model id as people write it: Claude's as the app names them ("Opus 4.5", see pretty), others word by word
     * ("gpt-5.6-luna" → "GPT-5.6 Luna", "claude-haiku-4.5" → "Haiku 4.5").
     */
    static String readable(String id) {
        String p = pretty(id.replaceAll("^(claude-[a-z]+-\\d{1,2})\\.(\\d{1,2})", "$1-$2"));
        if (!p.equals(id.replaceAll("^(claude-[a-z]+-\\d{1,2})\\.(\\d{1,2})", "$1-$2"))) return p;
        String[] t = id.split("-");
        StringBuilder b = new StringBuilder();
        String prev = "";
        for (String w : t) {
            if (w.isEmpty() || w.matches("\\d{8}")) continue; // (a date)
            boolean num = w.matches("\\d+(\\.\\d+)*");
            if (num && prev.matches("\\d+")) b.append('.').append(w);
            else {
                if (b.length() > 0) b.append(num && prev.equalsIgnoreCase("gpt") ? "-" : " ");
                b.append(w.equalsIgnoreCase("gpt") ? "GPT" : w.matches("[a-z]\\d.*") ? w // (o3, o4-mini…)
                        : Character.toUpperCase(w.charAt(0)) + w.substring(1));
            }
            prev = w;
        }
        return b.length() == 0 ? id : b.toString();
    }

    /** Within a family the newest first ("Opus 5.5" before "Opus 4.8"), families by name. */
    private static int newestFirst(String[] a, String[] b) {
        String fa = a[1].replaceAll("[\\s-]*\\d.*$", ""), fb = b[1].replaceAll("[\\s-]*\\d.*$", "");
        int c = fa.compareToIgnoreCase(fb);
        if (c != 0) return c;
        double va = version(a[1]), vb = version(b[1]);
        return va != vb ? Double.compare(vb, va) : a[1].compareToIgnoreCase(b[1]);
    }

    private static double version(String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)(?:\\.(\\d+))?").matcher(name);
        if (!m.find()) return -1;
        return Integer.parseInt(m.group(1)) * 1000 + (m.group(2) == null ? 0 : Integer.parseInt(m.group(2)));
    }

    /** The account an agent's own models come with, as people know it. */
    private static String signIn(String backend) {
        switch (backend) {
            case "codex": return "ChatGPT";
            case "copilot": return "GitHub Copilot";
            case "grok": return "Grok";
            case "agy": return "Google";
            default: return "Claude";
        }
    }

    /**
     * What a chat on Default uses with this agent, as the user set it (Settings → Chats on Default): "" (the agent's
     * own default), one of the agent's own models, or "@service/model".
     */
    static String agentDefault(String backend) {
        String d = Prefs.agentDefault(BuddyApp.context(), backend);
        if (d.isEmpty()) return serviceOnly(backend);
        if (!d.startsWith("@")) return d; // one of the agent's own models (issue #20)
        Providers.P p = Providers.of(d);
        if (p == null || p.off || !p.fits(backend)) return serviceOnly(backend); // gone, or switched off for now
        String m = Providers.model(d);
        return Providers.ref(p, m.isEmpty() ? p.defaultModel() : m);
    }

    static String agentDefaultEffort(String backend) {
        return Prefs.agentDefaultEffort(BuddyApp.context(), backend);
    }

    /**
     * Pi with no provider of its own is there for the services alone and has no default to fall back on: its chats on
     * Default use the first service it can, rather than start with no model at all. "" for Pi with a provider, and
     * for the other agents: Claude Code and Codex without a plan can still have a key of their own, which their own
     * default runs on.
     */
    private static String serviceOnly(String backend) {
        if (!"pi".equals(backend)) return "";
        android.content.Context c = BuddyApp.context();
        if (!SetupState.signedIn(c, backend) || SetupState.ownModels(c, backend)) return "";
        java.util.List<Providers.P> can = Providers.forAgent(backend);
        return can.isEmpty() ? "" : Providers.ref(can.get(0), can.get(0).defaultModel());
    }

    /** The chat's model as it will run: the one picked, or the agent's default. */
    static String effective(Sessions.Session s) {
        return s.model.isEmpty() ? agentDefault(s.backend) : s.model;
    }

    /** A service model's context size in tokens as its service said, or 0 when not known. */
    static long window(String ref) {
        Providers.P p = Providers.of(ref);
        org.json.JSONObject m = p == null ? null : p.modelInfo(Providers.model(ref));
        return m == null ? 0 : m.optLong("window");
    }

    /** The line under a model in the pickers: its id (or what Default means), with its context size when known. */
    static String detail(String backend, String id, String defaultHint) {
        if (id.isEmpty()) return defaultHint;
        long w = window(id);
        String shown = Providers.of(id) != null ? Providers.model(id) : id;
        return w > 0 ? shown + " · " + BuddyApp.str(R.string.models_context, tokens(w)) : shown;
    }

    /** 1048576 → "1M", 200000 → "200K", 8104 → "8.1K". */
    static String tokens(long n) {
        if (n >= 1_000_000) return trim(String.format(java.util.Locale.ROOT, "%.1f", n / 1_000_000.0)) + "M";
        if (n >= 10_000) return Math.round(n / 1000.0) + "K";
        if (n >= 1000) return trim(String.format(java.util.Locale.ROOT, "%.1f", n / 1000.0)) + "K";
        return String.valueOf(n);
    }

    private static String trim(String s) {
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    /** How full the chat's context is (percent), or -1 when its agent hasn't said. */
    static int contextPercent(Sessions.Session s) {
        if (s.ctxWindow <= 0 || s.ctxUsed <= 0) return -1;
        return (int) Math.min(100, Math.round(s.ctxUsed * 100.0 / s.ctxWindow));
    }

    /** A copy of a list with its "" row (the agent's default) labeled in the user's language; the lists keep "Default". */
    private static String[][] withDefault(String[][] list) {
        String[][] m = list.clone();
        for (int i = 0; i < m.length; i++) if (m[i][0].isEmpty()) m[i] = new String[]{"", BuddyApp.str(R.string.models_default)};
        return m;
    }

    /** An agent's model list as it reported it: JSON [[id, name, efforts?], …]. An empty or broken one changes nothing. */
    static void set(String backend, String json) {
        try {
            org.json.JSONArray a = new org.json.JSONArray(json);
            if (a.length() == 0) return;
            String[][] m = new String[a.length() + 1][];
            m[0] = NONE[0];
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONArray e = a.getJSONArray(i);
                m[i + 1] = new String[]{e.getString(0), e.getString(1), e.optString(2, "")};
            }
            live.put(key(backend), m);
        } catch (Exception ignored) {
        }
    }

    /** What Claude Code's default model is right now (an id from its own list). */
    static void setClaudeDefault(String id) {
        if (id != null && !id.isEmpty()) claudeDefault = id;
    }

    /**
     * Effort levels the chat's agent accepts ([value, label]; "" is the agent's default), or null if Buddy can't set it.
     * A service model that lists its levels (DeepSeek: low, high, max) keeps only those, besides Auto.
     */
    static String[][] efforts(Sessions.Session s) {
        String ref = effective(s);
        String fallback = !s.actualModel.isEmpty() ? s.actualModel : defaultId(s.backend);
        return effortsFor(s.backend, !ref.isEmpty() ? ref : fallback);
    }

    /** Effort levels for a given backend and model ("" is the agent's default), or null if unsupported. */
    static String[][] effortsFor(String backend, String modelRef) {
        String ref = (modelRef == null || modelRef.isEmpty()) ? agentDefault(backend) : modelRef;
        Providers.P p = Providers.of(ref);
        java.util.List<String> levels;
        if (p != null) {
            // a service's model: what the agent accepts at all, less what the service says the model lacks
            levels = agentEfforts(backend);
            org.json.JSONObject m = p.modelInfo(Providers.model(ref));
            org.json.JSONArray e = m == null ? null : m.optJSONArray("efforts");
            if (e != null && e.length() > 0) {
                java.util.Set<String> has = new java.util.HashSet<>();
                for (int j = 0; j < e.length(); j++) has.add(e.optString(j));
                levels.retainAll(has);
            }
        } else {
            String id = !ref.isEmpty() ? ref : defaultId(backend);
            String[] row = row(backend, id);
            levels = row != null ? split(row[2]) : agentEfforts(backend);
        }
        if (levels.isEmpty()) return null;
        String[][] out = new String[levels.size() + 1][];
        out[0] = new String[]{"", BuddyApp.str(R.string.models_effort_auto)};
        for (int i = 0; i < levels.size(); i++) out[i + 1] = new String[]{levels.get(i), effortLabel(levels.get(i))};
        return out;
    }

    /** Localized label for an effort code ("" -> Auto). */
    static String effortDisplay(String code) {
        if (code == null || code.isEmpty()) return BuddyApp.str(R.string.models_effort_auto);
        return effortLabel(code);
    }

    /** The agent's default model, where known: Claude Code says which; the others list theirs first. */
    private static String defaultId(String backend) {
        if ("claude".equals(key(backend)) && !claudeDefault.isEmpty()) return claudeDefault;
        String[][] l = live.get(key(backend));
        return l != null && l.length > 1 ? l[1][0] : "";
    }

    /** Every effort level any of the agent's models reported, in the agent's order (none: Buddy can't set it). */
    private static java.util.List<String> agentEfforts(String backend) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String[][] l = live.get(key(backend));
        if (l != null) for (String[] m : l) for (String e : split(m[2])) if (!out.contains(e)) out.add(e);
        return out;
    }

    private static java.util.List<String> split(String levels) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String e : levels.split(",")) if (!e.isEmpty()) out.add(e);
        return out;
    }

    /** A collapsed family of models that only differ by trailing effort suffix, e.g. "Gemini 4 Neon (Low/Medium/High/XHigh)". */
    static final class VariantGroup {
        final String baseName;
        /** Sorted low → high: each row is {modelId, effortCode, effortLabel}. */
        final java.util.List<String[]> levels;
        final int defaultIndex;
        final int currentIndex;

        VariantGroup(String baseName, java.util.List<String[]> levels, int defaultIndex, int currentIndex) {
            this.baseName = baseName;
            this.levels = levels;
            this.defaultIndex = defaultIndex;
            this.currentIndex = currentIndex;
        }
    }

    private static final java.util.regex.Pattern VARIANT_SUFFIX = java.util.regex.Pattern.compile(
            "^(.+?)\\s*\\((minimal|low|medium|high|xhigh|max|ultra)\\)$",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    /** Returns {baseName, normalizedEffortCode} if name ends with a known effort suffix, else null. */
    static String[] parseVariant(String name) {
        if (name == null) return null;
        java.util.regex.Matcher m = VARIANT_SUFFIX.matcher(name.trim());
        if (!m.matches()) return null;
        return new String[]{m.group(1).trim(), m.group(2).toLowerCase(java.util.Locale.ROOT)};
    }

    private static int effortRank(String code) {
        if (code == null) return 50;
        switch (code.toLowerCase(java.util.Locale.ROOT)) {
            case "minimal": return 0;
            case "low": return 1;
            case "medium": return 2;
            case "high": return 3;
            case "xhigh": return 4;
            case "max": return 5;
            case "ultra": return 6;
            default: return 50;
        }
    }

    /** Build all ≥2-level variant groups for this backend's own model list. */
    private static java.util.Map<String, java.util.List<String[]>> buildVariantGroups(String backend) {
        java.util.Map<String, java.util.List<String[]>> raw = new java.util.LinkedHashMap<>();
        java.util.List<String[]> opts = options(backend, false);
        for (String[] o : opts) {
            if (o[0] == null || o[0].isEmpty()) continue;
            String[] p = parseVariant(o[1]);
            if (p == null) continue;
            java.util.List<String[]> list = raw.computeIfAbsent(p[0], k -> new java.util.ArrayList<>());
            boolean dup = false;
            for (String[] ex : list) if (ex[1].equals(p[1])) { dup = true; break; }
            if (!dup) list.add(new String[]{o[0], p[1], effortLabel(p[1])});
        }
        java.util.Map<String, java.util.List<String[]>> out = new java.util.LinkedHashMap<>();
        for (java.util.Map.Entry<String, java.util.List<String[]>> e : raw.entrySet()) {
            if (e.getValue().size() >= 2) out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    /** If the session's active model belongs to a multi-level variant group (e.g. Antigravity), return it for the slider. */
    static VariantGroup variantGroupFor(Sessions.Session s) {
        String ref = effective(s);
        if (Providers.of(ref) != null) return null;
        String activeId = !ref.isEmpty() ? ref : (!s.actualModel.isEmpty() ? s.actualModel : defaultId(s.backend));
        if (activeId == null || activeId.isEmpty()) return null;
        java.util.Map<String, java.util.List<String[]>> groups = buildVariantGroups(s.backend);
        for (java.util.Map.Entry<String, java.util.List<String[]>> e : groups.entrySet()) {
            java.util.List<String[]> unsorted = e.getValue();
            boolean hit = false;
            for (String[] r : unsorted) {
                if (r[0].equals(activeId)) {
                    hit = true;
                    break;
                }
            }
            if (!hit) continue;
            String firstListedId = unsorted.get(0)[0];
            java.util.List<String[]> sorted = new java.util.ArrayList<>(unsorted);
            sorted.sort((a, b) -> Integer.compare(effortRank(a[1]), effortRank(b[1])));
            int curIdx = 0, defIdx = 0;
            for (int i = 0; i < sorted.size(); i++) {
                if (sorted.get(i)[0].equals(activeId)) curIdx = i;
                if (sorted.get(i)[0].equals(firstListedId)) defIdx = i;
            }
            return new VariantGroup(e.getKey(), sorted, defIdx, curIdx);
        }
        return null;
    }

    /**
     * Options for the clean model picker: collapses multi-effort model variants (like "Gemini 4 Neon (Low/Medium/High/XHigh)")
     * into a single row {representativeId, baseName, "__variant__"}.
     */
    static java.util.List<String[]> collapsedOptions(String backend, boolean services) {
        java.util.List<String[]> all = options(backend, services);
        java.util.Map<String, java.util.List<String[]>> groups = buildVariantGroups(backend);
        if (groups.isEmpty()) return all;
        java.util.List<String[]> out = new java.util.ArrayList<>();
        java.util.Set<String> emitted = new java.util.HashSet<>();
        for (String[] o : all) {
            if (o[0] == null || o[0].isEmpty() || Providers.of(o[0]) != null) {
                out.add(o);
                continue;
            }
            String[] p = parseVariant(o[1]);
            if (p != null && groups.containsKey(p[0])) {
                if (emitted.add(p[0])) {
                    out.add(new String[]{o[0], p[0], "__variant__"});
                }
            } else {
                out.add(o);
            }
        }
        return out;
    }

    /** Whether a session's explicitly selected model matches a collapsed option row. */
    static boolean optionSelected(Sessions.Session s, String[] row) {
        if (row == null || row[0] == null) return false;
        if (row[0].isEmpty()) return s.model.isEmpty();
        if (row.length > 2 && "__variant__".equals(row[2])) {
            if (s.model.isEmpty()) return false;
            java.util.Map<String, java.util.List<String[]>> groups = buildVariantGroups(s.backend);
            java.util.List<String[]> list = groups.get(row[1]);
            if (list != null) {
                for (String[] v : list) if (v[0].equals(s.model)) return true;
            }
            return false;
        }
        return row[0].equals(s.model);
    }

    /** Pick the best variant model id inside baseName matching preferEffortCode (or nearest rank, else default). */
    static String pickVariantId(String backend, String baseName, String preferEffortCode, String fallbackId) {
        java.util.Map<String, java.util.List<String[]>> groups = buildVariantGroups(backend);
        java.util.List<String[]> list = groups.get(baseName);
        if (list == null || list.isEmpty()) return fallbackId;
        if (preferEffortCode != null && !preferEffortCode.isEmpty()) {
            for (String[] v : list) {
                if (v[1].equalsIgnoreCase(preferEffortCode)) return v[0];
            }
            int wantRank = effortRank(preferEffortCode);
            String bestId = list.get(0)[0];
            int bestDiff = Integer.MAX_VALUE;
            for (String[] v : list) {
                int d = Math.abs(effortRank(v[1]) - wantRank);
                if (d < bestDiff) {
                    bestDiff = d;
                    bestId = v[0];
                }
            }
            return bestId;
        }
        return list.get(0)[0];
    }

    /** Current effort code for the session, from native effort or from its variant model suffix. */
    static String currentEffortCode(Sessions.Session s) {
        if (!s.effort.isEmpty()) return s.effort;
        VariantGroup vg = variantGroupFor(s);
        return vg != null ? vg.levels.get(vg.currentIndex)[1] : "";
    }

    /** Display name without redundant trailing effort suffix when the model is in a variant group. */
    static String shownBaseModel(Sessions.Session s) {
        VariantGroup vg = variantGroupFor(s);
        if (vg != null) {
            return s.model.isEmpty() ? BuddyApp.str(R.string.models_name_default, vg.baseName) : vg.baseName;
        }
        return shownModel(s);
    }

    /** A level's name: translated for the ones Buddy knows, the agent's own word for a new one ("ultra" → "Ultra"). */
    private static String effortLabel(String e) {
        switch (e) {
            case "minimal": return BuddyApp.str(R.string.models_effort_low);
            case "low": return BuddyApp.str(R.string.models_effort_low);
            case "medium": return BuddyApp.str(R.string.models_effort_medium);
            case "high": return BuddyApp.str(R.string.models_effort_high);
            case "xhigh": return BuddyApp.str(R.string.models_effort_xhigh);
            case "max": return BuddyApp.str(R.string.models_effort_max);
            default: return Character.toUpperCase(e.charAt(0)) + e.substring(1);
        }
    }

    /** "agent · model · effort" for a chat's chip. */
    static String summary(Sessions.Session s) {
        int ctx = contextPercent(s); // only once it matters: past half full
        return s.brainName() + " · " + shownModel(s)
                + (s.effort.isEmpty() ? "" : " · " + BuddyApp.str(R.string.models_chip_effort, s.effort))
                + (ctx >= 50 ? " · " + BuddyApp.str(R.string.models_chip_context, ctx) : "");
    }

    /** "model · effort" for the chip in a chat's message box: the agent's name is in the title and the box's hint. */
    static String chip(Sessions.Session s) {
        int ctx = contextPercent(s);
        VariantGroup vg = variantGroupFor(s);
        String base;
        String eff;
        if (vg != null && s.effort.isEmpty()) {
            String[] cur = vg.levels.get(vg.currentIndex);
            base = vg.baseName;
            boolean isUltra = vg.currentIndex == vg.levels.size() - 1
                    && ("xhigh".equalsIgnoreCase(cur[1]) || "max".equalsIgnoreCase(cur[1]) || "ultra".equalsIgnoreCase(cur[1]));
            eff = isUltra ? "Ultra" : cur[2];
        } else {
            base = shownModel(s);
            eff = s.effort.isEmpty() ? "" : effortLabel(s.effort);
        }
        return base + (eff.isEmpty() ? "" : " " + eff)
                + (ctx >= 50 ? " · " + BuddyApp.str(R.string.models_chip_context, ctx) : "");
    }

    /** The service the chat's model comes from (its name), or null for the agent's own. */
    static String via(Sessions.Session s) {
        Providers.P p = Providers.of(effective(s));
        return p == null ? null : p.name;
    }

    /** The chat's model for display: the one picked, or what "Default" really is when the agent told us. */
    static String shownModel(Sessions.Session s) {
        String eff = effective(s);
        Providers.P p = Providers.of(eff);
        if (p != null) return BuddyApp.str(R.string.models_via, serviceModelName(p, Providers.model(eff)), p.name);
        if (!eff.isEmpty()) return label(s.backend, eff); // the chat's pick, or the user's default for the agent
        if (!s.actualModel.isEmpty()) return BuddyApp.str(R.string.models_name_default, nameOf(s.backend, s.actualModel));
        return BuddyApp.str(R.string.models_default_model);
    }

    private static String serviceModelName(Providers.P p, String model) {
        org.json.JSONObject m = p.modelInfo(model);
        return m == null || m.optString("name").isEmpty() ? model : m.optString("name");
    }

    /** What "Default" means for this chat, for the pickers. */
    static String defaultHint(Sessions.Session s) {
        String d = agentDefault(s.backend);
        Providers.P p = Providers.of(d);
        if (p != null) return BuddyApp.str(R.string.models_via, Providers.model(d), p.name);
        if (!d.isEmpty()) return label(s.backend, d);
        if (!s.actualModel.isEmpty()) return BuddyApp.str(R.string.models_default_now, nameOf(s.backend, s.actualModel));
        return defaultHint(s.backend);
    }

    /** What the agent's own default is, before it has said. */
    static String defaultHint(String backend) {
        if ("claude".equals(backend) && !claudeDefault.isEmpty())
            return BuddyApp.str(R.string.models_default_now, nameOf(backend, claudeDefault));
        if ("claude".equals(backend)) return BuddyApp.str(R.string.models_default_claude);
        if ("codex".equals(backend)) return BuddyApp.str(R.string.models_default_codex);
        if ("agy".equals(backend)) return BuddyApp.str(R.string.models_default_agy);
        if ("grok".equals(backend)) return BuddyApp.str(R.string.models_default_grok);
        if ("copilot".equals(backend)) return BuddyApp.str(R.string.models_default_copilot);
        if ("pi".equals(backend)) return BuddyApp.str(R.string.models_default_pi);
        return BuddyApp.str(R.string.models_default_opencode);
    }

    /** A model id the agent reported, by its name in the model list if it's there. */
    static String nameOf(String backend, String id) {
        String l = label(backend, id);
        return l.equals(id) ? pretty(id) : l;
    }

    /** "claude-opus-5-5-20261001" → "Opus 5.5", "claude-fable-6" → "Fable 6" (any family); other ids as they are. */
    static String pretty(String id) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^claude-([a-z]+)-(\\d{1,2})(?:-(\\d{1,2}))?(?:-\\d{6,})?$").matcher(id);
        if (!m.find()) return id;
        return Character.toUpperCase(m.group(1).charAt(0)) + m.group(1).substring(1) + " " + m.group(2)
                + (m.group(3) == null ? "" : "." + m.group(3));
    }

    static String label(String backend, String model) {
        if (model == null || model.isEmpty()) return BuddyApp.str(R.string.models_default);
        Providers.P p = Providers.of(model);
        if (p != null) return BuddyApp.str(R.string.models_via, serviceModelName(p, Providers.model(model)), p.name);
        String[] row = row(backend, model);
        return row != null ? row[1] : pretty(model);
    }
}
