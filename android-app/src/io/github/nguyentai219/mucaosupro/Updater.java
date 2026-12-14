package io.github.nguyentai219.mucaosupro;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * TỰ CẬP NHẬT từ repo GitHub công khai nguyentai219/App-cap-nhat (chỉ chứa APK + latest.json, KHÔNG có mã nguồn / khoá ký).
 *  1. Kiểm tra https://raw.githubusercontent.com/nguyentai219/App-cap-nhat/main/<app>/latest.json MỖI LẦN MỞ APP (sau ~30 giây, lúc app
 *     đã chạy ổn định) và 6 giờ / lần khi app mở lâu; nút "Kiểm tra cập nhật" trong app kiểm tra ngay. Đã tải xong bản mới → nút đổi thành
 *     "Cập nhật ngay" (bấm là mở màn hình cài). Hộp hỏi / màn hình cài hiện trên MÀN ĐANG MỞ (attach() — VD màn Cài đặt), không bị che.
 *  2. Có bản mới (versionCode lớn hơn bản đang cài): TỰ TẢI APK ở chế độ nền (link Releases trong latest.json).
 *  3. Kiểm tra mã SHA-256 khớp latest.json + APK ký bằng ĐÚNG khoá của app đang cài (sai → bỏ, không cài).
 *  4. Lúc rảnh (không đang phát / đang hát): hỏi "Cập nhật ngay / Để sau" → mở màn hình cài đặt của Android (Android không cho app
 *     tự cài im lặng — người dùng bấm "Cập nhật" 1 lần). Chưa cho phép "Cài ứng dụng không rõ nguồn gốc" → mở đúng màn hình cho phép,
 *     quay lại app thì tự mở màn hình cài. Không tự làm được (lỗi mạng, lỗi tải, chặn quyền…) → vẫn THÔNG BÁO có bản cập nhật.
 *  BẮT BUỘC cập nhật ("mandatory": true trong latest.json — chỉ khi người dùng yêu cầu): hộp hỏi KHÔNG có "Để sau", không tắt được,
 *  hiện lại mỗi lần quay lại app tới khi cài xong. Bình thường ("mandatory": false): cho phép "Để sau" (nhắc lại lần mở app sau).
 *  Mỗi bước ghi nhật ký (Host.log). Mã nguồn dùng chung cho các app — chỉ đổi dòng package (io.github.nguyentai219.mucaosupro).
 */
final class Updater {
    static String BASE = "https://raw.githubusercontent.com/nguyentai219/App-cap-nhat/main/";
    static final long EVERY = 6L * 3600 * 1000, FIRST = 30000;   // FIRST: chờ app chạy ổn định rồi mới kiểm tra

    interface Host {
        /** Đang bận (đang phát video / đang hát): chưa hiện hộp hỏi */
        boolean busy();
        void log(String m);
    }

    final Activity a;
    final String app;
    final Host host;
    private final Handler h = new Handler();
    private volatile boolean checking;
    private JSONObject latest;          // thông tin bản mới nhất đọc được
    private File ready;                 // APK bản mới đã tải + kiểm tra xong
    private boolean askedThisRun, waitPerm, dialogOpen;
    private String status = "Chưa kiểm tra";
    private long lastAt;
    private Activity front;             // màn đang mở phía trên màn chính (VD Cài đặt) — hộp hỏi hiện ở đây
    private Runnable listener;          // báo màn Cài đặt cập nhật dòng trạng thái / chữ trên nút

