package id.rakui;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/** Web editor (HTTP internal). Semua akses dibatasi token dari /ri editor. */
public final class EditorServer {
    private static final String ALPHA = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int MAX_BODY = 4 * 1024 * 1024;
    private static final Gson GSON = new Gson();

    private final RakUI pl;
    private final SecureRandom rnd = new SecureRandom();
    private final Map<String, long[]> tokens = new ConcurrentHashMap<>();
    private final Map<String, int[]> fails = new ConcurrentHashMap<>();
    private final Map<String, Long> blocked = new ConcurrentHashMap<>();
    private HttpServer server;
    private String indexHtml = "";

    public EditorServer(RakUI pl) {
        this.pl = pl;
    }

    public boolean running() {
        return server != null;
    }

    public synchronized void start() {
        stop();
        if (!pl.cfg.editorEnabled) return;
        try (InputStream in = pl.getResource("editor/index.html")) {
            indexHtml = in == null ? "<h1>editor/index.html hilang dari jar</h1>"
                    : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            indexHtml = "<h1>Gagal memuat editor</h1>";
        }
        try {
            server = HttpServer.create(new InetSocketAddress(pl.cfg.editorPort), 0);
            server.createContext("/", this::handle);
            server.setExecutor(Executors.newFixedThreadPool(4, r -> {
                Thread t = new Thread(r, "rakUI-editor-http");
                t.setDaemon(true);
                return t;
            }));
            server.start();
            pl.getLogger().info("Web editor aktif di port " + pl.cfg.editorPort);
        } catch (Throwable ex) {
            server = null;
            pl.getLogger().warning("Web editor gagal start di port " + pl.cfg.editorPort + ": " + ex.getMessage());
        }
    }

