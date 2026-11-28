package app.buddy.assistant;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

final class PreviewAddress {
    static final Pattern LOCAL_LINK = Pattern.compile(
            "(?<![a-zA-Z0-9_./@])localhost:[0-9]{1,5}(?:/[^\\s<>）。，、]*)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern LOOPBACK = Pattern.compile(
            "(localhost|127(?:\\.[0-9]+){3}|\\[::1\\])(?=[:/?#]|$).*");

    private PreviewAddress() {}

    static String fromInput(String value) {
        String url = value.trim();
        if (url.isEmpty()) return null;
        if (!url.contains("://")) {
            String host = url.toLowerCase(Locale.ROOT);
            boolean loopback = LOOPBACK.matcher(host).matches();
            url = (loopback ? "http://" : "https://") + url;
        }
        return explicit(url);
    }

    static String explicit(String url) {
        if (url == null || url.indexOf('\\') >= 0) return null;
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return null;
            if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getPort() == 0 || uri.getPort() > 65535) return null;
            return uri.toASCIIString();
        } catch (URISyntaxException ignored) {
            return null;
        }
    }
}
