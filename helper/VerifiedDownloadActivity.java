package app.music.cleanup.mirror;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Objects;

public final class VerifiedDownloadActivity extends Activity {
    private static final int PICK_ARCHIVE = 10;

    private VerifiedArchive archive;
    private WebView web;
    private TextView status;
    private Button pick;
    private Button browser;
    private Thread transfer;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        archive = VerifiedArchive.forPackage(getIntent().getStringExtra("package"));
        if (archive == null) {
            finish();
            return;
        }
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        status = new TextView(this);
        int margin = Math.round(12 * getResources().getDisplayMetrics().density);
        status.setPadding(margin, margin, margin, 0);
        status.setText(archive.title + " " + archive.version + " (" + archive.code + ")\nНажмите Download APK Bundle на APKMirror.");
        page.addView(status);
        LinearLayout actions = new LinearLayout(this);
        pick = new Button(this);
        pick.setText("Выбрать APKM");
        pick.setOnClickListener(v -> pick());
        actions.addView(pick, new LinearLayout.LayoutParams(0, -2, 1));
        browser = new Button(this);
        browser.setText("Открыть в браузере");
        browser.setOnClickListener(v -> browse());
        actions.addView(browser, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(actions);
        web = new WebView(this);
        page.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(page);

        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return request.isForMainFrame() && !isMirror(request.getUrl().toString());
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) mirrorUnavailable();
            }

            @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse error) {
                if (request.isForMainFrame()) mirrorUnavailable();
            }
        });
        web.setDownloadListener((url, agent, disposition, type, length) -> {
            if (!isMirror(url)) {
                mirrorUnavailable();
                return;
            }
            startTransfer(() -> download(new URL(url), agent), false);
        });

        File previous = VerifiedArchiveProvider.file(this, archive);
        web.loadUrl(archive.page);
        if (previous.isFile()) startTransfer(() -> new FileInputStream(previous), true);
    }

    private static boolean isMirror(String address) {
        try {
            return VerifiedArchive.isMirror(new URL(address));
        } catch (IOException e) {
            return false;
        }
    }

    private void mirrorUnavailable() {
        if (transfer == null) status.setText("APKMirror не открылся. Откройте страницу в браузере или выберите скачанный APKM.");
    }

    private void browse() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(archive.page))
                .addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException e) {
            status.setText("Браузер недоступен. Выберите скачанный APKM.");
        }
    }

    private void pick() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), PICK_ARCHIVE);
        } catch (ActivityNotFoundException e) {
            status.setText("Не удалось открыть список файлов.");
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent result) {
        super.onActivityResult(requestCode, resultCode, result);
        if (requestCode != PICK_ARCHIVE || resultCode != RESULT_OK || result == null) return;
        Uri file = result.getData();
        if (file == null || !"content".equals(file.getScheme())) return;
        startTransfer(() -> Objects.requireNonNull(getContentResolver().openInputStream(file)), true);
    }

    private void startTransfer(ArchiveInput source, boolean local) {
        if (transfer != null) return;
        pick.setEnabled(false);
        browser.setEnabled(false);
        status.setText(local ? "Проверяю APKM…" : "Скачиваю APKM…");
        transfer = new Thread(() -> {
            File temp = null;
            try {
                temp = File.createTempFile("archive-", ".part", getCacheDir());
                try (InputStream input = source.open(); FileOutputStream output = new FileOutputStream(temp)) {
                    int[] lastPercent = {-1};
                    archive.verifiedCopy(input, output, local, bytes -> {
                        if (local) return;
                        int percent = (int) (bytes * 100 / archive.downloadSize);
                        if (percent == lastPercent[0]) return;
                        lastPercent[0] = percent;
                        runOnUiThread(() -> {
                            if (!isFinishing() && !isDestroyed() && transfer != null)
                                status.setText("Скачиваю APKM… " + percent + "%");
                        });
                    });
                }
                if (Thread.currentThread().isInterrupted()) return;
                Files.move(temp.toPath(), VerifiedArchiveProvider.file(this, archive).toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setResult(RESULT_OK, new Intent().setData(VerifiedArchiveProvider.uri(archive))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                    finish();
                });
            } catch (VerifiedArchive.InvalidArchive e) {
                failed("Контрольная сумма APKM не совпала. Скачайте сборку " + archive.version + " заново.");
            } catch (IOException | RuntimeException e) {
                failed("Не удалось получить APKM. Попробуйте ещё раз или скачайте в браузере.");
            } finally {
                if (temp != null) temp.delete();
            }
        }, "archive-download");
        transfer.start();
    }

    private void failed(String message) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            transfer = null;
            pick.setEnabled(true);
            browser.setEnabled(true);
            status.setText(message);
        });
    }

    private InputStream download(URL url, String agent) throws IOException {
        for (int redirects = 0; redirects <= 5 && VerifiedArchive.isMirror(url); redirects++) {
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", agent);
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setRequestProperty("Referer", archive.page);
            String cookie = CookieManager.getInstance().getCookie(url.toString());
            if (cookie != null) connection.setRequestProperty("Cookie", cookie);
            boolean openStream = false;
            try {
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("Missing download redirect");
                    url = new URL(url, location);
                    continue;
                }
                if (status != 200) throw new IOException("APKMirror returned HTTP " + status);
                long length = connection.getContentLengthLong();
                if (length >= 0 && length != archive.downloadSize) throw new VerifiedArchive.InvalidArchive();
                InputStream stream = connection.getInputStream();
                openStream = true;
                return new java.io.FilterInputStream(stream) {
                    @Override public void close() throws IOException {
                        try {
                            super.close();
                        } finally {
                            connection.disconnect();
                        }
                    }
                };
            } finally {
                if (!openStream) connection.disconnect();
            }
        }
        throw new IOException("Unexpected APKMirror download URL");
    }

    @Override protected void onDestroy() {
        if (transfer != null) transfer.interrupt();
        if (web != null) {
            ((android.view.ViewGroup) web.getParent()).removeView(web);
            web.destroy();
        }
        super.onDestroy();
    }

    private interface ArchiveInput {
        InputStream open() throws IOException;
    }
}
