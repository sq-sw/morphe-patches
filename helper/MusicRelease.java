package app.music.cleanup.mirror;

final class MusicRelease {
    static final String CATALOG =
        "https://www.apkmirror.com/apk/direct-cursus-computer-systems-trading-llc/yandex-music/";

    static final MusicRelease DECEMBER = new MusicRelease("2026.12.2 #177gpr", 24026621,
        "2026-12-2-177gpr", "ARM64 · Android 10+ · 480–640 dpi\nUniversal · Android 12L+ · 120–480 dpi");
    static final MusicRelease NOVEMBER = new MusicRelease("2026.11.2 #172gpr", 24026571,
        "2026-11-2-172gpr", "Поддерживается #172gpr. Версия #172.1gpr несовместима.");

    final String version;
    final long code;
    final String url;
    final String hint;

    private MusicRelease(String version, long code, String slug, String hint) {
        this.version = version;
        this.code = code;
        this.url = CATALOG + "yandex-music-books-podcasts-" + slug + "-release/";
        this.hint = hint;
    }

    static MusicRelease resolve(String pkg, String version, long[] codes) {
        if (!"ru.yandex.music".equals(pkg)) return null;
        for (MusicRelease release : new MusicRelease[]{DECEMBER, NOVEMBER}) {
            if (version != null && !release.version.equals(version)) continue;
            if (codes == null || codes.length == 0) return release;
            for (long code : codes) if (code == release.code) return release;
        }
        return null;
    }
}
