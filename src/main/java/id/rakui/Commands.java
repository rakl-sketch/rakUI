package id.rakui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/** /ri (alias /rakui) beserta tab-complete. */
public final class Commands implements CommandExecutor, TabCompleter {
    private static final List<String> SUBS = List.of("open", "close", "list", "info", "reload", "editor", "pack",
            "validate", "var", "platform", "debug", "version", "help");
    private static final List<String> SCOPES = List.of("all", "png", "code", "pack");

    private final RakUI pl;

    public Commands(RakUI pl) {
        this.pl = pl;
    }

    private boolean admin(CommandSender s) {
        return s.hasPermission("rakui.admin");
    }

    private boolean can(CommandSender s, String perm) {
        return s.hasPermission(perm) || admin(s);
    }

    private boolean canOpen(CommandSender s, String ui) {
        return can(s, "rakui.open." + ui) || s.hasPermission("rakui.open.*");
    }

    private void deny(CommandSender s) {
        s.sendMessage(pl.cfg.msg("no-permission"));
    }

    private Player findPlayer(CommandSender s, String name) {
        Player t = Bukkit.getPlayerExact(name);
        if (t == null) s.sendMessage(pl.cfg.msg("player-not-found", "player", name));
        return t;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String sub = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "open" -> open(s, a);
            case "close" -> close(s, a);
            case "list" -> list(s);
            case "info" -> info(s, a);
            case "reload" -> reload(s, a);
            case "editor" -> editor(s);
            case "pack" -> pack(s, a);
            case "validate" -> validate(s, a);
            case "var" -> var(s, a);
            case "platform" -> platform(s, a);
            case "debug" -> {
                if (!can(s, "rakui.reload")) {
                    deny(s);
                    return true;
                }
                pl.cfg.debug = !pl.cfg.debug;
                s.sendMessage(pl.cfg.msg(pl.cfg.debug ? "debug-on" : "debug-off"));
            }
            case "version" -> s.sendMessage(pl.cfg.msg("version", "version", pl.getPluginMeta().getVersion()));
            case "help" -> {
                for (String l : pl.cfg.helpLines()) s.sendMessage(Cfg.color(l));
            }
            default -> s.sendMessage(pl.cfg.msg("unknown-sub", "sub", sub));
        }
        return true;
    }

    private void open(CommandSender s, String[] a) {
        if (a.length < 2) {
            s.sendMessage(pl.cfg.msg("usage-open"));
            return;
        }
        String name = a[1].toLowerCase(Locale.ROOT);
        Player target;
        if (a.length >= 3) {
            if (!can(s, "rakui.open.other")) {
                deny(s);
                return;
            }
            target = findPlayer(s, a[2]);
            if (target == null) return;
        } else if (s instanceof Player p) {
            target = p;
        } else {
            s.sendMessage(pl.cfg.msg("player-only"));
            return;
        }
        if (!canOpen(s, name)) {
            s.sendMessage(pl.cfg.msg("no-ui-perm", "ui", name));
            return;
        }
        if (pl.store.get(name) == null) {
            s.sendMessage(pl.cfg.msg("ui-not-found", "ui", name));
            return;
        }
        final Player t = target;
        Sched.player(t, () -> pl.ui.open(t, name));
        if (t == s) s.sendMessage(pl.cfg.msg("opened", "ui", name));
        else s.sendMessage(pl.cfg.msg("opened-other", "ui", name, "player", t.getName()));
    }

    private void close(CommandSender s, String[] a) {
        Player target;
        if (a.length >= 2) {
            if (!can(s, "rakui.open.other")) {
                deny(s);
                return;
            }
            target = findPlayer(s, a[1]);
            if (target == null) return;
        } else if (s instanceof Player p) {
            target = p;
        } else {
            s.sendMessage(pl.cfg.msg("player-only"));
            return;
        }
        final Player t = target;
        Sched.player(t, () -> pl.ui.close(t));
        s.sendMessage(pl.cfg.msg("closed", "player", t.getName()));
    }

    private void list(CommandSender s) {
        List<String> names = new ArrayList<>();
        for (String n : pl.store.all().keySet()) if (canOpen(s, n)) names.add(n);
        s.sendMessage(pl.cfg.msg("list-header", "count", String.valueOf(names.size())));
        for (String n : names) s.sendMessage(pl.cfg.plain("list-entry", "ui", n));
    }

    private void info(CommandSender s, String[] a) {
        if (!can(s, "rakui.reload")) {
            deny(s);
            return;
        }
        if (a.length < 2) {
            s.sendMessage(pl.cfg.msg("usage-info"));
            return;
        }
        Ui u = pl.store.get(a[1]);
        if (u == null) {
            s.sendMessage(pl.cfg.msg("ui-not-found", "ui", a[1]));
            return;
        }
        int btn = 0, lists = 0;
        for (Ui.El e : u.elements) {
            if (e.type.equals("button")) btn++;
            if (e.type.equals("list")) lists++;
        }
        s.sendMessage(pl.cfg.msg("info", "ui", u.name, "title", u.title,
                "elements", String.valueOf(u.elements.size()), "buttons", String.valueOf(btn),
                "lists", String.valueOf(lists), "textures", String.valueOf(u.textures.size()),
                "bedrock", String.valueOf(u.bedrock.getOrDefault("type", "simple"))));
    }

    private void reload(CommandSender s, String[] a) {
        if (!can(s, "rakui.reload")) {
            deny(s);
            return;
        }
        String scope = a.length >= 2 ? a[1].toLowerCase(Locale.ROOT) : "all";
        if (!SCOPES.contains(scope)) {
            s.sendMessage(pl.cfg.msg("usage-reload"));
            return;
        }
        s.sendMessage(pl.cfg.msg("reload-start", "scope", scope));
        pl.reload(s, scope);
    }

    private void editor(CommandSender s) {
        if (!can(s, "rakui.editor")) {
            deny(s);
            return;
        }
        if (!pl.cfg.editorEnabled || !pl.editor.running()) {
            s.sendMessage(pl.cfg.msg("editor-disabled"));
            return;
        }
        String link = pl.editor.link(pl.editor.createToken());
        s.sendMessage(pl.cfg.msg("editor-link", "minutes", String.valueOf(pl.cfg.tokenExpireMin)));
        Component c = Component.text(link).clickEvent(ClickEvent.openUrl(link));
        s.sendMessage(c);
    }

    private void pack(CommandSender s, String[] a) {
        if (!can(s, "rakui.pack")) {
            deny(s);
            return;
        }
        String sub = a.length >= 2 ? a[1].toLowerCase(Locale.ROOT) : "info";
        switch (sub) {
            case "build" -> {
                s.sendMessage(pl.cfg.msg("pack-building"));
                Sched.async(() -> {
                    pl.store.reloadCode();
                    boolean ok = pl.pack.build();
                    if (ok) Sched.tell(s, pl.cfg.msg("pack-done", "sha1", pl.pack.sha1,
                            "textures", String.valueOf(pl.pack.textureCount)));
                    else Sched.tell(s, pl.cfg.msg("pack-fail", "error", pl.pack.lastError));
                });
            }
            case "send" -> {
                if (!pl.pack.ready()) {
                    s.sendMessage(pl.cfg.msg("pack-fail", "error", "pack belum dibuild, jalankan /ri pack build"));
                    return;
                }
                if (a.length >= 3) {
                    Player t = findPlayer(s, a[2]);
                    if (t == null) return;
                    Sched.player(t, () -> pl.pack.send(t));
                    s.sendMessage(pl.cfg.msg("pack-sent", "count", "1"));
                } else {
                    int n = pl.pack.sendAll();
                    s.sendMessage(pl.cfg.msg("pack-sent", "count", String.valueOf(n)));
                }
            }
            case "info" -> {
                for (Map.Entry<String, String> e : pl.pack.info().entrySet()) {
                    s.sendMessage(pl.cfg.plain("pack-info-line", "key", e.getKey(), "value", e.getValue()));
                }
            }
            default -> s.sendMessage(pl.cfg.msg("usage-pack"));
        }
    }

    private void validate(CommandSender s, String[] a) {
        if (!can(s, "rakui.reload")) {
            deny(s);
            return;
        }
        Sched.async(() -> {
            List<String> names = new ArrayList<>();
            if (a.length >= 2) names.add(a[1].toLowerCase(Locale.ROOT));
            else names.addAll(pl.store.scanCodeNames());
            int total = 0;
            for (String n : names) {
                List<Ui.Issue> issues = pl.store.validate(n);
                for (Ui.Issue i : issues) {
                    total++;
                    if (total <= 30) Sched.tell(s, pl.cfg.plain("validate-issue", "issue", n + ".yml " + i));
                }
            }
            if (total == 0) Sched.tell(s, pl.cfg.msg("validate-ok", "count", String.valueOf(names.size())));
            else Sched.tell(s, pl.cfg.msg("validate-total", "count", String.valueOf(total)));
        });
    }

    private void var(CommandSender s, String[] a) {
        if (!admin(s)) {
            deny(s);
            return;
        }
        if (a.length < 4) {
            s.sendMessage(pl.cfg.msg("usage-var"));
            return;
        }
        String op = a[1].toLowerCase(Locale.ROOT);
        String who = a[2];
        String name = a[3];
        boolean global = who.equalsIgnoreCase("global");
        java.util.UUID id = null;
        if (!global) {
            Player online = Bukkit.getPlayerExact(who);
            if (online != null) id = online.getUniqueId();
            else {
                OfflinePlayer off = Bukkit.getOfflinePlayerIfCached(who);
                if (off == null) {
                    s.sendMessage(pl.cfg.msg("player-not-found", "player", who));
                    return;
                }
                id = off.getUniqueId();
            }
        }
        if (!Vars.validName(name)) {
            s.sendMessage(pl.cfg.msg("var-bad-name"));
            return;
        }
        switch (op) {
            case "set" -> {
                if (a.length < 5) {
                    s.sendMessage(pl.cfg.msg("usage-var"));
                    return;
                }
                String val = String.join(" ", Arrays.copyOfRange(a, 4, a.length));
                pl.vars.set(global, id, name, val);
                s.sendMessage(pl.cfg.msg("var-set", "name", name, "value", val, "who", who));
            }
            case "get" -> s.sendMessage(pl.cfg.msg("var-get", "name", name, "who", who,
                    "value", pl.vars.get(global, id, name)));
            case "reset" -> {
                pl.vars.reset(global, id, name);
                s.sendMessage(pl.cfg.msg("var-reset", "name", name, "who", who));
            }
            default -> s.sendMessage(pl.cfg.msg("usage-var"));
        }
    }

    private void platform(CommandSender s, String[] a) {
        if (!admin(s)) {
            deny(s);
            return;
        }
        Player t;
        if (a.length >= 2) {
            t = findPlayer(s, a[1]);
            if (t == null) return;
        } else if (s instanceof Player p) {
            t = p;
        } else {
            s.sendMessage(pl.cfg.msg("player-only"));
            return;
        }
        s.sendMessage(pl.cfg.msg("platform", "player", t.getName(),
                "platform", pl.hooks.isBedrock(t) ? "Bedrock (Floodgate)" : "Java"));
    }

    // ---------- tab complete ----------
    private static List<String> filter(List<String> src, String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String x : src) if (x.toLowerCase(Locale.ROOT).startsWith(p)) out.add(x);
        return out;
    }

    private static List<String> players() {
        List<String> l = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) l.add(p.getName());
        return l;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String alias, String[] a) {
        if (a.length == 1) {
            List<String> subs = new ArrayList<>();
            for (String x : SUBS) {
                boolean ok = switch (x) {
                    case "reload", "validate", "debug", "info" -> can(s, "rakui.reload");
                    case "editor" -> can(s, "rakui.editor");
                    case "pack" -> can(s, "rakui.pack");
                    case "var", "platform" -> admin(s);
                    default -> true;
                };
                if (ok) subs.add(x);
            }
            return filter(subs, a[0]);
        }
        String sub = a[0].toLowerCase(Locale.ROOT);
        if (a.length == 2) {
            switch (sub) {
                case "open": {
                    List<String> n = new ArrayList<>();
                    for (String u : pl.store.all().keySet()) if (canOpen(s, u)) n.add(u);
                    return filter(n, a[1]);
                }
                case "info", "validate":
                    return filter(new ArrayList<>(pl.store.all().keySet()), a[1]);
                case "close", "platform":
                    return filter(players(), a[1]);
                case "reload":
                    return filter(SCOPES, a[1]);
                case "pack":
                    return filter(List.of("build", "send", "info"), a[1]);
                case "var":
                    return filter(List.of("set", "get", "reset"), a[1]);
                default:
                    return List.of();
            }
        }
        if (a.length == 3) {
            switch (sub) {
                case "open":
                    return can(s, "rakui.open.other") ? filter(players(), a[2]) : List.of();
                case "pack":
                    return a[1].equalsIgnoreCase("send") ? filter(players(), a[2]) : List.of();
                case "var": {
                    List<String> l = new ArrayList<>(players());
                    l.add("global");
                    return filter(l, a[2]);
                }
                default:
                    return List.of();
            }
        }
        if (a.length == 4 && sub.equals("var")) {
            TreeSet<String> names = new TreeSet<>(pl.vars.allGlobal().keySet());
            Player t = Bukkit.getPlayerExact(a[2]);
            if (t != null) names.addAll(pl.vars.allOf(t.getUniqueId()).keySet());
            return filter(new ArrayList<>(names), a[3]);
        }
        return List.of();
    }
}
