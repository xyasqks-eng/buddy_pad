package app.buddy.assistant;

final class ChatOrganizationTest {
    public static void main(String[] args) {
        check(ChatOrganization.matches("  CONTROL 自控 ", "自动控制 自控原理", "Control systems"));
        check(!ChatOrganization.matches("古典 控制", "现代控制论"));
        check(ChatOrganization.matches("", "控制"));
        equal("中间结论", ChatOrganization.groupName("  中间\n  结论  ").replace(" ", ""));
        equal("2026-11 控制 例题.md", ChatOrganization.exportName("控制/例题", "2026-11", "md"));
        equal("2026-11 Buddy.md", ChatOrganization.exportName(" \\ / ", "2026-11", "md"));
        check(ChatOrganization.snippet("之前".repeat(80) + "关键命令" + "后来".repeat(15), "关键命令").contains("关键命令"));
        System.out.println("7 chat organization checks passed");
    }

    private static void equal(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    private static void check(boolean result) {
        if (!result) throw new AssertionError();
    }
}
