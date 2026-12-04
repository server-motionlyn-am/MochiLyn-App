package mochilynapp.com;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Message;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * MochiLyn App: membungkus website (folder web/) dalam WebView.
 * Semua file situs ada di dalam APK, jadi aplikasi tetap jalan walau domain sudah tidak aktif
 * (fitur yang butuh Supabase / layanan lain tetap perlu internet).
 */
public class MainActivity extends Activity {
    static final String HOST = "appassets.androidplatform.net";
    static final String ORIGIN = "https://" + HOST;
    static final String START_URL = ORIGIN + "/";

    private static final int REQ_STARTUP = 11;
    private static final int REQ_MIC = 12;
    private static final int REQ_FILE = 13;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;

    private FrameLayout root;
    private WebView web;
    private WebViewAssetLoader loader;
    private SiteChrome chrome;

    private ValueCallback<Uri[]> filePathCallback;
    private PermissionRequest pendingMic;
    private String[] pendingMicRes;

    private View customView;
    private WebChromeClient.CustomViewCallback customCb;

    private long lastBack;
    private boolean askedAllFilesThisRun;
    private boolean docStartOk;
    private String injectJs = "";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService upd = Executors.newSingleThreadExecutor();
    private final AtomicBoolean updBusy = new AtomicBoolean(false);
    private SiteUpdater updater;
    private final Map<String, FileSaver.Target> openFiles = new HashMap<>();

