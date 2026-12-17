package app.syncwave.lan;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

/** Only the explicitly granted, versioned APK in the private update cache can be read. */
public final class UpdateProvider extends ContentProvider {
    static final String MIME="application/vnd.android.package-archive";
    static Uri uri(File file) {
        return Uri.parse("content://app.syncwave.lan.updates/").buildUpon().appendPath(file.getName()).build();
    }
    private File resolve(Uri uri) {
        String name=uri.getLastPathSegment();
        if (name==null || !name.matches("[0-9]{1,4}[.][0-9]{1,2}[.][0-9]{1,2}-SyncWave-Android[.]apk"))
            throw new SecurityException();
        File file=new File(new File(getContext().getCacheDir(),"updates"),name);
        if (!uri(file).equals(uri)) throw new SecurityException();
        return file;
    }
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return MIME; }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
        if (!mode.equals("r")) throw new SecurityException();
        return ParcelFileDescriptor.open(resolve(uri),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri uri,String[] cols,String where,String[] args,String sort) {
        File file=resolve(uri);
        if (cols==null) cols=new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        MatrixCursor cursor=new MatrixCursor(cols);
        MatrixCursor.RowBuilder row=cursor.newRow();
        for (String col:cols) {
            if (OpenableColumns.DISPLAY_NAME.equals(col)) row.add(file.getName());
            else if (OpenableColumns.SIZE.equals(col)) row.add(file.length());
            else row.add(null);
        }
        return cursor;
    }
    @Override public Uri insert(Uri u,ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u,ContentValues v,String w,String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u,String w,String[] a) { throw new UnsupportedOperationException(); }
}
