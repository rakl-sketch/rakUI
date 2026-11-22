package id.rakui;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Generate resource pack otomatis dari png/, hitung SHA-1, host lewat HTTP internal, kirim ke pemain. */
public final class PackManager {
    private static final UUID PACK_ID = UUID.nameUUIDFromBytes("rakUI-resource-pack".getBytes(StandardCharsets.UTF_8));
    private static final String[] CURSOR = {
            "X...............", "XX..............", "XWX.............", "XWWX............",
            "XWWWX...........", "XWWWWX..........", "XWWWWWX.........", "XWWWWWWX........",
            "XWWWWWWWX.......", "XWWWWWXXXXX.....", "XWWXWWX.........", "XWX.XWWX........",
            "XX..XWWX........", "X....XWWX.......", ".....XWWX.......", "......XX........"};

    private final RakUI pl;
    private HttpServer server;
    private int serverPort = -1;
    private volatile byte[] zip;
    public volatile String sha1 = "";
    public volatile int textureCount;
    public volatile long builtAt;
    public volatile String lastError = "";

    public PackManager(RakUI pl) {
        this.pl = pl;
    }

    public File packDir() {
        return new File(pl.getDataFolder(), "pack");
    }

    public boolean ready() {
        return zip != null && !sha1.isEmpty();
    }

    public long size() {
        byte[] z = zip;
        return z == null ? 0 : z.length;
    }

    public String url() {
        Cfg c = pl.cfg;
        if (c.packExternalUrl != null && !c.packExternalUrl.isBlank()) return c.packExternalUrl.trim();
        return "http://" + c.packHost + ":" + c.packPort + "/pack.zip?v=" + sha1.substring(0, Math.min(10, sha1.length()));
    }

    // ---------- build (panggil dari thread async) ----------
    public synchronized boolean build() {
        lastError = "";
        try {
            Set<String> names = new TreeSet<>();
            File[] fs = pl.store.pngDir().listFiles();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (ZipOutputStream z = new ZipOutputStream(bos)) {
                z.setLevel(9);
                put(z, "pack.mcmeta", ("{\"pack\":{\"description\":\"rakUI\",\"pack_format\":46,"
                        + "\"supported_formats\":{\"min_inclusive\":46,\"max_inclusive\":99},"
                        + "\"min_format\":46,\"max_format\":99}}").getBytes(StandardCharsets.UTF_8));
                if (fs != null) {
                    java.util.Arrays.sort(fs);
                    for (File f : fs) {
                        String key = UiStore.texKey(f.getName());
                        if (!f.isFile() || key == null || !f.getName().toLowerCase().endsWith(".png")) continue;
                        byte[] data = Files.readAllBytes(f.toPath());
                        if (!isPng(data)) {
                            pl.getLogger().warning("Bukan PNG valid, dilewati: " + f.getName());
                            continue;
                        }
                        addTexture(z, key, data);
                        names.add(key);
                    }
                }
                if (!names.contains("cursor")) {
                    addTexture(z, "cursor", cursorPng());
                    names.add("cursor");
                }
                Set<String> colors = new TreeSet<>();
                colors.add("333333");
                colors.add("55ff55");
                for (Ui u : pl.store.all().values()) colors.addAll(u.colors);
                for (String c : colors) {
                    String key = "px_" + c;
                    if (names.contains(key)) continue;
                    int argb = 0xFF000000 | Integer.parseInt(c, 16);
                    int[] px = new int[16];
                    java.util.Arrays.fill(px, argb);
                    addTexture(z, key, png(4, 4, px));
                    names.add(key);
                }
            }
            byte[] out = bos.toByteArray();
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            StringBuilder hex = new StringBuilder();
            for (byte b : md.digest(out)) hex.append(String.format("%02x", b));
            File dir = packDir();
            dir.mkdirs();
            File tmp = new File(dir, "rakUI-pack.zip.tmp");
            Files.write(tmp.toPath(), out);
            Files.move(tmp.toPath(), new File(dir, "rakUI-pack.zip").toPath(), StandardCopyOption.REPLACE_EXISTING);
            Files.writeString(new File(dir, "pack.sha1").toPath(), hex + "\n");
            this.zip = out;
            this.sha1 = hex.toString();
            this.textureCount = names.size();
            this.builtAt = System.currentTimeMillis();
            return true;
        } catch (Throwable ex) {
            lastError = String.valueOf(ex.getMessage());
            pl.getLogger().warning("Gagal membuat resource pack: " + ex);
            return false;
        }
    }

    private static void put(ZipOutputStream z, String name, byte[] data) throws IOException {
        ZipEntry e = new ZipEntry(name);
        e.setTime(0L);
        z.putNextEntry(e);
        z.write(data);
        z.closeEntry();
    }

    private static void addTexture(ZipOutputStream z, String key, byte[] png) throws IOException {
        String tex = "{\"textures\":{\"0\":\"rakui:item/" + key + "\",\"particle\":\"rakui:item/" + key + "\"},"
                + "\"elements\":[{\"from\":[0,0,8],\"to\":[16,16,8],\"shade\":false,\"faces\":{"
                + "\"north\":{\"uv\":[0,0,16,16],\"texture\":\"#0\"},"
                + "\"south\":{\"uv\":[0,0,16,16],\"texture\":\"#0\"}}}]}";
        put(z, "assets/rakui/textures/item/" + key + ".png", png);
        put(z, "assets/rakui/models/item/" + key + ".json", tex.getBytes(StandardCharsets.UTF_8));
        put(z, "assets/rakui/items/" + key + ".json",
                ("{\"model\":{\"type\":\"minecraft:model\",\"model\":\"rakui:item/" + key + "\"}}")
                        .getBytes(StandardCharsets.UTF_8));
    }

