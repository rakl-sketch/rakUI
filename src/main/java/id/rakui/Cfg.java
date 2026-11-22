package id.rakui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.List;

/** Akses config.yml + semua pesan yang bisa diedit. */
public final class Cfg {
    private static final LegacyComponentSerializer LEG =
            LegacyComponentSerializer.builder().character('&').hexColors().build();

    private final RakUI pl;

    public int editorPort;
    public boolean editorEnabled;
    public String publicHost;
    public int tokenExpireMin;
    public boolean autoReload;
    public int maxPngKb;

    public boolean packEnabled;
    public boolean packRequire;
    public boolean packSendOnJoin;
    public String packPrompt;
    public String packHost;
    public int packPort;
    public String packExternalUrl;

    public double sensitivity;
    public double uiDistance;
    public double uiWidth;
    public boolean closeOnSneak;
    public double cursorSize;

    public boolean useVault;
    public boolean usePapi;
    public boolean useFloodgate;
    public boolean allowConsole;
    public boolean bedrockReopen;
    public boolean debug;

    public Cfg(RakUI pl) {
        this.pl = pl;
        load();
    }

    public void load() {
        pl.reloadConfig();
        FileConfiguration c = pl.getConfig();
        editorEnabled = c.getBoolean("editor.enabled", true);
        editorPort = c.getInt("editor.port", 8080);
        publicHost = c.getString("editor.public-host", "localhost");
        tokenExpireMin = Math.max(1, c.getInt("editor.token-expire-minutes", 30));
        autoReload = c.getBoolean("editor.auto-reload", true);
        maxPngKb = Math.max(16, c.getInt("editor.max-png-kb", 2048));

        packEnabled = c.getBoolean("resource-pack.enabled", true);
        packRequire = c.getBoolean("resource-pack.require", true);
        packSendOnJoin = c.getBoolean("resource-pack.send-on-join", true);
        packPrompt = c.getString("resource-pack.prompt", "&arakUI membutuhkan resource pack.");
        packHost = c.getString("resource-pack.host", "localhost");
        packPort = c.getInt("resource-pack.port", 8081);
        packExternalUrl = c.getString("resource-pack.external-url", "");

        sensitivity = clamp(c.getDouble("cursor.sensitivity", 1.0), 0.1, 10);
        uiDistance = clamp(c.getDouble("cursor.ui-distance", 2.2), 1.0, 2.8);
        uiWidth = clamp(c.getDouble("cursor.ui-width", 3.2), 0.5, 8);
        closeOnSneak = c.getBoolean("cursor.close-on-sneak", true);
        cursorSize = clamp(c.getDouble("cursor.cursor-size", 0.12), 0.02, 1);

        useVault = c.getBoolean("integrations.vault", true);
        usePapi = c.getBoolean("integrations.placeholderapi", true);
        useFloodgate = c.getBoolean("integrations.floodgate", true);
        allowConsole = c.getBoolean("security.allow-console-actions", true);
        bedrockReopen = c.getBoolean("integrations.bedrock-reopen-after-click", false);
        debug = c.getBoolean("debug", false);
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public String raw(String key) {
        String s = pl.getConfig().getString("messages." + key);
        return s == null ? "&c[pesan hilang: " + key + "]" : s;
    }

    /** Ambil pesan dengan prefix; pairs = {"key","value",...} menggantikan {key}. */
    public Component msg(String key, String... pairs) {
        return LEG.deserialize(raw("prefix") + fill(raw(key), pairs));
    }

    public Component plain(String key, String... pairs) {
        return LEG.deserialize(fill(raw(key), pairs));
    }

    public static Component color(String s) {
        return LEG.deserialize(s == null ? "" : s);
    }

    public static String fill(String s, String... pairs) {
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            s = s.replace("{" + pairs[i] + "}", pairs[i + 1] == null ? "" : pairs[i + 1]);
        }
        return s;
    }

    public List<String> helpLines() {
        List<String> l = pl.getConfig().getStringList("messages.help");
        return l == null ? new ArrayList<>() : l;
    }
}
