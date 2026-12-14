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
 * Đưa file cho app khác (không dùng thư viện AndroidX):
 *  - content://<gói>.files/share/<tên>  : file chia sẻ (bảng kê PDF, ảnh...) — chỉ đọc
 *  - content://<gói>.files/cam/<tên>    : ảnh máy ảnh chụp ghi vào (đọc + ghi)
 * Chỉ phục vụ file trong thư mục cache/share và cache/cam của app; exported=false, cấp quyền theo từng lần mở.
 */
public class FileProvider2 extends ContentProvider {
    static Uri uri(android.content.Context c, String dir, String name) {
        return Uri.parse("content://" + c.getPackageName() + ".files/" + dir + "/" + Uri.encode(name));
    }

    private File target(Uri u) throws FileNotFoundException {
        java.util.List<String> seg = u.getPathSegments();
        if (seg.size() != 2) throw new FileNotFoundException();
        String dir = seg.get(0), name = seg.get(1);
        if (!("share".equals(dir) || "cam".equals(dir)) || name.contains("/") || name.contains("..")) throw new FileNotFoundException();
        return new File(new File(getContext().getCacheDir(), dir), name);
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri u) {
        String n = u.getLastPathSegment() == null ? "" : u.getLastPathSegment().toLowerCase(java.util.Locale.ROOT);
        String ext = n.contains(".") ? n.substring(n.lastIndexOf('.') + 1) : "";
        String m = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return m != null ? m : "application/octet-stream";
    }

    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        File f = target(u);
        boolean write = mode != null && mode.contains("w") && "cam".equals(u.getPathSegments().get(0));
        if (write) { f.getParentFile().mkdirs(); return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE); }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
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
