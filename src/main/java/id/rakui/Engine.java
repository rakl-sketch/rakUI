package id.rakui;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Mesin logika kartu "jika... maka": kondisi, aksi, ekspresi. */
public final class Engine {
    public static final Set<String> OPS = Set.of("==", "!=", ">", "<", ">=", "<=", "contains", "startswith", "endswith");
    private static final Pattern VAR = Pattern.compile("\\{([A-Za-z0-9_:\\-]{1,40})}");
    private static final int MAX_STEPS = 5000;
    private static final int MAX_LOOP = 500;

    private final RakUI pl;
    private final Map<String, Long> cooldowns = new ConcurrentHashMap<>();
    private volatile Map<String, String> soundMap;

    public Engine(RakUI pl) {
        this.pl = pl;
    }

    public static final class Ctx {
        final Player p;
        final String ui;
        final Map<String, String> locals;
        int steps;

        public Ctx(Player p, String ui, Map<String, String> locals) {
            this.p = p;
            this.ui = ui == null ? "" : ui;
            this.locals = locals == null ? new HashMap<>() : new HashMap<>(locals);
        }
    }

    // ---------- entry ----------
    public void run(Player p, String ui, List<Object> actions, Map<String, String> locals) {
        if (actions == null || actions.isEmpty() || p == null || !p.isOnline()) return;
        Ctx c = new Ctx(p, ui, locals);
        try {
            exec(c, actions, 0, () -> {});
        } catch (Throwable ex) {
            pl.getLogger().warning("Error menjalankan aksi UI '" + ui + "': " + ex);
        }
    }

    private void exec(Ctx c, List<Object> acts, int idx, Runnable done) {
        for (int i = idx; i < acts.size(); i++) {
            if (++c.steps > MAX_STEPS) {
                pl.getLogger().warning("Aksi dihentikan: melebihi " + MAX_STEPS + " langkah (UI " + c.ui + ")");
                return;
            }
            if (!(acts.get(i) instanceof Map<?, ?> raw)) continue;
            @SuppressWarnings("unchecked")
            Map<String, Object> a = (Map<String, Object>) raw;
            final int next = i + 1;
            if (a.containsKey("delay")) {
                long t = (long) Math.max(1, Math.min(72000, UiStore.num(expandEval(c, a.get("delay")), 1)));
                Sched.playerLater(c.p, () -> {
                    if (c.p.isOnline()) exec(c, acts, next, done);
                }, t);
                return;
            }
            if (a.containsKey("if")) {
                boolean ok = true;
                if (a.get("if") instanceof List<?> conds) {
                    for (Object co : conds) {
                        if (!cond(c, co)) {
                            ok = false;
                            break;
                        }
                    }
                }
                Object branch = ok ? a.get("then") : a.get("else");
                if (branch instanceof List<?> bl) {
                    @SuppressWarnings("unchecked")
                    List<Object> b = (List<Object>) bl;
                    exec(c, b, 0, () -> exec(c, acts, next, done));
                    return;
                }
                continue;
            }
            if (a.containsKey("loop")) {
                int times = (int) Math.max(0, Math.min(MAX_LOOP, UiStore.num(expandEval(c, a.get("loop")), 0)));
                long every = (long) Math.max(0, UiStore.num(expandEval(c, a.get("every")), 0));
                if (a.get("do") instanceof List<?> bl) {
                    @SuppressWarnings("unchecked")
                    List<Object> body = (List<Object>) bl;
                    loop(c, body, times, 0, every, () -> exec(c, acts, next, done));
                    return;
                }
                continue;
            }
            single(c, a);
        }
        done.run();
    }

    private void loop(Ctx c, List<Object> body, int times, int i, long every, Runnable done) {
        if (i >= times || !c.p.isOnline()) {
            done.run();
            return;
        }
        c.locals.put("i", String.valueOf(i + 1));
        exec(c, body, 0, () -> {
            if (every > 0) Sched.playerLater(c.p, () -> loop(c, body, times, i + 1, every, done), every);
            else loop(c, body, times, i + 1, every, done);
        });
    }

    private Object expandEval(Ctx c, Object o) {
        return o == null ? "" : eval(expand(c.p, c.locals, String.valueOf(o)));
    }

