package app.buddy.assistant;

import java.util.Locale;
import java.util.regex.Pattern;

final class ChatOrganization {
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private ChatOrganization() {}

    static boolean matches(String query, String... fields) {
        String needle = fold(query);
        if (needle.isEmpty()) return true;
        String haystack = fold(String.join(" ", fields));
        for (String term : needle.split(" ")) if (!haystack.contains(term)) return false;
        return true;
    }

    static String groupName(String name) {
        String label = name.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        return limit(label, 48);
    }

    static String exportName(String title, String timestamp, String extension) {
        String label = title.replaceAll("[\\p{Cntrl}\\\\/:*?\"<>|]+", " ").replaceAll("\\s+", " ").trim();
        if (label.isEmpty() || label.equals(".") || label.equals("..")) label = "Buddy";
        return timestamp + " " + limit(label, 52) + "." + extension;
    }

    static String snippet(String source, String query) {
        String text = WHITESPACE.matcher(source).replaceAll(" ").trim();
        if (text.length() <= 180) return text;
        int match = 0;
        String needle = fold(query);
        if (!needle.isEmpty()) {
            String lower = text.toLowerCase(Locale.ROOT);
            for (String term : needle.split(" ")) {
                int index = lower.indexOf(term);
                if (index < 0) continue;
                match = Math.min(index, text.length() - 1);
                break;
            }
        }
        int start = Math.max(0, match - 48);
        int end = Math.min(text.length(), start + 176);
        if (start > 0 && Character.isLowSurrogate(text.charAt(start))) start--;
        if (end < text.length() && Character.isLowSurrogate(text.charAt(end))) end++;
        return (start > 0 ? "…" : "") + text.substring(start, end).trim() + (end < text.length() ? "…" : "");
    }

    private static String limit(String value, int max) {
        return value.codePointCount(0, value.length()) > max
                ? value.substring(0, value.offsetByCodePoints(0, max)).trim() : value;
    }

    private static String fold(String text) {
        return WHITESPACE.matcher(text.toLowerCase(Locale.ROOT)).replaceAll(" ").trim();
    }
}
