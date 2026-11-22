package id.rakui;

import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;

public final class RakUI extends JavaPlugin {
    public static RakUI inst;

    public Cfg cfg;
    public Hooks hooks;
    public Vars vars;
    public UiStore store;
    public Engine engine;
    public UiManager ui;
    public PackManager pack;
    public EditorServer editor;
    public BedrockForms bedrock;

    private static final String[] DEFAULT_PNGS = {"demo_bg", "demo_btn", "demo_btn_hover", "demo_btn_click",
            "demo_panel", "demo_anim1", "demo_anim2", "demo_anim3", "demo_anim4"};

    @Override
    public void onEnable() {
        inst = this;
        saveDefaultConfig();
        cfg = new Cfg(this);
        installDefaults();
        hooks = new Hooks(this);
        hooks.init();
        vars = new Vars(this);
        vars.load();
        store = new UiStore(this);
        engine = new Engine(this);
        ui = new UiManager(this);
        pack = new PackManager(this);
        editor = new EditorServer(this);
        bedrock = new BedrockForms(this);
        getServer().getPluginManager().registerEvents(ui, this);

        Commands cmd = new Commands(this);
        PluginCommand pc = getCommand("ri");
        if (pc != null) {
            pc.setExecutor(cmd);
            pc.setTabCompleter(cmd);
        }
        Sched.asyncTimer(() -> vars.save(), 30);
        Sched.async(() -> {
            reloadNow(null, "all", true);
            pack.startServer();
            editor.start();
            getLogger().info("rakUI " + getPluginMeta().getVersion() + " aktif. UI dimuat: " + store.all().size()
                    + " | Vault=" + hooks.hasVault() + " PAPI=" + hooks.hasPapi() + " Floodgate=" + hooks.hasFloodgate());
        });
    }

    @Override
    public void onDisable() {
        if (ui != null) ui.closeAll();
        if (editor != null) editor.stop();
        if (pack != null) pack.stopServer();
        if (vars != null) vars.save();
    }

    /** Salin contoh bawaan (demo.yml + png) hanya saat pertama kali (folder code/ belum ada). */
    private void installDefaults() {
        File code = new File(getDataFolder(), "code");
        File png = new File(getDataFolder(), "png");
        File pack = new File(getDataFolder(), "pack");
        boolean first = !code.exists();
        code.mkdirs();
        png.mkdirs();
        pack.mkdirs();
        if (!first) return;
        copyRes("defaults/code/demo.yml", new File(code, "demo.yml"));
        for (String n : DEFAULT_PNGS) copyRes("defaults/png/" + n + ".png", new File(png, n + ".png"));
    }

    private void copyRes(String res, File dest) {
        if (dest.exists()) return;
        try (InputStream in = getResource(res)) {
            if (in == null) {
                getLogger().warning("Resource bawaan hilang: " + res);
                return;
            }
            Files.copy(in, dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            getLogger().warning("Gagal menyalin " + res + ": " + ex.getMessage());
        }
    }

    /** Reload async. scope: all|png|code|pack. sender boleh null. */
    public void reload(CommandSender sender, String scope) {
        Sched.async(() -> reloadNow(sender, scope, false));
    }

    private synchronized void reloadNow(CommandSender sender, String scope, boolean startup) {
        long t0 = System.currentTimeMillis();
        try {
            if (!startup) {
                cfg.load();
                hooks.init();
            }
            List<String> report = new java.util.ArrayList<>();
            boolean code = scope.equals("all") || scope.equals("code");
            boolean doPack = scope.equals("all") || scope.equals("png") || scope.equals("pack");
            if (code || scope.equals("png") || scope.equals("pack")) report = store.reloadCode();
            String oldHash = pack.sha1;
            boolean packOk = true;
            if (doPack && cfg.packEnabled) packOk = pack.build();
            for (String r : report) getLogger().warning(r);
            if (!startup) {
                if (scope.equals("all")) {
                    pack.startServer();
                    editor.start();
                }
                ui.refreshOpen();
            }
            boolean changed = doPack && packOk && cfg.packEnabled && !pack.sha1.equals(oldHash);
            if (changed && !startup) pack.sendAll();
            if (sender != null) {
                Sched.tell(sender, cfg.msg("reload-done", "ui", String.valueOf(store.all().size()),
                        "png", String.valueOf(store.pngNames().size()),
                        "issues", String.valueOf(report.size()),
                        "ms", String.valueOf(System.currentTimeMillis() - t0)));
                if (doPack && !packOk) Sched.tell(sender, cfg.msg("pack-fail", "error", pack.lastError));
                int shown = 0;
                for (String r : report) {
                    if (shown++ >= 8) break;
                    Sched.tell(sender, cfg.plain("validate-issue", "issue", r));
                }
            }
        } catch (Throwable ex) {
            getLogger().warning("Reload gagal: " + ex);
            if (sender != null) Sched.tell(sender, cfg.msg("reload-fail", "error", String.valueOf(ex.getMessage())));
        }
    }

    public static boolean isPlayer(CommandSender s) {
        return s instanceof Player;
    }
}
