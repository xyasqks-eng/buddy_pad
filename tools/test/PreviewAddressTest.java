package app.buddy.assistant;

final class PreviewAddressTest {
    public static void main(String[] args) {
        eq("https://example.org/docs?query=1#part", PreviewAddress.fromInput(" example.org/docs?query=1#part "));
        eq("http://localhost:4178/demo", PreviewAddress.fromInput("localhost:4178/demo"));
        eq("http://127.0.0.1:4178/", PreviewAddress.fromInput("127.0.0.1:4178/"));
        eq("http://[::1]:4178/", PreviewAddress.fromInput("[::1]:4178/"));
        eq("https://example.org/a%20b", PreviewAddress.fromInput("https://example.org/a%20b"));
        eq(null, PreviewAddress.fromInput("file:///data/local"));
        eq(null, PreviewAddress.fromInput("intent://example.org/"));
        eq(null, PreviewAddress.fromInput("https://account@example.org/"));
        eq(null, PreviewAddress.fromInput("http://localhost:90000"));
        eq(null, PreviewAddress.fromInput("javascript:alert(1)"));
        eq(null, PreviewAddress.explicit("example.org"));
        eq("https://example.org", PreviewAddress.explicit("https://example.org"));
        System.out.println("12 preview address checks passed");
    }

    private static void eq(String expected, String actual) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", found " + actual);
        }
    }
}
