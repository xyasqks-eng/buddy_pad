package app.buddy.assistant;

/** Single source of the app version; read by build.sh and app/build.gradle.kts. */
final class BuildInfo {
    static final String VERSION = "2.4.0-pad23";
    static final int VERSION_CODE = 286;

    private BuildInfo() {
    }
}
