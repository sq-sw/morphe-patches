package app.music.cleanup.mirror;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Paths;

public class VerifyHelper {
    public static void main(String[] args) throws Exception {
        String pkg = "ru.yandex.music";
        assert MusicRelease.resolve(pkg, "2026.12.2 #177gpr", new long[]{24026621}) == MusicRelease.DECEMBER;
        assert MusicRelease.resolve(pkg, "2026.11.2 #172gpr", null) == MusicRelease.NOVEMBER;
        assert MusicRelease.resolve(pkg, null, new long[]{24026571}) == MusicRelease.NOVEMBER;
        assert MusicRelease.resolve(pkg, null, new long[0]) == MusicRelease.DECEMBER;
        assert MusicRelease.resolve(pkg, "2026.11.2 #172.1gpr", null) == null;
        assert MusicRelease.resolve(pkg, "2026.12.2 #177gpr", new long[]{24026571}) == null;
        assert MusicRelease.resolve("another.package", null, null) == null;
        assert MusicRelease.DECEMBER.url.endsWith("2026-12-2-177gpr-release/");
        VerifiedArchive mail = VerifiedArchive.MAIL;
        VerifiedArchive weather = VerifiedArchive.WEATHER;
        assert VerifiedArchive.forPackage("ru.yandex.weatherplugin") == weather;
        assert VerifiedArchive.forFile("../" + weather.file) == null;
        assert mail.accepts("9.36.0", new long[]{129350});
        assert mail.accepts(null, new long[0]);
        assert !mail.accepts("9.37.0", null);
        assert !mail.accepts("9.36.0", new long[]{129351});
        assert weather.accepts("26.12.31", new long[]{260120031});
        assert !weather.accepts("26.12.30", new long[]{260120030});
        assert VerifiedArchive.isMirror(new URL(mail.page));
        assert VerifiedArchive.isMirror(new URL(weather.page));
        assert VerifiedArchive.isMirror(new URL("https://downloadr2.apkmirror.com/test"));
        assert !VerifiedArchive.isMirror(new URL("http://www.apkmirror.com/test"));
        assert !VerifiedArchive.isMirror(new URL("https://www.apkmirror.com.example.org/test"));
        assert !VerifiedArchive.isMirror(new URL("https://example.org@www.apkmirror.com/test"));
        assert !VerifiedArchive.isMirror(new URL("https://www.apkmirror.com:8080/test"));
        try {
            mail.verifiedCopy(new ByteArrayInputStream(new byte[5]), null, false, ignored -> {});
            throw new AssertionError("Truncated input accepted");
        } catch (VerifiedArchive.InvalidArchive expected) {
            // A partial download cannot be handed back to Manager.
        }
        if (args.length == 4) {
            verifyFile(mail, args[0], false, true);
            verifyFile(mail, args[1], false, false);
            verifyFile(mail, args[2], true, true);
            verifyFile(weather, args[3], false, true);
            verifyFile(mail, args[3], true, false);
        }
        System.out.println("Helper routing OK");
    }

    private static void verifyFile(VerifiedArchive archive, String path, boolean allowStored, boolean valid) throws Exception {
        try (InputStream input = Files.newInputStream(Paths.get(path))) {
            archive.verifiedCopy(input, null, allowStored, ignored -> {});
            if (!valid) throw new AssertionError("Corrupt APKM accepted: " + path);
        } catch (VerifiedArchive.InvalidArchive e) {
            if (valid) throw new AssertionError("Valid APKM rejected: " + path, e);
        }
        System.out.println((valid ? "Accepted " : "Rejected ") + Paths.get(path).getFileName());
    }
}
