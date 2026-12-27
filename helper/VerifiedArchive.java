package app.music.cleanup.mirror;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.function.LongConsumer;

final class VerifiedArchive {
    static final VerifiedArchive MAIL = new VerifiedArchive("ru.yandex.mail", "Яндекс Почта", "9.36.0", 129350,
        "yandex-mail/yandex-mail-email-cloud-9-36-0-release/yandex-mail-email-cloud-9-36-0-3-android-apk-download/",
        "Yandex-Mail-9.36.0.apkm", 117686985,
        "0b77b20052380a87c755d89830562fdc0349cb4bc139f0a44908c2635106822b", 223444499,
        "99bbac05f415c2b451720249038b44d2a9afbe49bfec5a78770d531ba6758f1d");
    static final VerifiedArchive WEATHER = new VerifiedArchive("ru.yandex.weatherplugin", "Яндекс Погода", "26.12.31", 260120031,
        "yandex-weather/yandex-weather-rain-radar-26-12-31-release/yandex-weather-rain-radar-26-12-31-android-apk-download/",
        "Yandex-Weather-26.12.31.apkm", 79072064,
        "921975fb68e8bf67470f7b3f266ae944cb24f4df49c006d55d8417737b2e45b0", 0, null);

    final String pkg;
    final String title;
    final String version;
    final long code;
    final String page;
    final String file;
    final long downloadSize;
    private final String originalHash;
    private final long storedSize;
    private final String storedHash;

    private VerifiedArchive(String pkg, String title, String version, long code, String page, String file,
                            long downloadSize, String originalHash, long storedSize, String storedHash) {
        this.pkg = pkg;
        this.title = title;
        this.version = version;
        this.code = code;
        this.page = "https://www.apkmirror.com/apk/direct-cursus-computer-systems-trading-llc/" + page;
        this.file = file;
        this.downloadSize = downloadSize;
        this.originalHash = originalHash;
        this.storedSize = storedSize;
        this.storedHash = storedHash;
    }

    static VerifiedArchive forPackage(String pkg) {
        if (MAIL.pkg.equals(pkg)) return MAIL;
        if (WEATHER.pkg.equals(pkg)) return WEATHER;
        return null;
    }

    static VerifiedArchive forFile(String file) {
        if (MAIL.file.equals(file)) return MAIL;
        if (WEATHER.file.equals(file)) return WEATHER;
        return null;
    }

    boolean accepts(String requestedVersion, long[] codes) {
        if (requestedVersion != null && !version.equals(requestedVersion)) return false;
        if (codes == null || codes.length == 0) return true;
        for (long candidate : codes) if (candidate == code) return true;
        return false;
    }

    static boolean isMirror(URL url) {
        String host = url.getHost().toLowerCase(Locale.ROOT);
        return "https".equals(url.getProtocol()) && url.getUserInfo() == null
            && (url.getPort() == -1 || url.getPort() == 443)
            && (host.equals("apkmirror.com") || host.endsWith(".apkmirror.com"));
    }

    // Validate the actual bytes handed back to Manager, even when the file has the expected name and size.
    void verifiedCopy(InputStream input, OutputStream output, boolean allowStored, LongConsumer progress)
            throws IOException {
        final MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        byte[] buffer = new byte[128 * 1024];
        long length = 0;
        long limit = allowStored ? Math.max(storedSize, downloadSize) : downloadSize;
        for (int count; (count = input.read(buffer)) != -1; ) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            length += count;
            if (length > limit) throw new InvalidArchive();
            sha.update(buffer, 0, count);
            if (output != null) output.write(buffer, 0, count);
            progress.accept(length);
        }
        byte[] digest = sha.digest();
        if (length == downloadSize && matches(digest, originalHash)) return;
        if (allowStored && storedHash != null && length == storedSize && matches(digest, storedHash)) return;
        throw new InvalidArchive();
    }

    private static boolean matches(byte[] digest, String hash) {
        for (int i = 0; i < digest.length; i++) {
            int hexByte = Integer.parseInt(hash.substring(2 * i, 2 * i + 2), 16);
            if ((digest[i] & 0xff) != hexByte) return false;
        }
        return true;
    }

    static final class InvalidArchive extends IOException {}
}