    public synchronized void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
        tokens.clear();
    }

    public String createToken() {
        long now = System.currentTimeMillis();
        tokens.entrySet().removeIf(e -> e.getValue()[0] < now);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 24; i++) sb.append(ALPHA.charAt(rnd.nextInt(ALPHA.length())));
        String t = sb.toString();
        tokens.put(t, new long[]{now + pl.cfg.tokenExpireMin * 60_000L});
        return t;
    }

    public String link(String token) {
        return "http://" + pl.cfg.publicHost + ":" + pl.cfg.editorPort + "/?t=" + token;
    }

    // ---------- util HTTP ----------
    private static String queryParam(HttpExchange ex, String key) {
        String q = ex.getRequestURI().getRawQuery();
        if (q == null) return null;
        for (String kv : q.split("&")) {
            int i = kv.indexOf('=');
            if (i > 0 && kv.substring(0, i).equals(key)) {
                return java.net.URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private boolean authed(HttpExchange ex) {
        String ip = ex.getRemoteAddress().getAddress().getHostAddress();
        Long until = blocked.get(ip);
        if (until != null) {
            if (System.currentTimeMillis() < until) return false;
            blocked.remove(ip);
            fails.remove(ip);
        }
        String t = ex.getRequestHeaders().getFirst("X-Token");
        if (t == null) t = queryParam(ex, "t");
        long[] exp = t == null ? null : tokens.get(t);
        if (exp != null && exp[0] > System.currentTimeMillis()) return true;
        if (exp != null) tokens.remove(t);
        int[] f = fails.computeIfAbsent(ip, k -> new int[1]);
        if (++f[0] >= 10) blocked.put(ip, System.currentTimeMillis() + 5 * 60_000L);
        return false;
    }

    private static void send(HttpExchange ex, int code, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.getResponseHeaders().set("Content-Security-Policy",
                "default-src 'self'; img-src 'self' blob: data:; style-src 'self' 'unsafe-inline'; "
                        + "script-src 'self' 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'");
        ex.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        }
    }

    private static void json(HttpExchange ex, int code, Object o) throws IOException {
        send(ex, code, "application/json; charset=utf-8", GSON.toJson(o).getBytes(StandardCharsets.UTF_8));
    }

    private static void err(HttpExchange ex, int code, String msg) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("error", msg);
        json(ex, code, m);
    }

    private static byte[] readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_BODY) throw new IOException("body terlalu besar");
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }

    // ---------- routing ----------
    private void handle(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            if (!authed(ex)) {
                send(ex, 403, "text/plain; charset=utf-8",
                        "Token salah atau kedaluwarsa. Jalankan /ri editor di game untuk link baru."
                                .getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (method.equals("GET") && path.equals("/")) {
                send(ex, 200, "text/html; charset=utf-8", indexHtml.getBytes(StandardCharsets.UTF_8));
            } else if (method.equals("GET") && path.equals("/api/state")) {
                state(ex);
            } else if (method.equals("GET") && path.startsWith("/api/ui/")) {
                getUi(ex, path.substring(8));
            } else if (method.equals("DELETE") && path.startsWith("/api/ui/")) {
                delUi(ex, path.substring(8));
            } else if (method.equals("POST") && path.equals("/api/publish")) {
                publish(ex);
            } else if (method.equals("POST") && path.equals("/api/png")) {
                upload(ex);
            } else if (method.equals("GET") && path.startsWith("/png/")) {
                getPng(ex, path.substring(5));
            } else {
                err(ex, 404, "tidak ditemukan");
            }
        } catch (Throwable t) {
            try {
                err(ex, 500, "kesalahan server: " + t.getMessage());
            } catch (Throwable ignored) {
                // koneksi sudah putus
            }
        } finally {
            ex.close();
        }
    }

    private void state(HttpExchange ex) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("version", pl.getPluginMeta().getVersion());
        m.put("uis", new ArrayList<>(pl.store.scanCodeNames()));
        List<Object> pngs = new ArrayList<>();
        for (String n : pl.store.scanPngs()) {
            int[] sz = {0, 0};
            try (InputStream in = Files.newInputStream(new File(pl.store.pngDir(), n + ".png").toPath())) {
                sz = PackManager.pngSize(in.readNBytes(32));
            } catch (IOException ignored) {
                // ukuran tidak diketahui
            }
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("name", n);
            o.put("w", sz[0]);
            o.put("h", sz[1]);
            pngs.add(o);
        }
        m.put("pngs", pngs);
        m.put("vault", pl.hooks.hasVault());
        m.put("papi", pl.hooks.hasPapi());
        m.put("floodgate", pl.hooks.hasFloodgate());
        m.put("maxPngKb", pl.cfg.maxPngKb);
        json(ex, 200, m);
    }

    private void getUi(HttpExchange ex, String name) throws IOException {
        if (!name.matches(UiStore.NAME_RE)) {
            err(ex, 400, "nama UI tidak valid");
            return;
        }
        File f = new File(pl.store.codeDir(), name + ".yml");
        if (!f.isFile()) {
            err(ex, 404, "UI tidak ada");
            return;
        }
        Object o = UiStore.loadYaml(Files.readString(f.toPath(), StandardCharsets.UTF_8));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("name", name);
        m.put("ui", o == null ? new LinkedHashMap<>() : o);
        json(ex, 200, m);
    }

    private void delUi(HttpExchange ex, String name) throws IOException {
        if (!name.matches(UiStore.NAME_RE)) {
            err(ex, 400, "nama UI tidak valid");
            return;
        }
        File f = new File(pl.store.codeDir(), name + ".yml");
        if (f.isFile() && !f.delete()) {
            err(ex, 500, "gagal menghapus file");
            return;
        }
        if (pl.cfg.autoReload) pl.reload(null, "all");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        json(ex, 200, m);
    }

    private void publish(HttpExchange ex) throws IOException {
        JsonObject root;
        try {
            root = JsonParser.parseString(new String(readBody(ex), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Throwable t) {
            err(ex, 400, "JSON tidak valid");
            return;
        }
        String name = root.has("name") && root.get("name").isJsonPrimitive() ? root.get("name").getAsString() : "";
        if (!name.matches(UiStore.NAME_RE)) {
            err(ex, 400, "nama UI harus a-z 0-9 _ - (maks 32)");
            return;
        }
        Object ui;
        try {
            ui = clean(root.get("ui"), 0);
        } catch (IllegalArgumentException t) {
            err(ex, 400, t.getMessage());
            return;
        }
        if (!(ui instanceof Map)) {
            err(ex, 400, "'ui' harus object");
            return;
        }
        DumperOptions o = new DumperOptions();
        o.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        o.setIndent(2);
        o.setIndicatorIndent(0);
        o.setWidth(200);
        String text = "# Dibuat oleh rakUI editor - boleh diedit manual\n" + new Yaml(o).dump(ui);
        List<Ui.Issue> issues = new ArrayList<>();
        pl.store.parseText(text, name, pl.store.scanPngs(), issues);
        boolean bad = false;
        List<Object> il = new ArrayList<>();
        for (Ui.Issue i : issues) {
            if (i.error) bad = true;
            Map<String, Object> im = new LinkedHashMap<>();
            im.put("line", i.line);
            im.put("error", i.error);
            im.put("msg", i.msg);
            il.add(im);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("issues", il);
        if (bad) {
            res.put("ok", false);
            res.put("error", "validasi gagal, tidak dipublish");
            json(ex, 400, res);
            return;
        }
        File dir = pl.store.codeDir();
        dir.mkdirs();
        File tmp = new File(dir, name + ".yml.tmp");
        Files.writeString(tmp.toPath(), text, StandardCharsets.UTF_8);
        Files.move(tmp.toPath(), new File(dir, name + ".yml").toPath(), StandardCopyOption.REPLACE_EXISTING);
        if (pl.cfg.autoReload) pl.reload(null, "all");
        res.put("ok", true);
        res.put("name", name);
        json(ex, 200, res);
    }

    private void upload(HttpExchange ex) throws IOException {
        JsonObject root;
        try {
            root = JsonParser.parseString(new String(readBody(ex), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Throwable t) {
            err(ex, 400, "JSON tidak valid");
            return;
        }
        String name = root.has("name") ? root.get("name").getAsString().toLowerCase() : "";
        if (name.endsWith(".png")) name = name.substring(0, name.length() - 4);
        name = name.replaceAll("[^a-z0-9_]", "_");
        if (name.isEmpty() || name.length() > 40) {
            err(ex, 400, "nama png tidak valid");
            return;
        }
        byte[] data;
        try {
            String b64 = root.get("data").getAsString();
            int c = b64.indexOf(',');
            data = Base64.getDecoder().decode(c >= 0 ? b64.substring(c + 1) : b64);
        } catch (Throwable t) {
            err(ex, 400, "data base64 tidak valid");
            return;
        }
        if (data.length > pl.cfg.maxPngKb * 1024L) {
            err(ex, 413, "PNG terlalu besar (maks " + pl.cfg.maxPngKb + " KB)");
            return;
        }
        if (!PackManager.isPng(data)) {
            err(ex, 400, "file bukan PNG valid");
            return;
        }
        int[] sz = PackManager.pngSize(data);
        if (sz[0] < 1 || sz[1] < 1 || sz[0] > 4096 || sz[1] > 4096) {
            err(ex, 400, "ukuran PNG harus 1..4096 px");
            return;
        }
        File dir = pl.store.pngDir();
        dir.mkdirs();
        Files.write(new File(dir, name + ".png").toPath(), data);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("name", name);
        m.put("w", sz[0]);
        m.put("h", sz[1]);
        json(ex, 200, m);
    }

    private void getPng(HttpExchange ex, String file) throws IOException {
        String n = file.toLowerCase();
        if (n.endsWith(".png")) n = n.substring(0, n.length() - 4);
        if (!n.matches("[a-z0-9_]{1,40}")) {
            err(ex, 400, "nama tidak valid");
            return;
        }
        File f = new File(pl.store.pngDir(), n + ".png");
        if (!f.isFile()) {
            err(ex, 404, "png tidak ada");
            return;
        }
        send(ex, 200, "image/png", Files.readAllBytes(f.toPath()));
    }

    // ---------- sanitasi input ----------
    private Object clean(JsonElement e, int depth) {
        if (depth > 14) throw new IllegalArgumentException("struktur terlalu dalam");
        if (e == null || e.isJsonNull()) return "";
        if (e.isJsonObject()) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> en : e.getAsJsonObject().entrySet()) {
                String k = en.getKey();
                if (!k.matches("[A-Za-z0-9_\\-]{1,40}")) throw new IllegalArgumentException("kunci tidak valid: " + k);
                out.put(k, clean(en.getValue(), depth + 1));
            }
            return out;
        }
        if (e.isJsonArray()) {
            JsonArray a = e.getAsJsonArray();
            if (a.size() > 300) throw new IllegalArgumentException("list terlalu panjang (maks 300)");
            List<Object> out = new ArrayList<>();
            for (JsonElement x : a) out.add(clean(x, depth + 1));
            return out;
        }
        JsonPrimitive p = e.getAsJsonPrimitive();
        if (p.isBoolean()) return p.getAsBoolean();
        if (p.isNumber()) {
            double d = p.getAsDouble();
            if (Double.isNaN(d) || Double.isInfinite(d)) throw new IllegalArgumentException("angka tidak valid");
            if (d == Math.rint(d) && Math.abs(d) < 1e12) return (long) d;
            return Math.round(d * 1000.0) / 1000.0;
        }
        String s = p.getAsString().replaceAll("[\\p{Cntrl}&&[^\\t]]", "");
        if (s.length() > 600) s = s.substring(0, 600);
        return s;
    }
}
