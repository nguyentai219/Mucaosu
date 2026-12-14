package io.github.nguyentai219.mucaosupro;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.print.PrintManager;
import android.provider.Settings;
import android.util.Base64;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Mủ Cao Su Pro — APK BẢN ĐẦY ĐỦ: toàn bộ app web (index.html, game, logo...) nằm sẵn trong APK (thư mục assets/Mucaosu),
 * chạy trong WebView kể cả khi mất mạng. Trang được phục vụ ở địa chỉ https://appassets.androidplatform.net/Mucaosu/
 * (địa chỉ Android dành riêng cho nội dung trong APK — không ra mạng) để có nguồn gốc https: lưu dữ liệu (localStorage),
 * gọi Supabase như bản web. Bản mới của app đến qua TỰ CẬP NHẬT (Updater, repo App-cap-nhat, mã app "mu-cao-su").
 * Cầu nối window.MCSAndroid: mã máy theo ANDROID_ID, tên máy, cập nhật app, chia sẻ / lưu / in file, xoay ngang cho game.
 */
public class MainActivity extends Activity {
    static final String HOST = "appassets.androidplatform.net";
    static final String START = "https://" + HOST + "/Mucaosu/index.html";
    static final String SUPABASE_CDN = "https://cdn.jsdelivr.net/npm/@supabase/supabase-js@2.117.3/dist/umd/supabase.js";
    static final int REQ_FILE = 11, REQ_SAVE = 12;

    WebView web;
    Updater updater;
    final Handler h = new Handler();
    volatile boolean busy;
    private ValueCallback<Uri[]> fileCb;
    private Uri camUri;
    private byte[] pendingSave;
    static final List<String> LOG = new ArrayList<String>();