    public static boolean isPng(byte[] d) {
        if (d == null || d.length < 33) return false;
        byte[] sig = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        for (int i = 0; i < 8; i++) if (d[i] != sig[i]) return false;
        return d[12] == 'I' && d[13] == 'H' && d[14] == 'D' && d[15] == 'R';
    }

    public static int[] pngSize(byte[] d) {
        if (!isPng(d)) return new int[]{0, 0};
        int w = ((d[16] & 0xff) << 24) | ((d[17] & 0xff) << 16) | ((d[18] & 0xff) << 8) | (d[19] & 0xff);
        int h = ((d[20] & 0xff) << 24) | ((d[21] & 0xff) << 16) | ((d[22] & 0xff) << 8) | (d[23] & 0xff);
        return new int[]{w, h};
    }

    // ---------- encoder PNG minimal ----------
    private static byte[] cursorPng() throws IOException {
        int[] px = new int[256];
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                char c = CURSOR[y].charAt(x);
                px[y * 16 + x] = c == 'X' ? 0xFF000000 : c == 'W' ? 0xFFFFFFFF : 0;
            }
        }
        return png(16, 16, px);
    }

    private static byte[] png(int w, int h, int[] argb) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        for (int y = 0; y < h; y++) {
            raw.write(0);
            for (int x = 0; x < w; x++) {
                int p = argb[y * w + x];
                raw.write((p >> 16) & 0xff);
                raw.write((p >> 8) & 0xff);
                raw.write(p & 0xff);
                raw.write((p >>> 24) & 0xff);
            }
        }
        Deflater df = new Deflater(9);
        df.setInput(raw.toByteArray());
        df.finish();
        ByteArrayOutputStream comp = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        while (!df.finished()) comp.write(buf, 0, df.deflate(buf));
        df.end();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        ByteArrayOutputStream ihdr = new ByteArrayOutputStream();
        writeInt(ihdr, w);
        writeInt(ihdr, h);
        ihdr.write(new byte[]{8, 6, 0, 0, 0});
        chunk(out, "IHDR", ihdr.toByteArray());
        chunk(out, "IDAT", comp.toByteArray());
        chunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    private static void writeInt(ByteArrayOutputStream o, int v) {
        o.write(v >>> 24);
        o.write(v >>> 16);
        o.write(v >>> 8);
        o.write(v);
    }

    private static void chunk(ByteArrayOutputStream o, String type, byte[] data) {
        writeInt(o, data.length);
        byte[] t = type.getBytes(StandardCharsets.US_ASCII);
        o.write(t, 0, 4);
        o.write(data, 0, data.length);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(data);
        writeInt(o, (int) crc.getValue());
    }

    // ---------- hosting ----------
    public synchronized void startServer() {
        stopServer();
        if (!pl.cfg.packEnabled || (pl.cfg.packExternalUrl != null && !pl.cfg.packExternalUrl.isBlank())) return;
        try {
            server = HttpServer.create(new InetSocketAddress(pl.cfg.packPort), 0);
            server.createContext("/pack.zip", this::serve);
            server.setExecutor(Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "rakUI-pack-http");
                t.setDaemon(true);
                return t;
            }));
            server.start();
            serverPort = pl.cfg.packPort;
            pl.getLogger().info("Pack server aktif di port " + serverPort);
        } catch (Throwable ex) {
            server = null;
            pl.getLogger().warning("Pack server gagal start di port " + pl.cfg.packPort + ": " + ex.getMessage());
        }
    }

    public synchronized void stopServer() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    public boolean serverRunning() {
        return server != null;
    }

    private void serve(HttpExchange ex) throws IOException {
        try {
            byte[] z = zip;
            if (z == null || !"GET".equals(ex.getRequestMethod())) {
                ex.sendResponseHeaders(z == null ? 404 : 405, -1);
                return;
            }
            ex.getResponseHeaders().set("Content-Type", "application/zip");
            ex.sendResponseHeaders(200, z.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(z);
            }
        } finally {
            ex.close();
        }
    }

    // ---------- kirim ----------
    public boolean send(Player p) {
        if (!pl.cfg.packEnabled || !ready()) return false;
        try {
            byte[] hash = new byte[20];
            for (int i = 0; i < 20; i++) hash[i] = (byte) Integer.parseInt(sha1.substring(i * 2, i * 2 + 2), 16);
            p.setResourcePack(PACK_ID, url(), hash, Cfg.color(pl.cfg.packPrompt), pl.cfg.packRequire);
            return true;
        } catch (Throwable ex) {
            pl.getLogger().warning("Gagal mengirim pack ke " + p.getName() + ": " + ex.getMessage());
            return false;
        }
    }

    public int sendAll() {
        int n = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            Sched.player(p, () -> send(p));
            n++;
        }
        return n;
    }

    public Map<String, String> info() {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("ready", String.valueOf(ready()));
        m.put("sha1", sha1);
        m.put("size", size() + " B");
        m.put("textures", String.valueOf(textureCount));
        m.put("url", ready() ? url() : "-");
        m.put("server", serverRunning() ? "port " + serverPort : "mati");
        return m;
    }
}