    private static String s(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static boolean bool(Object o) {
        return o instanceof Boolean b ? b : "true".equalsIgnoreCase(s(o));
    }

    private void single(Ctx c, Map<String, Object> a) {
        Player p = c.p;
        if (a.containsKey("command")) {
            String cmd = expand(p, c.locals, s(a.get("command"))).trim();
            if (cmd.startsWith("/")) cmd = cmd.substring(1);
            if (!cmd.isEmpty()) p.performCommand(cmd);
        } else if (a.containsKey("console")) {
            if (!pl.cfg.allowConsole) {
                pl.getLogger().warning("Aksi console diblokir (security.allow-console-actions=false)");
                return;
            }
            String cmd = expand(p, c.locals, s(a.get("console"))).trim();
            if (cmd.startsWith("/")) cmd = cmd.substring(1);
            final String fc = cmd;
            if (!fc.isEmpty()) Sched.global(() -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), fc));
        } else if (a.containsKey("open")) {
            pl.ui.open(p, expand(p, c.locals, s(a.get("open"))).trim().toLowerCase());
        } else if (a.containsKey("close")) {
            pl.ui.close(p);
        } else if (a.containsKey("back")) {
            pl.ui.back(p);
        } else if (a.containsKey("message")) {
            p.sendMessage(Cfg.color(expand(p, c.locals, s(a.get("message")))));
        } else if (a.containsKey("actionbar")) {
            p.sendActionBar(Cfg.color(expand(p, c.locals, s(a.get("actionbar")))));
        } else if (a.containsKey("sound")) {
            sound(p, expand(p, c.locals, s(a.get("sound"))));
        } else if (a.containsKey("set")) {
            String name = s(a.get("set"));
            String val = evalStr(expand(p, c.locals, s(a.get("value"))));
            pl.vars.set(bool(a.get("global")), p.getUniqueId(), name, val);
        } else if (a.containsKey("page")) {
            pl.ui.page(p, expand(p, c.locals, s(a.get("page"))).trim());
        } else if (a.containsKey("money")) {
            double amt = UiStore.num(eval(expand(p, c.locals, s(a.get("money")))), 0);
            if (!pl.hooks.money(p, amt)) {
                p.sendMessage(pl.cfg.msg("money-fail"));
            }
        }
    }

    // ---------- sound ----------
    public void sound(Player p, String spec) {
        String[] parts = spec.split(";");
        String name = parts[0].trim();
        float vol = 1f, pitch = 1f;
        try {
            if (parts.length > 1) vol = Float.parseFloat(parts[1].trim());
            if (parts.length > 2) pitch = Float.parseFloat(parts[2].trim());
        } catch (NumberFormatException ignored) {
            // pakai default
        }
        if (name.isEmpty()) return;
        String key = name;
        if (!name.contains(".") && !name.contains(":")) key = soundKey(name);
        p.playSound(p.getLocation(), key.toLowerCase(Locale.ROOT), vol, pitch);
    }

    private String soundKey(String enumName) {
        Map<String, String> m = soundMap;
        if (m == null) {
            m = new HashMap<>();
            try {
                for (Sound snd : Registry.SOUNDS) {
                    String k = snd.getKey().getKey();
                    m.put(k.replace('.', '_').toUpperCase(Locale.ROOT), k);
                }
            } catch (Throwable ignored) {
                // biarkan kosong
            }
            soundMap = m;
        }
        String k = m.get(enumName.toUpperCase(Locale.ROOT));
        return k == null ? enumName.toLowerCase(Locale.ROOT).replace('_', '.') : k;
    }

    // ---------- kondisi ----------
    public boolean cond(Ctx c, Object o) {
        if (!(o instanceof Map<?, ?> raw)) return false;
        @SuppressWarnings("unchecked")
        Map<String, Object> m = (Map<String, Object>) raw;
        boolean not = bool(m.get("not"));
        Player p = c.p;
        boolean r;
        if (m.containsKey("perm")) {
            r = p.hasPermission(expand(p, c.locals, s(m.get("perm"))).trim());
        } else if (m.containsKey("money")) {
            double need = UiStore.num(eval(expand(p, c.locals, s(m.get("money")))), 0);
            r = pl.hooks.hasVault() && pl.hooks.balance(p) >= need;
        } else if (m.containsKey("placeholder")) {
            String left = expand(p, c.locals, s(m.get("placeholder")));
            r = compare(left, s(m.get("op")), expand(p, c.locals, s(m.get("value"))));
        } else if (m.containsKey("var")) {
            String left = pl.vars.get(bool(m.get("global")), p.getUniqueId(), s(m.get("var")));
            r = compare(left, s(m.get("op")), expand(p, c.locals, s(m.get("value"))));
        } else if (m.containsKey("cooldown")) {
            double sec = UiStore.num(eval(expand(p, c.locals, s(m.get("cooldown")))), 1);
            String key = p.getUniqueId() + ":" + c.ui + ":" + (m.containsKey("key") ? s(m.get("key")) : "default");
            long now = System.currentTimeMillis();
            Long exp = cooldowns.get(key);
            boolean onCd = exp != null && now < exp;
            if (not) return onCd;
            if (onCd) return false;
            cooldowns.put(key, now + (long) (sec * 1000));
            return true;
        } else if (m.containsKey("has-item")) {
            r = hasItem(p, expand(p, c.locals, s(m.get("has-item"))));
        } else {
            r = false;
        }
        return not != r;
    }

    private static boolean hasItem(Player p, String spec) {
        String[] sp = spec.split(":");
        Material mat = Material.matchMaterial(sp[0].trim());
        if (mat == null || mat.isAir()) return false;
        int n = 1;
        if (sp.length > 1) n = (int) Math.max(1, UiStore.num(sp[1], 1));
        return p.getInventory().containsAtLeast(new ItemStack(mat), n);
    }

    public static boolean compare(String left, String op, String right) {
        if (op == null || op.isEmpty()) op = "==";
        Object l = eval(left), r = eval(right);
        Double ln = asNum(l), rn = asNum(r);
        String ls = String.valueOf(l), rs = String.valueOf(r);
        switch (op) {
            case "contains":
                return ls.toLowerCase().contains(rs.toLowerCase());
            case "startswith":
                return ls.toLowerCase().startsWith(rs.toLowerCase());
            case "endswith":
                return ls.toLowerCase().endsWith(rs.toLowerCase());
            default:
                break;
        }
        int cmp;
        if (ln != null && rn != null) cmp = Double.compare(ln, rn);
        else cmp = ls.compareToIgnoreCase(rs);
        switch (op) {
            case "==":
                return cmp == 0;
            case "!=":
                return cmp != 0;
            case ">":
                return cmp > 0;
            case "<":
                return cmp < 0;
            case ">=":
                return cmp >= 0;
            case "<=":
                return cmp <= 0;
            default:
                return false;
        }
    }

    private static Double asNum(Object o) {
        if (o instanceof Double d) return d;
        try {
            return Double.parseDouble(String.valueOf(o).trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    // ---------- ekspansi {var} dan %papi% ----------
    public String expand(Player p, Map<String, String> locals, String text) {
        if (text == null) return "";
        String out = text;
        if (out.indexOf('{') >= 0) {
            Matcher m = VAR.matcher(out);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                m.appendReplacement(sb, Matcher.quoteReplacement(resolve(p, locals, m.group(1))));
            }
            m.appendTail(sb);
            out = sb.toString();
        }
        return pl.hooks.papi(p, out);
    }

    private String resolve(Player p, Map<String, String> locals, String key) {
        if (locals != null && locals.containsKey(key)) return locals.get(key);
        switch (key) {
            case "player":
                return p.getName();
            case "uuid":
                return p.getUniqueId().toString();
            case "page":
                return String.valueOf(pl.ui.pageOf(p)[0]);
            case "pages":
                return String.valueOf(pl.ui.pageOf(p)[1]);
            case "ui":
                return pl.ui.currentName(p);
            default:
                break;
        }
        if (key.startsWith("g:")) return pl.vars.get(true, null, key.substring(2));
        String v = pl.vars.get(false, p.getUniqueId(), key);
        if (v.isEmpty()) v = pl.vars.get(true, null, key);
        return v;
    }

    // ---------- evaluasi aritmatika ----------
    /** Jika string adalah ekspresi angka valid, kembalikan Double; jika tidak, kembalikan String aslinya. */
    public static Object eval(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.isEmpty()) return s;
        try {
            Parser ps = new Parser(t);
            double d = ps.expr();
            ps.skip();
            if (ps.pos != t.length() || Double.isNaN(d) || Double.isInfinite(d)) return s;
            return d;
        } catch (RuntimeException ex) {
            return s;
        }
    }

    /** Sama seperti eval tapi hasilnya selalu String (bulat tanpa .0). */
    public static String evalStr(String s) {
        Object o = eval(s);
        if (o instanceof Double d) return fmt(d);
        return String.valueOf(o);
    }

    public static String fmt(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
        String r = String.format(Locale.ROOT, "%.4f", d);
        r = r.replaceAll("0+$", "");
        return r.endsWith(".") ? r.substring(0, r.length() - 1) : r;
    }

    private static final class Parser {
        final String s;
        int pos;

        Parser(String s) {
            this.s = s;
        }

        void skip() {
            while (pos < s.length() && s.charAt(pos) == ' ') pos++;
        }

        double expr() {
            double v = term();
            while (true) {
                skip();
                if (pos >= s.length()) return v;
                char c = s.charAt(pos);
                if (c == '+') {
                    pos++;
                    v += term();
                } else if (c == '-') {
                    pos++;
                    v -= term();
                } else return v;
            }
        }

        double term() {
            double v = factor();
            while (true) {
                skip();
                if (pos >= s.length()) return v;
                char c = s.charAt(pos);
                if (c == '*') {
                    pos++;
                    v *= factor();
                } else if (c == '/') {
                    pos++;
                    double d = factor();
                    if (d == 0) throw new ArithmeticException("div0");
                    v /= d;
                } else if (c == '%') {
                    pos++;
                    double d = factor();
                    if (d == 0) throw new ArithmeticException("mod0");
                    v %= d;
                } else return v;
            }
        }

        double factor() {
            skip();
            if (pos >= s.length()) throw new IllegalArgumentException("eof");
            char c = s.charAt(pos);
            if (c == '-') {
                pos++;
                return -factor();
            }
            if (c == '+') {
                pos++;
                return factor();
            }
            if (c == '(') {
                pos++;
                double v = expr();
                skip();
                if (pos >= s.length() || s.charAt(pos) != ')') throw new IllegalArgumentException("paren");
                pos++;
                return v;
            }
            int st = pos;
            while (pos < s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '.')) pos++;
            if (st == pos) throw new IllegalArgumentException("num");
            return Double.parseDouble(s.substring(st, pos));
        }
    }
}
