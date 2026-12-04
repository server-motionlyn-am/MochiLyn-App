package mochilynapp.com;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Update isi website langsung dari domain (tanpa build APK baru).
 *
 * - Isi situs hasil update disimpan di storage privat aplikasi: /data/user/0/mochilynapp.com/files/site
 *   (tersembunyi, tidak terhapus kalau file manager dibersihkan; hilang hanya kalau "Hapus data" aplikasi).
 * - File bawaan APK (folder web/) tetap jadi cadangan. Ada folder "site" = dipakai lebih dulu.
 * - Sumber versi terbaru sama persis dengan yang dilihat pengunjung website:
 *     1) versi yang diaktifkan owner lewat menu update website (Supabase, tabel site_state / site_versions), atau
 *     2) kalau belum ada: file di hosting domain itu sendiri.
 * - Alamat domain bisa diubah di dialog update, atau lewat config.js website: APP_UPDATE_URL: 'https://domain-baru'.
 */
final class SiteUpdater {
    static final String DEFAULT_BASE = "https://www.hiurakyuu.web.id";

    private static final String PREF = "ml";
    private static final String PREF_BASE = "update_base";
    private static final Set<String> PROTECTED = new HashSet<>(Arrays.asList("sw.js", "updater.js"));
    private static final int THREADS = 6;
    private static final long MAX_FILE = 80L * 1024 * 1024;

    interface Progress {
        void on(String text, int percent);
    }

    static final class UpdateException extends Exception {
        UpdateException(String m) {
            super(m);
        }
    }

    private static final class Resp {
        int code;
        String etag;
        String type;
        byte[] body = new byte[0];
    }

    private static final class Entry {
        final boolean blob;
        final String hash;

        Entry(boolean blob, String hash) {
            this.blob = blob;
            this.hash = hash;
        }
    }

    private static final class Plan {
        String id;
        String label;
        String base;
        String sbUrl;
        boolean replace;
        boolean override;
        String note = "";
        final LinkedHashMap<String, Entry> files = new LinkedHashMap<>();
    }

    private final Context app;
    private final AssetManager assets;
    private final File root;
    private final File siteDir;
    private final File stateFile;
    private final Object lock = new Object();
    private final Set<String> missed = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private volatile JSONObject state;

    SiteUpdater(Context c) {
        app = c.getApplicationContext();
        assets = app.getAssets();
        root = app.getFilesDir();
        siteDir = new File(root, "site");
        stateFile = new File(root, "site-state.json");
        loadState();
    }

    // ---------------------------------------------------------------- status & pengaturan

