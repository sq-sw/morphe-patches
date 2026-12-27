package app.music.cleanup.mirror;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

public final class MirrorActivity extends Activity {
    private static final String EXTRA = "app.morphe.manager.extra.";
    private static final int PICK_ARCHIVE = 10;
    private static final int DOWNLOAD_VERIFIED_ARCHIVE = 11;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Intent request = getIntent();
        String caller = getCallingPackage();
        if (!"app.morphe.manager.action.DOWNLOAD_ORIGINAL_APK".equals(request.getAction()) ||
            !("app.morphe.manager".equals(caller) || "app.morphe.manager.debug".equals(caller))) {
            finish();
            return;
        }
        String pkg = request.getStringExtra(EXTRA + "PACKAGE_NAME");
        VerifiedArchive archive = VerifiedArchive.forPackage(pkg);
        if (archive != null) {
            if (!archive.accepts(request.getStringExtra(EXTRA + "VERSION_NAME"),
                request.getLongArrayExtra(EXTRA + "VERSION_CODES"))) {
                Toast.makeText(this, "Поддерживается " + archive.title + " " + archive.version + ".",
                    Toast.LENGTH_LONG).show();
                finish();
                return;
            }
            if (state == null) startActivityForResult(new Intent(this, VerifiedDownloadActivity.class)
                .putExtra("package", pkg), DOWNLOAD_VERIFIED_ARCHIVE);
            return;
        }
        MusicRelease release = MusicRelease.resolve(pkg,
            request.getStringExtra(EXTRA + "VERSION_NAME"), request.getLongArrayExtra(EXTRA + "VERSION_CODES"));
        if (release == null) {
            Toast.makeText(this, "Поддерживаются Яндекс Музыка, Почта и Погода.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        // The helper always uses its own APKMirror targets. Ignore web URLs from the intent.
        AlertDialog dialog = new AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("Яндекс Музыка " + release.version)
            .setMessage("Код сборки " + release.code + "\n" + release.hint
                + "\n\nСкачайте архив в браузере. Вернитесь сюда и выберите файл для Morphe.")
            .setPositiveButton("Выбрать файл", null)
            .setNegativeButton("Все версии", null)
            .setNeutralButton("APKMirror", null)
            .setOnCancelListener(d -> finish())
            .show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> browse(release.url));
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> browse(MusicRelease.CATALOG));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> pick());
        if (state == null) browse(release.url);
    }

    private void browse(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Нет браузера. Выберите уже скачанный архив.", Toast.LENGTH_LONG).show();
        }
    }

    private void pick() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_ARCHIVE);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Не удалось открыть системный выбор файла.", Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent result) {
        super.onActivityResult(requestCode, resultCode, result);
        if (requestCode == DOWNLOAD_VERIFIED_ARCHIVE) {
            setResult(resultCode, result);
            finish();
            return;
        }
        if (requestCode != PICK_ARCHIVE || resultCode != RESULT_OK || result == null) return;
        Uri file = result.getData();
        if (file == null || !"content".equals(file.getScheme())) return;
        // Forward only the document selected by the user. Manager checks package, version and signer.
        setResult(RESULT_OK, new Intent().setData(file).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        finish();
    }
}
