package app.music.cleanup.mirror;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

public final class VerifiedArchiveProvider extends ContentProvider {
    private static final String AUTHORITY = "app.music.cleanup.mirror.archives";

    static Uri uri(VerifiedArchive archive) {
        return Uri.parse("content://" + AUTHORITY + "/" + archive.file);
    }

    static File file(Context context, VerifiedArchive archive) {
        return new File(context.getFilesDir(), archive.file);
    }

    private static VerifiedArchive resolve(Uri uri) {
        VerifiedArchive archive = VerifiedArchive.forFile(uri.getLastPathSegment());
        return archive != null && uri(archive).equals(uri) ? archive : null;
    }

    @Override public boolean onCreate() {
        return true;
    }

    @Override public String getType(Uri uri) {
        return resolve(uri) != null ? "application/zip" : null;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        VerifiedArchive archive = resolve(uri);
        if (archive == null || !"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file(getContext(), archive), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        VerifiedArchive archive = resolve(uri);
        if (archive == null) return null;
        if (projection == null) projection = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(projection, 1);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String column : projection) {
            if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add(archive.file);
            else if (OpenableColumns.SIZE.equals(column)) row.add(file(getContext(), archive).length());
            else row.add(null);
        }
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }

    @Override public int delete(Uri uri, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