    /** Màn khác (Cài đặt…) đang mở: hộp hỏi + màn hình cài hiện trên màn đó; l = gọi lại mỗi khi trạng thái đổi */
    void attach(Activity act, Runnable l) { front = act; listener = l; }
    void detach(Activity act) {
        if (front == act) { front = null; listener = null; }
        // hộp hỏi đang mở trên màn sắp đóng → đóng luôn (nếu không, cờ dialogOpen kẹt lại và app không hỏi được nữa)
        if (shownOn == act && shown != null) { try { shown.dismiss(); } catch (Exception e) {} shown = null; shownOn = null; dialogOpen = false; }
    }
    private AlertDialog shown;
    private Activity shownOn;
    private void show(AlertDialog d) {
        shown = d; shownOn = ui();
        d.show();
    }
    private Activity ui() { return front != null && !front.isFinishing() ? front : a; }
    /** Đã tải xong + kiểm tra xong bản mới, bấm là cài được */
    boolean isReady() { return ready != null && ready.exists(); }
    String readyName() { return latest != null ? latest.optString("versionName") : ""; }
    private void changed() {
        a.runOnUiThread(new Runnable() { public void run() { Runnable l = listener; if (l != null) try { l.run(); } catch (Exception e) {} } });
    }

    Updater(Activity a, String app, Host host) { this.a = a; this.app = app; this.host = host; }

    private android.content.SharedPreferences sp() { return a.getSharedPreferences("app_cap_nhat", 0); }

    /** Tự kiểm tra mỗi 6 giờ: lần đầu chạy lúc tròn 6 giờ kể từ lần kiểm tra trước (ít nhất 20 giây sau khi mở app) */
    void start() {
        // 1.7.8: MỖI LẦN MỞ APP đều kiểm tra (sau FIRST — app đã chạy ổn định), rồi 6 giờ / lần nếu app mở lâu
        h.postDelayed(new Runnable() { public void run() { check(false); h.postDelayed(this, EVERY); } }, FIRST);
        if (sp().getLong("last", 0) > 0) status = "Lần kiểm tra trước: " + hm(sp().getLong("last", 0)) + " · kiểm tra tự động mỗi 6 giờ";
        restore();
    }

    /** Lần trước đã tải sẵn bản mới mà người dùng bấm "Để sau": mở app lần này nhắc lại ngay (không chờ đủ 6 giờ) */
    private void restore() {
        new Thread(new Runnable() { public void run() {
            try {
                String s = sp().getString("latest", "");
                if (s.length() == 0) return;
                JSONObject j = new JSONObject(s);
                if (j.optInt("versionCode") <= myCode()) { sp().edit().remove("latest").apply(); return; }
                latest = j;
                status = "Có bản mới " + j.optString("versionName") + " (đã tìm thấy lúc " + hm(sp().getLong("last", 0)) + ")";
                ready = download(j);    // APK đã có sẵn thì chỉ kiểm tra lại mã + khoá ký, không tải lại
                status = "Bản mới " + j.optString("versionName") + " đã tải xong — sẵn sàng cập nhật";
                host.log("[Cập nhật] Bản mới " + j.optString("versionName") + " đã tải sẵn từ lần trước (sẽ hỏi lại khi kiểm tra)");
                changed();
            } catch (Exception e) { host.log("[Cập nhật] Nhắc lại bản đã tải lỗi: " + e); }
        }}).start();
    }

    /** Gọi ở onResume của Activity: vừa cho phép cài từ nguồn không rõ → mở màn hình cài luôn */
    void onResume() {
        if (waitPerm && ready != null && canInstall()) { waitPerm = false; install(); }
        else if (ready != null && (!askedThisRun || mandatory())) h.postDelayed(new Runnable() { public void run() { prompt(); } }, 3000);
        else if (latest != null && ready == null && mandatory()) h.postDelayed(new Runnable() { public void run() { askedThisRun = false; notifyOnly(null); } }, 3000);
    }

    String status() { return status; }

