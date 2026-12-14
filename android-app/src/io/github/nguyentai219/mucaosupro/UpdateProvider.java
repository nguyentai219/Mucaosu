package io.github.nguyentai219.mucaosupro;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Đưa file APK bản cập nhật cho trình cài đặt của Android (Android 7+ không cho đưa đường dẫn file trực tiếp).
 * Chỉ phục vụ ĐÚNG file APK đang chờ cài (Updater.ready), chỉ đọc; không xuất ra ngoài (exported=false, cấp quyền theo từng lần mở).
 */
public class UpdateProvider extends ContentProvider {
    static volatile File file;

    private File target(Uri u) throws FileNotFoundException {
        File f = file;
        if (f == null) {   // app vừa khởi động lại: tìm APK trong thư mục update theo tên
            File dir = getContext().getExternalFilesDir("update");
            if (dir == null) dir = new File(getContext().getFilesDir(), "update");
            String name = u.getLastPathSegment();
            if (name != null && name.matches("[\\w.-]+\\.apk")) f = new File(dir, name);
        }
        if (f == null || !f.exists() || !f.getName().equals(u.getLastPathSegment())) throw new FileNotFoundException("không có bản cập nhật");
        return f;
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri u) { return "application/vnd.android.package-archive"; }

    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(target(u), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri u, String[] proj, String sel, String[] args, String sort) {
        MatrixCursor c = new MatrixCursor(new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE });
        try { File f = target(u); c.addRow(new Object[] { f.getName(), f.length() }); } catch (Exception e) {}
        return c;
    }

    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
