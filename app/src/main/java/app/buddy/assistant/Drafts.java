package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Disk-backed composer drafts (text, attachments, Linux file chips, quote) keyed by chat id,
 * shared cleanly between the in-app ChatActivity and the floating Bubble overlay.
 */
final class Drafts {
    private static final String PREF = "buddy_drafts";

    static final class Entry {
        final String text;
        final List<String> files;
        final List<String> linux;
        final String quote;

        Entry(String text, List<String> files, List<String> linux, String quote) {
            this.text = text == null ? "" : text;
            this.files = files == null ? Collections.emptyList() : Collections.unmodifiableList(files);
            this.linux = linux == null ? Collections.emptyList() : Collections.unmodifiableList(linux);
            this.quote = quote == null ? "" : quote;
        }

        boolean isEmpty() {
            return text.trim().isEmpty() && files.isEmpty() && linux.isEmpty() && quote.isEmpty();
        }
    }

    private Drafts() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    static void save(Context c, String chatId, String text, List<String> files, List<String> linux, String quote) {
        if (c == null || chatId == null || chatId.isEmpty()) return;
        String t = text == null ? "" : text;
        String q = quote == null ? "" : quote;
        List<String> f = new ArrayList<>();
        if (files != null) {
            for (String id : files) {
                if (id != null && !id.isEmpty() && !f.contains(id)) f.add(id);
            }
        }
        List<String> l = new ArrayList<>();
        if (linux != null) {
            for (String p : linux) {
                if (p != null && !p.isEmpty() && !l.contains(p)) l.add(p);
            }
        }
        if (t.trim().isEmpty() && f.isEmpty() && l.isEmpty() && q.isEmpty()) {
            clear(c, chatId);
            return;
        }
        try {
            JSONObject obj = new JSONObject();
            obj.put("text", t);
            obj.put("quote", q);
            JSONArray fa = new JSONArray();
            for (String id : f) fa.put(id);
            obj.put("files", fa);
            JSONArray la = new JSONArray();
            for (String p : l) la.put(p);
            obj.put("linux", la);
            sp(c).edit().putString(chatId, obj.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    static Entry load(Context c, String chatId) {
        if (c == null || chatId == null || chatId.isEmpty()) {
            return new Entry("", Collections.emptyList(), Collections.emptyList(), "");
        }
        String raw = sp(c).getString(chatId, null);
        if (raw == null || raw.isEmpty()) {
            return new Entry("", Collections.emptyList(), Collections.emptyList(), "");
        }
        try {
            JSONObject obj = new JSONObject(raw);
            String text = obj.optString("text", "");
            String quote = obj.optString("quote", "");
            List<String> files = new ArrayList<>();
            JSONArray fa = obj.optJSONArray("files");
            if (fa != null) {
                for (int i = 0; i < fa.length(); i++) {
                    String id = fa.optString(i, "");
                    if (!id.isEmpty() && Attachments.validId(id) && !files.contains(id)) {
                        File af = Attachments.file(c, id);
                        if (af != null && af.isFile()) files.add(id);
                    }
                }
            }
            List<String> linux = new ArrayList<>();
            JSONArray la = obj.optJSONArray("linux");
            if (la != null) {
                for (int i = 0; i < la.length(); i++) {
                    String p = la.optString(i, "");
                    if (!p.isEmpty() && !linux.contains(p)) linux.add(p);
                }
            }
            return new Entry(text, files, linux, quote);
        } catch (Exception ignored) {
            return new Entry("", Collections.emptyList(), Collections.emptyList(), "");
        }
    }

    static void clear(Context c, String chatId) {
        if (c == null || chatId == null || chatId.isEmpty()) return;
        sp(c).edit().remove(chatId).apply();
    }

    static void prune(Context c, Set<String> validChatIds) {
        if (c == null || validChatIds == null) return;
        SharedPreferences prefs = sp(c);
        SharedPreferences.Editor ed = null;
        for (String key : prefs.getAll().keySet()) {
            if (!validChatIds.contains(key)) {
                if (ed == null) ed = prefs.edit();
                ed.remove(key);
            }
        }
        if (ed != null) ed.apply();
    }
}
