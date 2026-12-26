package app.music.cleanup.mirror;

public class VerifyHelper {
    public static void main(String[] args) {
        String pkg = "ru.yandex.music";
        assert MusicRelease.resolve(pkg, "2026.12.2 #177gpr", new long[]{24026621}) == MusicRelease.DECEMBER;
        assert MusicRelease.resolve(pkg, "2026.11.2 #172gpr", null) == MusicRelease.NOVEMBER;
        assert MusicRelease.resolve(pkg, null, new long[]{24026571}) == MusicRelease.NOVEMBER;
        assert MusicRelease.resolve(pkg, null, new long[0]) == MusicRelease.DECEMBER;
        assert MusicRelease.resolve(pkg, "2026.11.2 #172.1gpr", null) == null;
        assert MusicRelease.resolve(pkg, "2026.12.2 #177gpr", new long[]{24026571}) == null;
        assert MusicRelease.resolve("another.package", null, null) == null;
        assert MusicRelease.DECEMBER.url.endsWith("2026-12-2-177gpr-release/");
        System.out.println("Helper routing OK");
    }
}