    private void loadState() {
        state = null;
        try {
            if (stateFile.isFile() && siteDir.isDirectory()) {
                state = new JSONObject(new String(readAll(new FileInputStream(stateFile), 8L * 1024 * 1024), StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            state = null;
        }
    }

    boolean hasOverlay() {
        return state != null;
    }

    boolean isReplace() {
        JSONObject s = state;
        return s != null && s.optBoolean("replace", false);
    }

    static boolean isProtected(String p) {
        return PROTECTED.contains(p);
    }

    private SharedPreferences prefs() {
        return app.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    String getBase() {
        String b = prefs().getString(PREF_BASE, DEFAULT_BASE);
        return b == null || b.isEmpty() ? DEFAULT_BASE : b;
    }

    String setBase(String in) throws UpdateException {
        String b = normalizeBase(in);
        prefs().edit().putString(PREF_BASE, b).apply();
        return b;
    }

    static String normalizeBase(String in) throws UpdateException {
        String s = in == null ? "" : in.trim();
        if (s.isEmpty()) throw new UpdateException("Alamat website masih kosong.");
        if (!s.toLowerCase().startsWith("http://") && !s.toLowerCase().startsWith("https://")) s = "https://" + s;
        URL u;
        try {
            u = new URL(s);
        } catch (Exception e) {
            throw new UpdateException("Alamat website tidak valid.");
        }
        String host = u.getHost();
        if (host == null || host.isEmpty() || (host.indexOf('.') < 0 && !host.equals("localhost"))) {
            throw new UpdateException("Alamat website tidak valid.");
        }
        String path = u.getPath() == null ? "" : u.getPath();
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        if (path.endsWith("/index.html")) path = path.substring(0, path.length() - "/index.html".length());
        return u.getProtocol() + "://" + host + (u.getPort() > 0 ? ":" + u.getPort() : "") + path;
    }

    JSONObject status() {
        JSONObject j = new JSONObject();
        try {
            j.put("ev", "status");
            j.put("app", appVersion());
            j.put("base", getBase());
            j.put("bundled", bundledLabel());
            JSONObject s = state;
            j.put("installed", s != null);
            if (s != null) {
                j.put("label", s.optString("label", ""));
                j.put("at", s.optLong("at", 0));
            }
        } catch (Exception ignored) {
        }
        return j;
    }

    private String appVersion() {
        try {
            return app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    /** Label versi situs yang ikut di dalam APK (diambil dari sw.js bawaan). */
    private String bundledLabel() {
        try {
            String sw = new String(readAll(assets.open("sw.js"), 2L * 1024 * 1024), StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("const\\s+V\\s*=\\s*['\"]([^'\"]+)['\"]").matcher(sw);
            if (m.find()) return m.group(1);
        } catch (Exception ignored) {
        }
        return "";
    }

    /** Kembali memakai file bawaan APK. */
    void reset() {
        synchronized (lock) {
            deleteRec(siteDir);
            deleteRec(new File(root, "site_new"));
            deleteRec(new File(root, "site_old"));
            stateFile.delete();
            state = null;
            missed.clear();
        }
    }

    // ---------------------------------------------------------------- dipakai MainActivity saat menyajikan file

    static boolean safePath(String p) {
        return p != null && !p.isEmpty() && p.length() < 300 && !p.contains("..") && !p.contains("\\")
                && !p.contains("\0") && !p.startsWith("/") && !p.endsWith("/");
    }

    /** File hasil update untuk path ini, atau null. */
    File overlayFile(String p) {
        if (state == null || !safePath(p)) return null;
        File f = new File(siteDir, p);
        return f.isFile() ? f : null;
    }

    /**
     * File yang tidak ada di folder update dan tidak ada di APK (mis. file baru yang dipanggil kode terbaru):
     * ambil dari domain lalu simpan di folder update.
     */
    InputStream lazyFetch(String p) {
        JSONObject s = state;
        if (s == null || isReplace() || !safePath(p) || isProtected(p) || missed.contains(p)) return null;
        File tmp = null;
        try {
            String base = s.optString("base", getBase());
            File dst = new File(siteDir, p);
            tmp = new File(dst.getPath() + "." + System.nanoTime() + ".part");
            Resp r = fetchToFile(base + "/" + Uri.encode(p, "/"), tmp, null, 8000);
            if (r.code == 200 && !htmlMismatch(p, r.type)) {
                File parent = dst.getParentFile();
                if (parent != null) parent.mkdirs();
                if (tmp.renameTo(dst)) return new FileInputStream(dst);
            }
        } catch (Exception ignored) {
        }
        if (tmp != null) tmp.delete();
        missed.add(p);
        return null;
    }

    // ---------------------------------------------------------------- cek versi terbaru

    private Plan plan(String base, boolean allowHop) throws Exception {
        String cfg;
        try {
            cfg = fetchText(base + "/config.js");
        } catch (IOException e) {
            throw new UpdateException("Tidak bisa membuka " + base + " (" + e.getMessage() + "). Cek internet / alamat website.");
        }

        // Website boleh menunjuk domain baru lewat config.js: APP_UPDATE_URL: 'https://domain-baru'
        String hop = firstGroup(cfg, "APP_UPDATE_URL\\s*:\\s*['\"]([^'\"]*)['\"]");
        if (allowHop && hop != null && !hop.trim().isEmpty()) {
            String nb = null;
            try {
                nb = normalizeBase(hop);
            } catch (UpdateException ignored) {
            }
            if (nb != null && !nb.equalsIgnoreCase(base)) {
                try {
                    Plan p2 = plan(nb, false);
                    setBase(nb);
                    p2.note = "Alamat website otomatis pindah ke " + nb;
                    return p2;
                } catch (Exception ignored) {
                    // domain baru belum bisa dibuka: tetap pakai domain sekarang
                }
            }
        }

        // Tanda versi dari hosting: konstanta V di sw.js + sidik jari index.html
        String idx = fetchText(base + "/index.html");
        if (!idx.toLowerCase().contains("<html") && !idx.toLowerCase().contains("<!doctype")) {
            throw new UpdateException("index.html di " + base + " tidak terbaca sebagai halaman website.");
        }
        String sw = null;
        try {
            sw = fetchText(base + "/sw.js");
        } catch (Exception ignored) {
        }
        String v = sw == null ? null : firstGroup(sw, "const\\s+V\\s*=\\s*['\"]([^'\"]+)['\"]");
        String sig = (v == null ? "x" : v) + "." + sha1(idx.getBytes(StandardCharsets.UTF_8)).substring(0, 8);

        Plan pl = new Plan();
        pl.base = base;

        // Versi yang diaktifkan owner lewat menu update website (Supabase)
        String sbUrl = firstGroup(cfg, "SUPABASE_URL\\s*:\\s*['\"]([^'\"]+)['\"]");
        String sbKey = firstGroup(cfg, "SUPABASE_ANON_KEY\\s*:\\s*['\"]([^'\"]+)['\"]");
        if (sbUrl == null || sbKey == null) {
            String local = localConfig();
            if (sbUrl == null) sbUrl = firstGroup(local, "SUPABASE_URL\\s*:\\s*['\"]([^'\"]+)['\"]");
            if (sbKey == null) sbKey = firstGroup(local, "SUPABASE_ANON_KEY\\s*:\\s*['\"]([^'\"]+)['\"]");
        }
        long active = -1;
        JSONObject manifest = null;
        String label = null;
        if (sbUrl != null && sbKey != null && sbUrl.startsWith("https://")) {
            sbUrl = sbUrl.replaceAll("/+$", "");
            try {
                JSONArray st = sbGet(sbUrl, sbKey, "/rest/v1/site_state?id=eq.1&select=active_version");
                if (st.length() > 0 && !st.getJSONObject(0).isNull("active_version")) {
                    active = st.getJSONObject(0).getLong("active_version");
                }
                if (active >= 0) {
                    JSONArray vs = sbGet(sbUrl, sbKey, "/rest/v1/site_versions?id=eq." + active + "&select=label,manifest");
                    if (vs.length() > 0 && !vs.getJSONObject(0).isNull("manifest")) {
                        manifest = vs.getJSONObject(0).getJSONObject("manifest");
                        label = vs.getJSONObject(0).optString("label", "");
                    }
                }
            } catch (Exception e) {
                // Supabase tidak terjangkau / tabel belum ada: pakai hosting saja.
                // Kalau sebelumnya update lewat Supabase, jangan diam-diam turun ke versi lama.
                JSONObject s = state;
                if (s != null && s.optString("src").equals("sb")) {
                    throw new UpdateException("Server versi website (Supabase) tidak terjangkau: " + e.getMessage());
                }
                manifest = null;
            }
        }

        if (manifest != null) {
            pl.override = true;
            pl.sbUrl = sbUrl;
            JSONObject meta = manifest.optJSONObject("__meta__");
            pl.replace = meta != null && meta.optBoolean("replace", false);
            Iterator<String> it = manifest.keys();
            while (it.hasNext()) {
                String path = it.next();
                if (path.equals("__meta__")) continue;
                JSONObject en = manifest.optJSONObject(path);
                String h = en == null ? "" : en.optString("h", "");
                if (h.isEmpty() || !h.matches("[A-Za-z0-9_\\-]+") || !safePath(path) || isProtected(path)) continue;
                pl.files.put(path, new Entry(true, h));
            }
            if (!pl.files.containsKey("index.html")) {
                throw new UpdateException("Versi website di server tidak punya index.html.");
            }
            pl.id = "sb" + active + "/" + sig;
            pl.label = label == null || label.isEmpty() ? "Versi " + active : label;
        } else {
            pl.id = "host/" + sig;
            pl.label = v != null ? v : "hosting " + sig.substring(sig.length() - 8);
        }

        // File dari hosting: daftar = file bawaan APK + daftar sw.js + yang dipanggil index.html
        if (!pl.replace) {
            Set<String> cand = new LinkedHashSet<>();
            cand.add("index.html");
            walkAssets("", cand);
            if (sw != null) {
                String shell = firstGroup(sw, "const\\s+SHELL\\s*=\\s*\\[([^\\]]*)\\]");
                if (shell != null) {
                    Matcher q = Pattern.compile("'([^']+)'").matcher(shell);
                    while (q.find()) addPath(cand, q.group(1));
                }
            }
            Matcher r = Pattern.compile("(?:src|href)\\s*=\\s*[\"']([^\"'#?]+)").matcher(idx);
            while (r.find()) addPath(cand, r.group(1));
            for (String p : cand) {
                if (!pl.files.containsKey(p)) pl.files.put(p, new Entry(false, ""));
            }
        }
        pl.files.put("updater.js", new Entry(false, ""));
        pl.files.remove("sw.js");
        return pl;
    }

    private String localConfig() {
        try {
            File f = overlayFile("config.js");
            InputStream in = f != null ? new FileInputStream(f) : assets.open("config.js");
            return new String(readAll(in, 1024 * 1024), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private void walkAssets(String dir, Set<String> out) {
        try {
            String[] l = assets.list(dir);
            if (l == null) return;
            for (String n : l) {
                if (dir.isEmpty() && (n.equals("images") || n.equals("sounds") || n.equals("webkit") || n.equals("kioskmode"))) continue;
                String p = dir.isEmpty() ? n : dir + "/" + n;
                String[] sub = assets.list(p);
                if (sub != null && sub.length > 0) walkAssets(p, out);
                else addPath(out, p);
            }
        } catch (IOException ignored) {
        }
    }

    private static void addPath(Set<String> out, String raw) {
        if (raw == null) return;
        String p = raw.trim();
        while (p.startsWith("./")) p = p.substring(2);
        if (p.startsWith("/")) p = p.substring(1);
        String lower = p.toLowerCase();
        if (p.isEmpty() || lower.startsWith("http:") || lower.startsWith("https:") || lower.startsWith("data:")
                || lower.startsWith("mailto:") || lower.startsWith("javascript:") || lower.startsWith("blob:")
                || lower.startsWith("tel:") || p.startsWith("//") || p.contains(":")) return;
        if (!safePath(p) || p.equals("sw.js")) return;
        out.add(p);
    }

    // ---------------------------------------------------------------- pasang update

    /** Cek versi terbaru dan pasang kalau ada yang baru. force = unduh ulang semua walau versinya sama. */
    JSONObject update(boolean force, Progress pg) throws Exception {
        pg.on("Mengecek versi terbaru…", 3);
        Plan pl = plan(getBase(), true);

        JSONObject out = new JSONObject();
        out.put("label", pl.label);
        out.put("base", pl.base);
        out.put("note", pl.note);

        JSONObject cur = state;
        if (!force && cur != null && pl.id.equals(cur.optString("id"))) {
            out.put("upToDate", true);
            return out;
        }

        final File stage = new File(root, "site_new");
        deleteRec(stage);
        if (!stage.mkdirs()) throw new UpdateException("Tidak bisa menyiapkan folder penyimpanan di aplikasi.");

        final JSONObject prev = (cur != null && !force) ? cur.optJSONObject("files") : null;
        final int total = pl.files.size();
        final AtomicInteger done = new AtomicInteger();
        final Plan fp = pl;
        final Progress fpg = pg;
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<JSONObject>> fut = new ArrayList<>();
        try {
            for (Map.Entry<String, Entry> me : pl.files.entrySet()) {
                final String path = me.getKey();
                final Entry en = me.getValue();
                fut.add(pool.submit(new Callable<JSONObject>() {
                    @Override
                    public JSONObject call() throws Exception {
                        JSONObject m = fetchOne(fp, path, en, stage, prev);
                        int n = done.incrementAndGet();
                        fpg.on("Mengunduh file " + n + " / " + total, 5 + (int) (90L * n / total));
                        return m;
                    }
                }));
            }
            JSONObject files = new JSONObject();
            for (Future<JSONObject> f : fut) {
                JSONObject m = f.get();
                if (m != null) files.put(m.getString("p"), m);
            }
            pool.shutdown();

            File idx = new File(stage, "index.html");
            if (!idx.isFile()) throw new UpdateException("index.html tidak berhasil diunduh.");
            ensureUpdaterTag(idx);

            JSONObject ns = new JSONObject();
            ns.put("id", pl.id);
            ns.put("label", pl.label);
            ns.put("at", System.currentTimeMillis());
            ns.put("base", pl.base);
            ns.put("src", pl.override ? "sb" : "host");
            ns.put("replace", pl.replace);
            ns.put("files", files);

            pg.on("Memasang…", 97);
            synchronized (lock) {
                File old = new File(root, "site_old");
                deleteRec(old);
                if (siteDir.exists() && !siteDir.renameTo(old)) throw new UpdateException("Gagal mengganti file lama.");
                if (!stage.renameTo(siteDir)) {
                    old.renameTo(siteDir);
                    throw new UpdateException("Gagal memasang file baru.");
                }
                writeFile(stateFile, ns.toString());
                state = ns;
                missed.clear();
                deleteRec(old);
            }
            out.put("upToDate", false);
            out.put("files", files.length());
            return out;
        } catch (ExecutionException e) {
            Throwable c = e.getCause() != null ? e.getCause() : e;
            if (c instanceof UpdateException) throw (UpdateException) c;
            throw new UpdateException(c.getMessage() == null ? c.toString() : c.getMessage());
        } catch (IOException e) {
            throw new UpdateException("Gagal menyimpan (" + e.getMessage() + "). Mungkin penyimpanan HP penuh.");
        } finally {
            pool.shutdownNow();
            if (stage.exists()) deleteRec(stage);
        }
    }

    /** Unduh satu file ke folder stage. Mengembalikan catatan file, atau null kalau file tidak ada di situs. */
    private JSONObject fetchOne(Plan pl, String path, Entry en, File stage, JSONObject prev) throws Exception {
        File dst = new File(stage, path);
        File parent = dst.getParentFile();
        if (parent != null) parent.mkdirs();
        File old = new File(siteDir, path);
        JSONObject pm = prev == null ? null : prev.optJSONObject(path);
        JSONObject meta = new JSONObject();
        meta.put("p", path);

        if (en.blob) {
            meta.put("h", en.hash);
            if (pm != null && en.hash.equals(pm.optString("h")) && old.isFile()) {
                copyFile(old, dst);
                return meta;
            }
            String url = pl.sbUrl + "/storage/v1/object/public/site/blobs/" + en.hash;
            Resp r = fetchRetry(url, dst, null);
            if (r.code != 200) throw new UpdateException("File " + path + " gagal diunduh (HTTP " + r.code + ").");
            return meta;
        }

        String etag = (pm != null && old.isFile()) ? pm.optString("e", "") : "";
        String url = pl.base + "/" + Uri.encode(path, "/");
        Resp r = fetchRetry(url, dst, etag.isEmpty() ? null : etag);
        if (r.code == 304 && old.isFile()) {
            copyFile(old, dst);
            meta.put("e", etag);
            return meta;
        }
        if (r.code == 404 || r.code == 410 || r.code == 403 || (r.code == 200 && htmlMismatch(path, r.type))) {
            dst.delete();
            return null;
        }
        if (r.code != 200) throw new UpdateException("File " + path + " gagal diunduh (HTTP " + r.code + ").");
        if (r.etag != null) meta.put("e", r.etag);
        return meta;
    }

    private Resp fetchRetry(String url, File dst, String etag) throws IOException {
        IOException last = null;
        for (int i = 0; i < 3; i++) {
            try {
                return fetchToFile(url, dst, etag, 20000);
            } catch (IOException e) {
                last = e;
            }
        }
        throw last;
    }

    /** Situs dengan "SPA fallback" membalas index.html untuk file yang tidak ada: anggap file itu tidak ada. */
    private static boolean htmlMismatch(String path, String type) {
        String t = type == null ? "" : type.toLowerCase();
        String p = path.toLowerCase();
        return t.startsWith("text/html") && !p.endsWith(".html") && !p.endsWith(".htm");
    }

    /** Pastikan index.html memuat updater.js (sama seperti yang dilakukan sw.js di browser). */
    private static void ensureUpdaterTag(File idx) throws IOException {
        String html = new String(readAll(new FileInputStream(idx), 16L * 1024 * 1024), StandardCharsets.UTF_8);
        if (html.contains("updater.js")) return;
        String tag = "<script src=\"updater.js?v=103\"></script>";
        int i = html.toLowerCase().lastIndexOf("</body>");
        html = i >= 0 ? html.substring(0, i) + tag + html.substring(i) : html + tag;
        writeFile(idx, html);
    }

    // ---------------------------------------------------------------- jaringan

    private static HttpURLConnection connect(String url, String[] hdr, int timeout) throws IOException {
        String cur = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            c.setConnectTimeout(timeout);
            c.setReadTimeout(timeout);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "MochiLynApp-Updater");
            c.setRequestProperty("Cache-Control", "no-cache");
            for (int i = 0; i + 1 < hdr.length; i += 2) c.setRequestProperty(hdr[i], hdr[i + 1]);
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("Pengalihan tanpa tujuan");
                cur = new URL(new URL(cur), loc).toString();
                continue;
            }
            return c;
        }
        throw new IOException("Terlalu banyak pengalihan");
    }

    private static Resp meta(HttpURLConnection c) throws IOException {
        Resp r = new Resp();
        r.code = c.getResponseCode();
        r.etag = c.getHeaderField("ETag");
        r.type = c.getContentType();
        return r;
    }

    private static Resp get(String url, String[] hdr, int timeout, long cap) throws IOException {
        HttpURLConnection c = connect(url, hdr, timeout);
        try {
            Resp r = meta(c);
            InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in != null && r.code != 304) r.body = readAll(in, cap);
            return r;
        } finally {
            c.disconnect();
        }
    }

    private static Resp fetchToFile(String url, File dst, String etag, int timeout) throws IOException {
        HttpURLConnection c = connect(url, etag == null ? new String[0] : new String[]{"If-None-Match", etag}, timeout);
        try {
            Resp r = meta(c);
            if (r.code == 200) {
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(dst)) {
                    byte[] buf = new byte[32768];
                    long n = 0;
                    int k;
                    while ((k = in.read(buf)) > 0) {
                        n += k;
                        if (n > MAX_FILE) throw new IOException("File terlalu besar");
                        out.write(buf, 0, k);
                    }
                }
            }
            return r;
        } finally {
            c.disconnect();
        }
    }

    private static String fetchText(String url) throws IOException {
        Resp r = get(url, new String[0], 15000, 8L * 1024 * 1024);
        if (r.code != 200) throw new IOException("HTTP " + r.code);
        return new String(r.body, StandardCharsets.UTF_8);
    }

    private static JSONArray sbGet(String sbUrl, String key, String path) throws Exception {
        Resp r = get(sbUrl + path, new String[]{"apikey", key}, 10000, 8L * 1024 * 1024);
        if (r.code != 200) throw new IOException("HTTP " + r.code);
        return new JSONArray(new String(r.body, StandardCharsets.UTF_8));
    }

    // ---------------------------------------------------------------- util

    private static String firstGroup(String text, String regex) {
        if (text == null) return null;
        Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static String sha1(byte[] b) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-1").digest(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : d) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    private static byte[] readAll(InputStream in, long cap) throws IOException {
        try (InputStream i = in; ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            long n = 0;
            int k;
            while ((k = i.read(buf)) > 0) {
                n += k;
                if (n > cap) throw new IOException("Isi terlalu besar");
                bo.write(buf, 0, k);
            }
            return bo.toByteArray();
        }
    }

    private static void writeFile(File f, String s) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(s.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void copyFile(File a, File b) throws IOException {
        try (InputStream in = new FileInputStream(a); FileOutputStream out = new FileOutputStream(b)) {
            byte[] buf = new byte[32768];
            int k;
            while ((k = in.read(buf)) > 0) out.write(buf, 0, k);
        }
    }

    private static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRec(k);
        f.delete();
    }
}