    int myCode() {
        try { return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionCode; } catch (Exception e) { return 0; }
    }
    String myName() {
        try { return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }

    /** manual = người dùng bấm "Kiểm tra cập nhật" (báo kết quả cả khi không có bản mới, hỏi ngay kể cả đã bấm "Để sau") */
    void check(final boolean manual) {
        if (checking) { if (manual) toast("Đang kiểm tra cập nhật…"); return; }
        if (manual) { askedThisRun = false; toast("Đang kiểm tra bản mới…"); }
        checking = true;
        if (!isReady()) { status = "Đang kiểm tra bản mới…"; changed(); }
        new Thread(new Runnable() { public void run() {
            try {
                JSONObject j = new JSONObject(get(BASE + app + "/latest.json?t=" + System.currentTimeMillis()));
                lastAt = System.currentTimeMillis();
                sp().edit().putLong("last", lastAt).apply();
                int code = j.optInt("versionCode"), mine = myCode();
                String name = j.optString("versionName");
                if (code <= mine) {
                    status = "Đang dùng bản mới nhất " + myName() + " (kiểm tra lúc " + hm(lastAt) + ")";
                    host.log("[Cập nhật] Đang dùng bản mới nhất " + myName() + " (trên mạng: " + name + ")");
                    ready = null; latest = null; sp().edit().remove("latest").apply();
                    if (manual) toast("Đang dùng bản mới nhất " + myName());
                    return;
                }
                latest = j;
                sp().edit().putString("latest", j.toString()).apply();
                host.log("[Cập nhật] Có bản mới " + name + " (đang dùng " + myName() + ") → tải APK");
                status = "Có bản mới " + name + " — đang tải…";
                changed();
                File f = download(j);
                ready = f;
                status = "Bản mới " + name + " đã tải xong — sẵn sàng cập nhật";
                host.log("[Cập nhật] Đã tải + kiểm tra xong " + name + " (" + f.length() / 1024 + " KB)");
                a.runOnUiThread(new Runnable() { public void run() { prompt(); } });
            } catch (final Exception e) {
                host.log("[Cập nhật] Lỗi: " + e);
                if (isReady()) {
                    // mất mạng nhưng bản mới đã tải sẵn từ trước: vẫn cho cài
                    status = "Bản mới " + readyName() + " đã tải xong — sẵn sàng cập nhật";
                    a.runOnUiThread(new Runnable() { public void run() { prompt(); } });
                } else if (latest != null && ready == null) {
                    // không tự tải được: vẫn báo có bản mới (người dùng mở link tải bằng trình duyệt)
                    status = "Có bản mới " + latest.optString("versionName") + " nhưng chưa tải được: " + e.getMessage();
                    a.runOnUiThread(new Runnable() { public void run() { notifyOnly(e.getMessage()); } });
                } else {
                    status = "Không kiểm tra được (" + e.getMessage() + ")";
                    if (manual) toast("Không kiểm tra được cập nhật: " + e.getMessage());
                }
            } finally { checking = false; changed(); }
        }}).start();
    }

    private File download(JSONObject j) throws Exception {
        File dir = a.getExternalFilesDir("update");
        if (dir == null) dir = new File(a.getFilesDir(), "update");
        dir.mkdirs();
        File f = new File(dir, app + "-" + j.optInt("versionCode") + ".apk");
        String want = j.optString("sha256").toLowerCase(Locale.ROOT);
        // dọn APK cũ (bản đã cài / bản tải dở khác)
        File[] old = dir.listFiles();
        if (old != null) for (File o : old) if (!o.getName().equals(f.getName())) o.delete();
        if (!(f.exists() && want.length() == 64 && want.equals(sha256(f)))) {
            File tmp = new File(dir, f.getName() + ".part");
            HttpURLConnection c = open(j.getString("apk"));
            InputStream in = c.getInputStream();
            OutputStream out = new FileOutputStream(tmp);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.close(); in.close(); c.disconnect();
            if (want.length() == 64 && !want.equals(sha256(tmp))) { tmp.delete(); throw new Exception("APK tải về sai mã kiểm tra (SHA-256)"); }
            if (f.exists()) f.delete();
            if (!tmp.renameTo(f)) throw new Exception("không lưu được APK");
        }
        // phải là CÙNG app, ký CÙNG khoá, số phiên bản lớn hơn
        PackageManager pm = a.getPackageManager();
        @SuppressWarnings("deprecation")
        PackageInfo pi = pm.getPackageArchiveInfo(f.getPath(), PackageManager.GET_SIGNATURES);
        if (pi == null) { f.delete(); throw new Exception("APK hỏng"); }
        if (!a.getPackageName().equals(pi.packageName)) { f.delete(); throw new Exception("APK không phải của app này (" + pi.packageName + ")"); }
        if (pi.versionCode <= myCode()) { f.delete(); throw new Exception("APK không mới hơn bản đang cài"); }
        @SuppressWarnings("deprecation")
        Signature[] mine = pm.getPackageInfo(a.getPackageName(), PackageManager.GET_SIGNATURES).signatures;
        if (pi.signatures == null || pi.signatures.length == 0 || !pi.signatures[0].equals(mine[0])) { f.delete(); throw new Exception("APK ký bằng khoá khác — từ chối"); }
        return f;
    }

    boolean mandatory() { return latest != null && latest.optBoolean("mandatory", false); }

    /** Hỏi cài (lúc rảnh). Bắt buộc: không có "Để sau", không tắt được, hỏi lại mỗi lần quay lại app */
    void prompt() {
        if (ready == null || latest == null || dialogOpen || ui().isFinishing()) return;
        boolean must = mandatory();
        if (host.busy()) { h.postDelayed(new Runnable() { public void run() { prompt(); } }, 60000); return; }   // kể cả bắt buộc: không cắt ngang lúc đang phát / đang hát
        if (askedThisRun && !must) return;
        askedThisRun = true;
        dialogOpen = true;
        String notes = latest.optString("notes");
        AlertDialog.Builder b = new AlertDialog.Builder(ui())
            .setTitle((must ? "Cần cập nhật bản " : "Có bản cập nhật ") + latest.optString("versionName"))
            .setMessage("Đang dùng: " + myName() + "\n\n" + (notes.length() > 0 ? notes + "\n\n" : "")
                + (must ? "Đây là bản cập nhật BẮT BUỘC — cần cài để tiếp tục dùng app.\n\n" : "")
                + "Bản mới đã tải sẵn. Bấm \"Cập nhật ngay\" rồi chọn \"Cập nhật\" / \"Cài đặt\" trên màn hình của Android.")
            .setPositiveButton("Cập nhật ngay", new DialogInterface.OnClickListener() { public void onClick(DialogInterface di, int w) { install(); } });
        if (must) b.setCancelable(false);
        else b.setNegativeButton("Để sau", new DialogInterface.OnClickListener() { public void onClick(DialogInterface di, int w) {
            host.log("[Cập nhật] Người dùng chọn Để sau (nhắc lại lần mở app sau; trong Cài đặt bấm \"Cập nhật ngay\" lúc nào cũng được)");
        }});
        AlertDialog d = b.create();
        if (must) d.setCanceledOnTouchOutside(false);
        d.setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface di) { dialogOpen = false; shown = null; shownOn = null; } });
        show(d);
        try { d.getButton(DialogInterface.BUTTON_POSITIVE).requestFocus(); } catch (Exception e) {}
    }

    /** Không tự tải được: chỉ thông báo có bản mới, kèm nút mở trang tải */
    private void notifyOnly(String why) {
        final boolean must = mandatory();
        if (latest == null || dialogOpen || ui().isFinishing() || (askedThisRun && !must)) return;
        if (host.busy()) { h.postDelayed(new Runnable() { public void run() { notifyOnly(null); } }, 60000); return; }
        askedThisRun = true;
        dialogOpen = true;
        final String url = latest.optString("page", latest.optString("apk"));
        AlertDialog.Builder b = new AlertDialog.Builder(ui())
            .setTitle((must ? "Cần cập nhật bản " : "Có bản cập nhật ") + latest.optString("versionName"))
            .setMessage("Đang dùng: " + myName() + "\n\n" + latest.optString("notes") + "\n\nApp chưa tự tải được bản mới"
                + (why != null ? " (" + why + ")" : "") + ". Bấm \"Mở trang tải\" để tải APK bằng trình duyệt rồi cài.")
            .setPositiveButton("Mở trang tải", new DialogInterface.OnClickListener() { public void onClick(DialogInterface di, int w) {
                try { ui().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception e) { toast("Không mở được trình duyệt"); }
            }});
        if (must) b.setCancelable(false); else b.setNegativeButton("Để sau", null);
        AlertDialog d = b.create();
        d.setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface di) { dialogOpen = false; shown = null; shownOn = null; } });
        show(d);
    }

    /** Android 8+: app phải được phép "cài ứng dụng không rõ nguồn gốc" (gọi qua reflection vì build bằng API 23) */
    boolean canInstall() {
        if (Build.VERSION.SDK_INT < 26) return true;
        try { return (Boolean) PackageManager.class.getMethod("canRequestPackageInstalls").invoke(a.getPackageManager()); }
        catch (Throwable e) { return true; }
    }

    void install() {
        if (ready == null || !ready.exists()) { toast("Chưa có bản cập nhật đã tải"); return; }
        if (!canInstall()) {
            waitPerm = true;
            host.log("[Cập nhật] Cần cho phép cài từ nguồn không rõ → mở màn hình cho phép");
            toast("Bật \"Cho phép từ nguồn này\" cho app rồi bấm Quay lại — app sẽ mở màn hình cập nhật");
            try { ui().startActivity(new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES", Uri.parse("package:" + a.getPackageName()))); }
            catch (Exception e) {
                try { ui().startActivity(new Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)); } catch (Exception x) {}
            }
            return;
        }
        try {
            Uri u = Build.VERSION.SDK_INT >= 24 ? Uri.parse("content://" + a.getPackageName() + ".update/" + ready.getName()) : Uri.fromFile(ready);
            UpdateProvider.file = ready;
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(u, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            ui().startActivity(i);
            host.log("[Cập nhật] Mở màn hình cài " + (latest != null ? latest.optString("versionName") : ""));
        } catch (Exception e) {
            host.log("[Cập nhật] Không mở được màn hình cài: " + e);
            askedThisRun = false;
            notifyOnly(e.getMessage());
        }
    }

    // ---------- tiện ích ----------
    private void toast(final String m) {
        a.runOnUiThread(new Runnable() { public void run() { android.widget.Toast.makeText(ui(), m, android.widget.Toast.LENGTH_LONG).show(); } });
    }
    private static String hm(long t) { return new SimpleDateFormat("HH:mm dd/MM", Locale.ROOT).format(new Date(t)); }

    private static HttpURLConnection open(String url) throws Exception {
        // tự đi theo chuyển hướng (github.com/releases/download → máy chủ tải của GitHub)
        for (int k = 0; k < 6; k++) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "AppCapNhat/1.0 (Android)");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
                url = new URL(new URL(url), c.getHeaderField("Location")).toString();
                c.disconnect();
                continue;
            }
            if (code != 200) { c.disconnect(); throw new Exception("máy chủ trả mã " + code); }
            return c;
        }
        throw new Exception("chuyển hướng quá nhiều lần");
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = open(url);
        InputStream in = c.getInputStream();
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        in.close(); c.disconnect();
        return o.toString("UTF-8");
    }

    static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream in = new FileInputStream(f);
        byte[] b = new byte[65536];
        int n;
        while ((n = in.read(b)) > 0) md.update(b, 0, n);
        in.close();
        StringBuilder s = new StringBuilder();
        for (byte x : md.digest()) s.append(String.format(Locale.ROOT, "%02x", x & 0xff));
        return s.toString();
    }
}