    static void log(String m) {
        synchronized (LOG) {
            LOG.add(new SimpleDateFormat("dd/MM HH:mm:ss", Locale.ROOT).format(new Date()) + " " + m);
            while (LOG.size() > 300) LOG.remove(0);
        }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        web.setBackgroundColor(Color.TRANSPARENT);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);
        s.setSupportMultipleWindows(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        web.addJavascriptInterface(new Bridge(), "MCSAndroid");
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        web.setDownloadListener(new android.webkit.DownloadListener() {
            public void onDownloadStart(String url, String ua, String cd, String mime, long len) { openExternal(url); }
        });
        if (b != null) web.restoreState(b); else web.loadUrl(START);

        updater = new Updater(this, "mu-cao-su", new Updater.Host() {
            public boolean busy() { return busy; }
            public void log(String m) { MainActivity.log(m); }
        });
        updater.attach(this, new Runnable() { public void run() { js("window.mcsApkUpdateChanged&&mcsApkUpdateChanged()"); } });
        updater.start();
        // "bận" = đang nhập liệu dở / đang chơi game (_dangRanh() của trang) → chưa hỏi cập nhật
        h.postDelayed(new Runnable() { public void run() {
            try {
                web.evaluateJavascript("(function(){try{return typeof _dangRanh==='function'&&!_dangRanh()}catch(e){return false}})()",
                    new ValueCallback<String>() { public void onReceiveValue(String v) { busy = "true".equals(v); } });
            } catch (Exception e) {}
            h.postDelayed(this, 5000);
        }}, 5000);
        log("[App] Mở app " + appInfo());
    }

    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); web.saveState(o); }
    @Override protected void onResume() { super.onResume(); web.onResume(); if (updater != null) updater.onResume(); }
    @Override protected void onPause() { super.onPause(); web.onPause(); }
    @Override protected void onDestroy() { h.removeCallbacksAndMessages(null); try { web.destroy(); } catch (Exception e) {} super.onDestroy(); }

    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else moveTaskToBack(true);   // giữ app chạy nền như bản web (không mất trang đang mở)
    }

    void js(final String code) {
        runOnUiThread(new Runnable() { public void run() { try { web.evaluateJavascript(code, null); } catch (Exception e) {} } });
    }

    String appInfo() {
        try {
            android.content.pm.PackageInfo p = getPackageManager().getPackageInfo(getPackageName(), 0);
            return p.versionName + " (" + p.versionCode + ") · " + Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE + " · WebView " + webViewVer();
        } catch (Exception e) { return "?"; }
    }
    static String webViewVer() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                Object p = WebView.class.getMethod("getCurrentWebViewPackage").invoke(null);
                if (p != null) return (String) p.getClass().getField("versionName").get(p);
            }
        } catch (Throwable e) {}
        return "?";
    }

    void openExternal(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (Exception e) { Toast.makeText(this, "Không mở được: " + url, Toast.LENGTH_LONG).show(); }
    }

    // ---------- phục vụ trang từ assets ----------
    static final Map<String, String> MIME = new HashMap<String, String>();
    static {
        MIME.put("html", "text/html"); MIME.put("js", "application/javascript"); MIME.put("json", "application/json");
        MIME.put("css", "text/css"); MIME.put("png", "image/png"); MIME.put("jpg", "image/jpeg"); MIME.put("svg", "image/svg+xml");
        MIME.put("webp", "image/webp"); MIME.put("ico", "image/x-icon"); MIME.put("mp3", "audio/mpeg"); MIME.put("wav", "audio/wav");
        MIME.put("ogg", "audio/ogg"); MIME.put("woff2", "font/woff2");
    }
    WebResourceResponse asset(String path) {
        try {
            if (path.contains("..")) return notFound();
            String ext = path.contains(".") ? path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
            String mime = MIME.containsKey(ext) ? MIME.get(ext) : MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            InputStream in = getAssets().open(path);
            WebResourceResponse r = new WebResourceResponse(mime != null ? mime : "application/octet-stream", "UTF-8", in);
            Map<String, String> hd = new HashMap<String, String>();
            hd.put("Cache-Control", "no-cache"); hd.put("Access-Control-Allow-Origin", "*");
            r.setResponseHeaders(hd);
            return r;
        } catch (Exception e) { return notFound(); }
    }
    static WebResourceResponse notFound() {
        WebResourceResponse r = new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
        r.setStatusCodeAndReasonPhrase(404, "Not Found");
        return r;
    }

    class Client extends WebViewClient {
        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
            Uri u = req.getUrl();
            if (HOST.equals(u.getHost())) {
                String p = u.getPath() == null ? "" : u.getPath();
                if (p.startsWith("/")) p = p.substring(1);
                if (p.endsWith("/")) p += "index.html";
                return asset(p);
            }
            if (u.toString().startsWith(SUPABASE_CDN)) return asset("lib/supabase.js");   // thư viện Supabase có sẵn trong APK (không cần mạng)
            return null;
        }
        // (bản String: Android 24+ vẫn gọi hàm này khi app không ghi đè bản WebResourceRequest; build bằng API 23)
        @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
            Uri u = Uri.parse(url);
            if (HOST.equals(u.getHost())) return false;
            if (!"http".equals(u.getScheme()) && !"https".equals(u.getScheme()) && !"intent".equals(u.getScheme())
                && !"tel".equals(u.getScheme()) && !"mailto".equals(u.getScheme()) && !"zalo".equals(u.getScheme())) return true;
            openExternal(u.toString());   // link ra ngoài (Drive, Zalo, trang web...) → mở bằng trình duyệt / app tương ứng
            return true;
        }
        @Override public void onPageFinished(WebView v, String url) { v.setBackgroundColor(Color.WHITE); }
    }

    class Chrome extends WebChromeClient {
        @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
            if (fileCb != null) fileCb.onReceiveValue(null);
            fileCb = cb;
            Intent pick = p.createIntent();
            boolean img = false;
            for (String t : p.getAcceptTypes()) if (t != null && t.startsWith("image")) img = true;
            if (p.isCaptureEnabled() && img) {
                try {
                    File d = new File(getCacheDir(), "cam"); d.mkdirs();
                    String name = "anh-" + System.currentTimeMillis() + ".jpg";
                    camUri = FileProvider2.uri(MainActivity.this, "cam", name);
                    Intent cam = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, camUri)
                        .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    cam.setClipData(ClipData.newRawUri("", camUri));
                    startActivityForResult(cam, REQ_FILE);
                    return true;
                } catch (Exception e) { camUri = null; log("[Ảnh] Không mở được máy ảnh: " + e); }
            }
            try { camUri = null; startActivityForResult(pick, REQ_FILE); }
            catch (Exception e) { fileCb = null; Toast.makeText(MainActivity.this, "Không mở được chọn file", Toast.LENGTH_LONG).show(); return false; }
            return true;
        }
        @Override public boolean onConsoleMessage(android.webkit.ConsoleMessage m) {
            if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) log("[JS] " + m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
            return false;
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_FILE) {
            ValueCallback<Uri[]> cb = fileCb; fileCb = null;
            if (cb == null) return;
            Uri[] r = null;
            if (res == RESULT_OK) {
                if (camUri != null) r = new Uri[] { camUri };
                else if (data != null) {
                    if (data.getClipData() != null) {
                        r = new Uri[data.getClipData().getItemCount()];
                        for (int i = 0; i < r.length; i++) r[i] = data.getClipData().getItemAt(i).getUri();
                    } else if (data.getData() != null) r = new Uri[] { data.getData() };
                }
            }
            camUri = null;
            cb.onReceiveValue(r);
        } else if (req == REQ_SAVE) {
            byte[] bytes = pendingSave; pendingSave = null;
            if (res != RESULT_OK || data == null || data.getData() == null || bytes == null) return;
            try {
                OutputStream o = getContentResolver().openOutputStream(data.getData());
                o.write(bytes); o.close();
                Toast.makeText(this, "✅ Đã lưu file", Toast.LENGTH_SHORT).show();
            } catch (Exception e) { log("[Lưu file] " + e); Toast.makeText(this, "❌ Không lưu được file: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
        }
    }

    static String safeName(String n) {
        n = n == null ? "" : n.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_").trim();
        return n.length() == 0 ? "file" : (n.length() > 120 ? n.substring(n.length() - 120) : n);
    }

    void setLandscape(boolean on) {
        setRequestedOrientation(on ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        View d = getWindow().getDecorView();
        if (on) {
            d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            d.setSystemUiVisibility(0);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    /** Cầu nối cho trang web: window.MCSAndroid.* (mọi hàm chạy trên luồng nền của WebView) */
    class Bridge {
        @JavascriptInterface public String deviceFp() {
            try {
                String id = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
                if (id == null || id.length() == 0) id = "x";
                byte[] d = MessageDigest.getInstance("SHA-256").digest(("mcs|" + id).getBytes("UTF-8"));
                long v = 0; for (int i = 0; i < 8; i++) v = (v << 8) | (d[i] & 0xff);
                return "a" + Long.toString(v & Long.MAX_VALUE, 36);
            } catch (Exception e) { return ""; }
        }
        @JavascriptInterface public String deviceName() { return Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE; }
        @JavascriptInterface public String appInfo() { return MainActivity.this.appInfo(); }
        @JavascriptInterface public String updateStatus() { return updater != null ? updater.status() : ""; }
        @JavascriptInterface public String updateReady() { return updater != null && updater.isReady() ? updater.readyName() : ""; }
        @JavascriptInterface public void checkUpdate() {
            runOnUiThread(new Runnable() { public void run() { if (updater != null) { if (updater.isReady()) updater.install(); else updater.check(true); } } });
        }
        @JavascriptInterface public String nativeLog() {
            StringBuilder sb = new StringBuilder();
            synchronized (LOG) { for (int i = LOG.size() - 1; i >= 0; i--) sb.append(LOG.get(i)).append('\n'); }
            return sb.toString();
        }
        @JavascriptInterface public void copyText(final String t) {
            runOnUiThread(new Runnable() { public void run() {
                ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Mủ Cao Su", t));
            }});
        }
        @JavascriptInterface public void shareFile(String name, String mime, String b64, final String title, final String text) {
            try {
                File d = new File(getCacheDir(), "share"); d.mkdirs();
                File[] old = d.listFiles(); if (old != null) for (File f : old) if (System.currentTimeMillis() - f.lastModified() > 3600000) f.delete();
                String n = safeName(name);
                FileOutputStream o = new FileOutputStream(new File(d, n)); o.write(Base64.decode(b64, Base64.DEFAULT)); o.close();
                final Uri u = FileProvider2.uri(MainActivity.this, "share", n);
                final String m = mime == null || mime.length() == 0 ? "application/octet-stream" : mime;
                runOnUiThread(new Runnable() { public void run() {
                    Intent i = new Intent(Intent.ACTION_SEND).setType(m).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    if (text != null && text.length() > 0) i.putExtra(Intent.EXTRA_TEXT, text);
                    if (title != null && title.length() > 0) i.putExtra(Intent.EXTRA_SUBJECT, title);
                    i.setClipData(ClipData.newRawUri("", u));
                    startActivity(Intent.createChooser(i, title == null || title.length() == 0 ? "Chia sẻ" : title));
                }});
            } catch (Exception e) { log("[Chia sẻ] " + e); }
        }
        @JavascriptInterface public void shareText(final String title, final String text) {
            runOnUiThread(new Runnable() { public void run() {
                Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(i, title == null || title.length() == 0 ? "Chia sẻ" : title));
            }});
        }
        @JavascriptInterface public void print(final String name) {
            runOnUiThread(new Runnable() { public void run() {
                try {
                    PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
                    String n = safeName(name);
                    pm.print(n, web.createPrintDocumentAdapter(n), null);
                } catch (Exception e) { log("[In] " + e); Toast.makeText(MainActivity.this, "❌ Không mở được hộp thoại in", Toast.LENGTH_LONG).show(); }
            }});
        }
        @JavascriptInterface public void saveFile(final String name, final String mime, String b64) {
            try {
                pendingSave = Base64.decode(b64, Base64.DEFAULT);
                runOnUiThread(new Runnable() { public void run() {
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(mime == null || mime.length() == 0 ? "application/octet-stream" : mime).putExtra(Intent.EXTRA_TITLE, safeName(name));
                    try { startActivityForResult(i, REQ_SAVE); } catch (Exception e) { log("[Lưu file] " + e); }
                }});
            } catch (Exception e) { log("[Lưu file] " + e); }
        }
        @JavascriptInterface public void setLandscape(final boolean on) {
            runOnUiThread(new Runnable() { public void run() { MainActivity.this.setLandscape(on); } });
        }
    }
}
