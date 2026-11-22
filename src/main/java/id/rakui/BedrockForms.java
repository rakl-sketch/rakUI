package id.rakui;

import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Form Bedrock (Floodgate/Cumulus) via reflection dari data UI yang sama. Logika klik identik. */
public final class BedrockForms {
    private final RakUI pl;

    public BedrockForms(RakUI pl) {
        this.pl = pl;
    }

    private static final class Entry {
        String label;
        Ui.El el;
        Map<String, String> locals = Map.of();
    }

    public void open(Player p, Ui ui) {
        try {
            String type = String.valueOf(ui.bedrock.getOrDefault("type", "simple")).toLowerCase();
            String title = plainText(String.valueOf(ui.bedrock.getOrDefault("title", ui.title)));
            StringBuilder content = new StringBuilder();
            String custom = String.valueOf(ui.bedrock.getOrDefault("content", ""));
            if (!custom.isEmpty()) content.append(plainText(pl.engine.expand(p, null, custom))).append('\n');
            List<Entry> entries = new ArrayList<>();
            for (Ui.El el : ui.elements) {
                if (el.type.equals("text") && custom.isEmpty()) {
                    content.append(plainText(pl.engine.expand(p, null, el.text))).append('\n');
                } else if (el.type.equals("button")) {
                    Entry en = new Entry();
                    en.el = el;
                    String lb = el.label.isEmpty() ? el.text : el.label;
                    en.label = plainText(pl.engine.expand(p, null, lb.isEmpty() ? el.id : lb));
                    entries.add(en);
                } else if (el.type.equals("list")) {
                    List<String> data = listData(p, el);
                    for (int i = 0; i < data.size() && i < 50; i++) {
                        Entry en = new Entry();
                        en.el = el;
                        en.locals = Map.of("item", data.get(i), "index", String.valueOf(i + 1));
                        en.label = plainText(pl.engine.expand(p, en.locals, el.text.isEmpty() ? "{item}" : el.text));
                        entries.add(en);
                    }
                }
            }
            if (entries.isEmpty()) {
                p.sendMessage(pl.cfg.msg("bedrock-empty", "ui", ui.name));
                return;
            }
            pl.engine.run(p, ui.name, ui.on.get("open"), Map.of());
            if (type.equals("custom")) sendCustom(p, ui, title, content.toString(), entries);
            else sendSimple(p, ui, title, content.toString(), entries);
        } catch (Throwable ex) {
            pl.getLogger().warning("Gagal mengirim form Bedrock '" + ui.name + "': " + ex);
            p.sendMessage(pl.cfg.msg("bedrock-fail", "ui", ui.name));
        }
    }

    private List<String> listData(Player p, Ui.El el) {
        List<String> out = new ArrayList<>();
        String src = el.source == null ? "static" : el.source;
        if (src.equals("players")) {
            for (Player o : org.bukkit.Bukkit.getOnlinePlayers()) out.add(o.getName());
        } else if (src.equals("worlds")) {
            for (org.bukkit.World w : org.bukkit.Bukkit.getWorlds()) out.add(w.getName());
        } else if (src.startsWith("var:")) {
            String v = pl.engine.expand(p, null, "{" + src.substring(4) + "}");
            if (!v.isEmpty()) for (String s : v.split(",")) out.add(s.trim());
        } else {
            for (String s : el.items) out.add(pl.engine.expand(p, null, s));
        }
        return out;
    }

    static String plainText(String s) {
        String t = s == null ? "" : s.replaceAll("&#[0-9a-fA-F]{6}", "").replaceAll("&[0-9a-fk-orA-FK-OR]", "");
        return t.replaceAll("§[0-9a-fk-orA-FK-OR]", "");
    }

    private void picked(Player p, Ui ui, Entry en) {
        Sched.player(p, () -> {
            pl.engine.run(p, ui.name, en.el.on.get("left"), en.locals);
            if (pl.cfg.bedrockReopen && pl.store.get(ui.name) != null && pl.ui.currentName(p).equals(ui.name)) {
                open(p, pl.store.get(ui.name));
            }
        });
    }

    private void sendSimple(Player p, Ui ui, String title, String content, List<Entry> entries) throws Exception {
        Class<?> sf = Class.forName("org.geysermc.cumulus.form.SimpleForm");
        Object b = sf.getMethod("builder").invoke(null);
        call(b, "title", title);
        call(b, "content", content);
        for (Entry en : entries) call(b, "button", en.label);
        Consumer<Object> handler = resp -> {
            try {
                int id = ((Number) call(resp, "clickedButtonId")).intValue();
                if (id >= 0 && id < entries.size()) picked(p, ui, entries.get(id));
            } catch (Throwable ex) {
                pl.getLogger().warning("Respon form Bedrock gagal diproses: " + ex);
            }
        };
        call(b, "validResultHandler", handler);
        sendForm(p, b);
    }

    private void sendCustom(Player p, Ui ui, String title, String content, List<Entry> entries) throws Exception {
        Class<?> cf = Class.forName("org.geysermc.cumulus.form.CustomForm");
        Object b = cf.getMethod("builder").invoke(null);
        call(b, "title", title);
        int labels = 0;
        for (String line : content.split("\n")) {
            if (line.isBlank()) continue;
            call(b, "label", line);
            labels++;
        }
        List<String> opts = new ArrayList<>();
        for (Entry en : entries) opts.add(en.label);
        call(b, "dropdown", "Pilih", opts.toArray(new String[0]));
        final int idx = labels;
        Consumer<Object> handler = resp -> {
            try {
                int id = ((Number) call(resp, "asDropdown", idx)).intValue();
                if (id >= 0 && id < entries.size()) picked(p, ui, entries.get(id));
            } catch (Throwable ex) {
                pl.getLogger().warning("Respon form Bedrock gagal diproses: " + ex);
            }
        };
        call(b, "validResultHandler", handler);
        sendForm(p, b);
    }

    private void sendForm(Player p, Object builder) throws Exception {
        Object api = pl.hooks.floodgateApi;
        for (Method m : api.getClass().getMethods()) {
            if (m.getName().equals("sendForm") && m.getParameterCount() == 2
                    && m.getParameterTypes()[0] == java.util.UUID.class
                    && m.getParameterTypes()[1].isAssignableFrom(builder.getClass())) {
                m.invoke(api, p.getUniqueId(), builder);
                return;
            }
        }
        throw new IllegalStateException("FloodgateApi.sendForm tidak cocok dengan builder");
    }

    private static Class<?> wrap(Class<?> c) {
        if (!c.isPrimitive()) return c;
        if (c == int.class) return Integer.class;
        if (c == boolean.class) return Boolean.class;
        if (c == double.class) return Double.class;
        if (c == long.class) return Long.class;
        if (c == float.class) return Float.class;
        return c;
    }

    /** Panggil method publik berdasarkan nama + argumen (cocokkan tipe, dukung varargs String[]). */
    private static Object call(Object target, String name, Object... args) throws Exception {
        for (Method m : target.getClass().getMethods()) {
            if (!m.getName().equals(name) || m.getParameterCount() != args.length) continue;
            Class<?>[] pt = m.getParameterTypes();
            boolean ok = true;
            for (int i = 0; i < pt.length; i++) {
                if (!wrap(pt[i]).isAssignableFrom(args[i].getClass())) {
                    ok = false;
                    break;
                }
            }
            if (!ok) continue;
            try {
                m.setAccessible(true);
            } catch (Throwable ignored) {
                // lanjut tanpa setAccessible
            }
            return m.invoke(target, args);
        }
        throw new NoSuchMethodException(name + " pada " + target.getClass().getName());
    }
}