    // ---------------------------------------------------------------- siklus hidup

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        updater = new SiteUpdater(this);
        loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/", new SitePathHandler(getAssets(), updater))
                .build();
        try {
            injectJs = readRaw(R.raw.ml_inject);
        } catch (Exception ignored) {
        }

        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF3A0F2E);
        setContentView(root);

        createWebView();
        if (b == null || web.restoreState(b) == null) web.loadUrl(START_URL);

        startupPermissions();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (web != null) web.saveState(out);
    }

    @Override
    protected void onDestroy() {
        io.shutdown();
        upd.shutdown();
        if (web != null) {
            root.removeView(web);
            web.destroy();
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (customView != null) {
            chrome.onHideCustomView();
            return;
        }
        if (web != null && web.canGoBack()) {
            web.goBack();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastBack < 2000) {
            super.onBackPressed();
        } else {
            lastBack = now;
            toast("Tekan sekali lagi untuk keluar");
        }
    }

    private String readRaw(int id) throws IOException {
        try (InputStream in = getResources().openRawResource(id);
             ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toString("UTF-8");
        }
    }

    // ---------------------------------------------------------------- WebView

    @SuppressLint("SetJavaScriptEnabled")
    private void createWebView() {
        web = new WebView(this);
        root.addView(web, 0, new FrameLayout.LayoutParams(MATCH, MATCH));
        configure(web);

        chrome = new SiteChrome();
        web.setWebViewClient(new SiteClient());
        web.setWebChromeClient(chrome);
        web.setDownloadListener(this::onDownload);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        installBridge();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configure(WebView w) {
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUserAgentString(s.getUserAgentString() + " MochiLynApp/0.9.2");
        w.setOverScrollMode(View.OVER_SCROLL_NEVER);
    }

    /** Jembatan JS -> aplikasi (hanya untuk origin aplikasi, bukan iframe pihak ketiga). */
    private void installBridge() {
        Set<String> origins = Collections.singleton(ORIGIN);
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web, "MochiLynAndroid", origins,
                    (view, message, sourceOrigin, isMainFrame, replyProxy) -> {
                        String d = message.getData();
                        if (d == null) return;
                        if (d.startsWith("U|")) {
                            if (isMainFrame) onUpdateMessage(d, replyProxy);
                        } else {
                            onBridgeMessage(d);
                        }
                    });
        }
        docStartOk = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT);
        if (docStartOk && !injectJs.isEmpty()) {
            WebViewCompat.addDocumentStartJavaScript(web, injectJs, origins);
        }
    }

    private class SiteClient extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            return loader.shouldInterceptRequest(r.getUrl());
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            if (!r.isForMainFrame()) return false;
            Uri u = r.getUrl();
            String sch = u.getScheme() == null ? "" : u.getScheme();
            if (sch.equals("https") && HOST.equals(u.getHost())) return false;
            if (sch.equals("blob") || sch.equals("about") || sch.equals("javascript") || sch.equals("data")) {
                return false;
            }
            openExternal(u);
            return true;
        }

        @Override
        public void onPageStarted(WebView v, String url, Bitmap favicon) {
            if (!docStartOk && v == web && url != null && url.startsWith(ORIGIN) && !injectJs.isEmpty()) {
                v.evaluateJavascript(injectJs, null);
            }
        }

        @Override
        public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
            if (v == web) {
                root.post(() -> {
                    root.removeView(web);
                    try {
                        web.destroy();
                    } catch (Exception ignored) {
                    }
                    createWebView();
                    web.loadUrl(START_URL);
                });
            }
            return true;
        }
    }

    private class SiteChrome extends WebChromeClient {
        // ---- mikrofon
        @Override
        public void onPermissionRequest(final PermissionRequest request) {
            runOnUiThread(() -> {
                Uri o = request.getOrigin();
                if (o == null || !HOST.equals(o.getHost())) {
                    request.deny();
                    return;
                }
                List<String> ok = new ArrayList<>();
                for (String r : request.getResources()) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) ok.add(r);
                }
                if (ok.isEmpty()) {
                    request.deny();
                    return;
                }
                String[] res = ok.toArray(new String[0]);
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    request.grant(res);
                } else {
                    if (pendingMic != null) pendingMic.deny();
                    pendingMic = request;
                    pendingMicRes = res;
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
                }
            });
        }

        @Override
        public void onPermissionRequestCanceled(PermissionRequest request) {
            if (pendingMic == request) {
                pendingMic = null;
                pendingMicRes = null;
            }
        }

        // ---- pilih file (foto, video, dll)
        @Override
        public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams params) {
            if (filePathCallback != null) filePathCallback.onReceiveValue(null);
            filePathCallback = cb;
            try {
                startActivityForResult(params.createIntent(), REQ_FILE);
            } catch (Exception e) {
                filePathCallback = null;
                cb.onReceiveValue(null);
                return false;
            }
            return true;
        }

        // ---- layar penuh (video / iframe / requestFullscreen)
        @Override
        public void onShowCustomView(View v, CustomViewCallback cb) {
            if (customView != null) {
                cb.onCustomViewHidden();
                return;
            }
            customView = v;
            customCb = cb;
            root.addView(v, new FrameLayout.LayoutParams(MATCH, MATCH));
            web.setVisibility(View.GONE);
            applyImmersive(true);
        }

        @Override
        public void onHideCustomView() {
            if (customView == null) return;
            root.removeView(customView);
            customView = null;
            web.setVisibility(View.VISIBLE);
            applyImmersive(false);
            if (customCb != null) customCb.onCustomViewHidden();
            customCb = null;
        }

        // ---- window.open
        @Override
        public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
            final WebView tmp = new WebView(MainActivity.this);
            tmp.setWebViewClient(new WebViewClient() {
                private boolean done;

                private void route(WebView v, String url) {
                    if (done) return;
                    done = true;
                    if (url != null) routeNewWindow(Uri.parse(url));
                    v.post(v::destroy);
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                    route(v, r.getUrl().toString());
                    return true;
                }

                @Override
                public void onPageStarted(WebView v, String url, Bitmap favicon) {
                    route(v, url);
                }
            });
            WebView.WebViewTransport t = (WebView.WebViewTransport) resultMsg.obj;
            t.setWebView(tmp);
            resultMsg.sendToTarget();
            return true;
        }

        // ---- dialog JS (alert / confirm / prompt)
        @Override
        public boolean onJsAlert(WebView v, String url, String msg, final JsResult r) {
            new AlertDialog.Builder(MainActivity.this)
                    .setMessage(msg)
                    .setPositiveButton("OK", (d, w) -> r.confirm())
                    .setOnCancelListener(d -> r.cancel())
                    .show();
            return true;
        }

        @Override
        public boolean onJsConfirm(WebView v, String url, String msg, final JsResult r) {
            new AlertDialog.Builder(MainActivity.this)
                    .setMessage(msg)
                    .setPositiveButton("OK", (d, w) -> r.confirm())
                    .setNegativeButton("Batal", (d, w) -> r.cancel())
                    .setOnCancelListener(d -> r.cancel())
                    .show();
            return true;
        }

        @Override
        public boolean onJsPrompt(WebView v, String url, String msg, String def, final JsPromptResult r) {
            final EditText et = new EditText(MainActivity.this);
            et.setText(def);
            new AlertDialog.Builder(MainActivity.this)
                    .setMessage(msg)
                    .setView(et)
                    .setPositiveButton("OK", (d, w) -> r.confirm(et.getText().toString()))
                    .setNegativeButton("Batal", (d, w) -> r.cancel())
                    .setOnCancelListener(d -> r.cancel())
                    .show();
            return true;
        }
    }

    private void applyImmersive(boolean on) {
        View dv = getWindow().getDecorView();
        if (on) {
            dv.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            dv.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    // ---------------------------------------------------------------- tautan & jendela baru

    private void openExternal(Uri u) {
        try {
            Intent i;
            if ("intent".equals(u.getScheme())) {
                i = Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME);
                i.addCategory(Intent.CATEGORY_BROWSABLE);
                i.setComponent(null);
                i.setSelector(null);
            } else {
                i = new Intent(Intent.ACTION_VIEW, u);
                i.addCategory(Intent.CATEGORY_BROWSABLE);
            }
            startActivity(i);
        } catch (Exception e) {
            toast("Tidak ada aplikasi untuk membuka tautan ini");
        }
    }

    private void routeNewWindow(Uri u) {
        String sch = u.getScheme() == null ? "" : u.getScheme();
        if (sch.equals("about") || sch.isEmpty()) return;
        if (sch.equals("blob") || HOST.equals(u.getHost())) showPopup(u.toString());
        else openExternal(u);
    }

    /** Jendela kecil dalam aplikasi (mis. pratinjau Live Code yang berupa blob:). */
    @SuppressLint("SetJavaScriptEnabled")
    private void showPopup(String url) {
        final WebView pw = new WebView(this);
        configure(pw);
        pw.setWebViewClient(new SiteClient());
        pw.setWebChromeClient(new WebChromeClient());

        final Dialog d = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout f = new FrameLayout(this);
        f.addView(pw, new FrameLayout.LayoutParams(MATCH, MATCH));
        Button x = new Button(this);
        x.setText("Tutup");
        f.addView(x, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END));
        x.setOnClickListener(v -> d.dismiss());
        d.setContentView(f);
        d.setOnDismissListener(di -> pw.destroy());
        d.show();
        pw.loadUrl(url);
    }

    // ---------------------------------------------------------------- unduhan

    private void onDownload(String url, String ua, String cd, String mime, long len) {
        if (url == null) return;
        maybeAskAllFiles();
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                toast("Perbarui Android System WebView agar bisa menyimpan file");
                return;
            }
            web.evaluateJavascript("window.__mlSave&&window.__mlSave(" + JSONObject.quote(url) + ",'')", null);
            return;
        }
        final String name = URLUtil.guessFileName(url, cd, mime);
        toast("Mengunduh " + name);
        new Thread(() -> httpDownload(url, ua, name, mime)).start();
    }

    private void httpDownload(String url, String ua, String name, String mimeIn) {
        HttpURLConnection c = null;
        FileSaver.Target t = null;
        String mime = mimeIn;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            c.setInstanceFollowRedirects(true);
            if (ua != null) c.setRequestProperty("User-Agent", ua);
            String ck = CookieManager.getInstance().getCookie(url);
            if (ck != null) c.setRequestProperty("Cookie", ck);
            int code = c.getResponseCode();
            if (code >= 400) throw new IOException("HTTP " + code);
            String ct = c.getContentType();
            if (ct != null && (mime == null || mime.isEmpty() || mime.equals("application/octet-stream"))) {
                mime = ct.split(";")[0].trim();
            }
            t = FileSaver.open(this, name, mime);
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) t.out.write(buf, 0, n);
            }
            FileSaver.finish(this, t);
            toast("Tersimpan: " + t.label);
        } catch (Exception e) {
            if (t != null) FileSaver.discard(this, t);
            toast("Gagal mengunduh: " + e.getMessage());
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Pesan dari JS (unduhan blob:/data:). Format: B|id|nama|mime, C|id|base64, E|id, F|id|pesan. */
    private void onBridgeMessage(final String d) {
        io.execute(() -> {
            String id = "";
            try {
                String[] p = d.split("\\|", 4);
                String cmd = p[0];
                id = p[1];
                switch (cmd) {
                    case "B": {
                        runOnUiThread(this::maybeAskAllFiles);
                        String name = URLDecoder.decode(p[2], "UTF-8");
                        String mime = p.length > 3 ? p[3] : "";
                        openFiles.put(id, FileSaver.open(this, name, mime));
                        break;
                    }
                    case "C": {
                        FileSaver.Target t = openFiles.get(id);
                        if (t != null) t.out.write(Base64.decode(p[2], Base64.DEFAULT));
                        break;
                    }
                    case "E": {
                        FileSaver.Target t = openFiles.remove(id);
                        if (t != null) {
                            FileSaver.finish(this, t);
                            toast("Tersimpan: " + t.label);
                        }
                        break;
                    }
                    case "F": {
                        FileSaver.Target t = openFiles.remove(id);
                        if (t != null) FileSaver.discard(this, t);
                        toast("Gagal menyimpan: " + URLDecoder.decode(p.length > 2 ? p[2] : "", "UTF-8"));
                        break;
                    }
                    default:
                        break;
                }
            } catch (Exception e) {
                FileSaver.Target t = openFiles.remove(id);
                if (t != null) FileSaver.discard(this, t);
                toast("Gagal menyimpan file: " + e.getMessage());
            }
        });
    }

    // ---------------------------------------------------------------- update isi website

    private void replyJs(final JavaScriptReplyProxy rp, final JSONObject j) {
        runOnUiThread(() -> {
            try {
                rp.postMessage(j.toString());
            } catch (Exception ignored) {
            }
        });
    }

    /** Perintah dari menu "Update aplikasi" di website. Format: U|status, U|update, U|force, U|domain|url, U|reset, U|reload. */
    private void onUpdateMessage(final String d, final JavaScriptReplyProxy rp) {
        upd.execute(() -> {
            String[] p = d.split("\\|", 3);
            String cmd = p.length > 1 ? p[1] : "";
            String arg = p.length > 2 ? p[2] : "";
            try {
                switch (cmd) {
                    case "status":
                        replyJs(rp, updater.status());
                        break;
                    case "domain":
                        updater.setBase(arg);
                        replyJs(rp, updater.status());
                        break;
                    case "reset":
                        if (updBusy.get()) throw new SiteUpdater.UpdateException("Update sedang berjalan.");
                        updater.reset();
                        replyJs(rp, updater.status());
                        break;
                    case "reload":
                        runOnUiThread(() -> {
                            if (web != null) {
                                web.clearCache(true);
                                web.reload();
                            }
                        });
                        break;
                    case "update":
                    case "force": {
                        if (!updBusy.compareAndSet(false, true)) {
                            throw new SiteUpdater.UpdateException("Update sedang berjalan.");
                        }
                        try {
                            JSONObject r = updater.update("force".equals(cmd), (text, pct) -> {
                                try {
                                    JSONObject j = new JSONObject();
                                    j.put("ev", "p");
                                    j.put("t", text);
                                    j.put("pc", pct);
                                    replyJs(rp, j);
                                } catch (Exception ignored) {
                                }
                            });
                            r.put("ev", "done");
                            replyJs(rp, r);
                        } finally {
                            updBusy.set(false);
                        }
                        break;
                    }
                    default:
                        break;
                }
            } catch (Exception e) {
                try {
                    JSONObject j = new JSONObject();
                    j.put("ev", "error");
                    j.put("msg", e.getMessage() == null ? e.toString() : e.getMessage());
                    replyJs(rp, j);
                } catch (Exception ignored) {
                }
            }
        });
    }

    // ---------------------------------------------------------------- izin

    private void startupPermissions() {
        SharedPreferences sp = getSharedPreferences("ml", MODE_PRIVATE);
        if (sp.getBoolean("perm_asked", false)) return;
        sp.edit().putBoolean("perm_asked", true).apply();

        List<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT <= 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            need.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_STARTUP);
        } else {
            maybeAskAllFiles();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == REQ_STARTUP) {
            maybeAskAllFiles();
        } else if (code == REQ_MIC) {
            PermissionRequest r = pendingMic;
            String[] res = pendingMicRes;
            pendingMic = null;
            pendingMicRes = null;
            if (r != null) {
                boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
                if (ok && res != null) r.grant(res);
                else r.deny();
            }
        }
    }

    /** Android 11+: folder Storage/MochiLynD butuh izin "Akses semua file". Ditanya sekali per sesi aplikasi. */
    private void maybeAskAllFiles() {
        if (Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager() || askedAllFilesThisRun) return;
        askedAllFilesThisRun = true;
        new AlertDialog.Builder(this)
                .setTitle("Izin penyimpanan")
                .setMessage("Agar hasil unduhan tersimpan di Storage/MochiLynD, aktifkan \"Akses semua file\" "
                        + "untuk MochiLyn App di layar berikutnya.\n\nTanpa izin ini, file disimpan di Download/MochiLynD.")
                .setPositiveButton("Buka pengaturan", (d, w) -> openAllFilesSettings())
                .setNegativeButton("Nanti", null)
                .show();
    }

    private void openAllFilesSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Exception ignored) {
                toast("Buka Pengaturan > Aplikasi > MochiLyn App > Izin");
            }
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_FILE) {
            Uri[] r = null;
            if (res == RESULT_OK) r = WebChromeClient.FileChooserParams.parseResult(res, data);
            if (filePathCallback != null) filePathCallback.onReceiveValue(r);
            filePathCallback = null;
        }
    }

    private void toast(final String m) {
        runOnUiThread(() -> Toast.makeText(MainActivity.this, m, Toast.LENGTH_LONG).show());
    }

    // ---------------------------------------------------------------- file situs dari assets

    /** Menyajikan isi folder web/ (assets) pada https://appassets.androidplatform.net/. */
    private static final class SitePathHandler implements WebViewAssetLoader.PathHandler {
        private final AssetManager assets;
        private final SiteUpdater updater;

        SitePathHandler(AssetManager assets, SiteUpdater updater) {
            this.assets = assets;
            this.updater = updater;
        }

        @Override
        public WebResourceResponse handle(String path) {
            try {
                String p = path == null ? "" : path;
                if (p.contains("..")) return notFound();
                if (p.isEmpty() || p.endsWith("/")) p = p + "index.html";

                InputStream in = tryOpen(p);
                if (in == null && p.indexOf('.', p.lastIndexOf('/') + 1) < 0) {
                    in = tryOpen(p + "/index.html");
                    if (in != null) p = p + "/index.html";
                }
                if (in == null) in = updater.lazyFetch(p);
                if (in == null) return notFound();

                String mime = mimeOf(p);
                boolean text = mime.startsWith("text/") || mime.contains("json") || mime.contains("xml")
                        || mime.contains("javascript");
                Map<String, String> h = new HashMap<>();
                h.put("Cache-Control", "no-cache");
                return new WebResourceResponse(mime, text ? "utf-8" : null, 200, "OK", h, in);
            } catch (Exception e) {
                return notFound();
            }
        }

        /** Urutan: file hasil update (storage aplikasi) -> file bawaan APK. */
        private InputStream tryOpen(String p) {
            try {
                File f = updater.overlayFile(p);
                if (f != null) return new FileInputStream(f);
            } catch (IOException ignored) {
            }
            // Mode "Ganti semua" dari owner: file yang tidak ada di versi baru memang dihapus.
            if (updater.hasOverlay() && updater.isReplace() && !SiteUpdater.isProtected(p)) return null;
            try {
                return assets.open(p, AssetManager.ACCESS_STREAMING);
            } catch (IOException e) {
                return null;
            }
        }

        private static WebResourceResponse notFound() {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found",
                    new HashMap<String, String>(), new ByteArrayInputStream(new byte[0]));
        }

        private static String mimeOf(String p) {
            String e = p.substring(p.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
            switch (e) {
                case "html":
                case "htm":
                    return "text/html";
                case "css":
                    return "text/css";
                case "js":
                case "mjs":
                    return "text/javascript";
                case "json":
                    return "application/json";
                case "webmanifest":
                    return "application/manifest+json";
                case "txt":
                    return "text/plain";
                case "svg":
                    return "image/svg+xml";
                case "png":
                    return "image/png";
                case "jpg":
                case "jpeg":
                    return "image/jpeg";
                case "gif":
                    return "image/gif";
                case "webp":
                    return "image/webp";
                case "ico":
                    return "image/x-icon";
                case "mp3":
                    return "audio/mpeg";
                case "ogg":
                    return "audio/ogg";
                case "wav":
                    return "audio/wav";
                case "mp4":
                    return "video/mp4";
                case "webm":
                    return "video/webm";
                case "woff":
                    return "font/woff";
                case "woff2":
                    return "font/woff2";
                case "ttf":
                    return "font/ttf";
                case "wasm":
                    return "application/wasm";
                default:
                    return "application/octet-stream";
            }
        }
    }
}
