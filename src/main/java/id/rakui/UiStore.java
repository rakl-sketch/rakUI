package id.rakui;

import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Scan, validasi (dengan nomor baris), dan simpan semua UI. */
public final class UiStore {
    static final Set<String> TYPES = Set.of("image", "button", "text", "item", "bar", "list");
    static final Set<String> ROOT_KEYS = Set.of("name", "title", "bedrock", "on", "elements");
    static final Set<String> EL_KEYS = Set.of("id", "type", "image", "hover", "click", "text", "text-size", "x", "y",
            "w", "h", "z", "frames", "frame-ticks", "on", "item", "amount", "model", "value", "max", "color",
            "bg-color", "source", "items", "rows", "row-h", "label");
    static final Set<String> EL_TRIGGERS = Set.of("left", "right", "hover");
    static final Set<String> UI_TRIGGERS = Set.of("open", "close");
    static final Set<String> ACT_PRIMARY = Set.of("command", "console", "open", "close", "back", "message",
            "actionbar", "sound", "set", "delay", "loop", "page", "money", "if");
    static final Set<String> ACT_MOD = Set.of("value", "global", "do", "then", "else", "every");
    static final Set<String> COND_PRIMARY = Set.of("perm", "money", "placeholder", "var", "cooldown", "has-item");
    static final Set<String> COND_MOD = Set.of("not", "op", "value", "global", "key");
    static final Set<String> NUM_KEYS = Set.of("x", "y", "w", "h", "z", "text-size", "frame-ticks", "rows", "row-h");
    public static final String NAME_RE = "[a-z0-9_\\-]{1,32}";

    private final RakUI pl;
    private volatile Map<String, Ui> uis = new TreeMap<>();
    private volatile Set<String> pngs = new TreeSet<>();

    public UiStore(RakUI pl) {
        this.pl = pl;
    }

    public File codeDir() {
        return new File(pl.getDataFolder(), "code");
    }

    public File pngDir() {
        return new File(pl.getDataFolder(), "png");
    }

    public Ui get(String name) {
        return name == null ? null : uis.get(name.toLowerCase());
    }

    public Map<String, Ui> all() {
        return uis;
    }

    public Set<String> pngNames() {
        return pngs;
    }

    public static String texKey(String fileName) {
        String n = fileName.toLowerCase();
        if (n.endsWith(".png")) n = n.substring(0, n.length() - 4);
        return n.matches("[a-z0-9_]{1,40}") ? n : null;
    }

    public Set<String> scanCodeNames() {
        Set<String> out = new TreeSet<>();
        File[] fs = codeDir().listFiles();
        if (fs != null) {
            for (File f : fs) {
                String fn = f.getName().toLowerCase();
                if (f.isFile() && (fn.endsWith(".yml") || fn.endsWith(".yaml"))) {
                    String n = fn.substring(0, fn.lastIndexOf('.'));
                    if (n.matches(NAME_RE)) out.add(n);
                }
            }
        }
        return out;
    }

    public Set<String> scanPngs() {
        Set<String> out = new TreeSet<>();
        File[] fs = pngDir().listFiles();
        if (fs != null) {
            for (File f : fs) {
                if (!f.isFile() || !f.getName().toLowerCase().endsWith(".png")) continue;
                String k = texKey(f.getName());
                if (k == null) pl.getLogger().warning("Nama png diabaikan (hanya a-z 0-9 _): " + f.getName());
                else out.add(k);
            }
        }
        return out;
    }

    /** Muat ulang semua UI. Dipanggil dari thread async. Return daftar pesan ringkas. */
    public List<String> reloadCode() {
        List<String> report = new ArrayList<>();
        Set<String> png = scanPngs();
        Map<String, Ui> next = new TreeMap<>();
        File[] fs = codeDir().listFiles();
        if (fs != null) {
            Arrays.sort(fs);
            for (File f : fs) {
                String fn = f.getName().toLowerCase();
                if (!f.isFile() || !(fn.endsWith(".yml") || fn.endsWith(".yaml"))) continue;
                String name = fn.substring(0, fn.lastIndexOf('.'));
                if (!name.matches(NAME_RE)) {
                    report.add("Lewati " + f.getName() + ": nama file harus a-z 0-9 _ -");
                    continue;
                }
                List<Ui.Issue> issues = new ArrayList<>();
                Ui ui = parseFile(f, name, png, issues);
                for (Ui.Issue i : issues) report.add(name + ".yml " + i);
                if (ui != null) next.put(name, ui);
            }
        }
        this.pngs = png;
        this.uis = next;
        return report;
    }

    public List<Ui.Issue> validate(String name) {
        List<Ui.Issue> issues = new ArrayList<>();
        File f = new File(codeDir(), name + ".yml");
        if (!f.isFile()) {
            issues.add(new Ui.Issue(0, true, "file code/" + name + ".yml tidak ada"));
            return issues;
        }
        parseFile(f, name, scanPngs(), issues);
        return issues;
    }

    private Ui parseFile(File f, String name, Set<String> png, List<Ui.Issue> issues) {
        String text;
        try {
            text = Files.readString(f.toPath(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            issues.add(new Ui.Issue(0, true, "gagal membaca file: " + ex.getMessage()));
            return null;
        }
        return parseText(text, name, png, issues);
    }

    @SuppressWarnings("unchecked")
    public Ui parseText(String text, String name, Set<String> png, List<Ui.Issue> issues) {
        Node root;
        try {
            root = new Yaml().compose(new StringReader(text));
        } catch (Throwable ex) {
            String m = String.valueOf(ex.getMessage());
            int line = 0;
            if (ex instanceof org.yaml.snakeyaml.error.MarkedYAMLException my && my.getProblemMark() != null) {
                line = my.getProblemMark().getLine() + 1;
                m = my.getProblem();
            }
            issues.add(new Ui.Issue(line, true, "YAML rusak: " + m));
            return null;
        }
        if (!(root instanceof MappingNode rm)) {
            issues.add(new Ui.Issue(1, true, "isi file harus berupa map (title:, elements:, ...)"));
            return null;
        }
        int before = issues.size();
        checkKeys(rm, ROOT_KEYS, "UI", issues);
        Node els = child(rm, "elements");
        if (els == null) issues.add(new Ui.Issue(line(rm), true, "kunci 'elements' wajib ada"));
        else if (!(els instanceof SequenceNode es)) issues.add(new Ui.Issue(line(els), true, "'elements' harus list"));
        else {
            Set<String> ids = new HashSet<>();
            for (Node n : es.getValue()) checkElement(n, ids, png, issues);
        }
        Node on = child(rm, "on");
        if (on != null) checkOn(on, UI_TRIGGERS, issues);
        boolean bad = false;
        for (int i = before; i < issues.size(); i++) if (issues.get(i).error) bad = true;
        if (bad) return null;
        try {
            Object o = loadYaml(text);
            return build((Map<String, Object>) o, name);
        } catch (Throwable ex) {
            issues.add(new Ui.Issue(0, true, "gagal membangun UI: " + ex.getMessage()));
            return null;
        }
    }

    /** Load YAML; kunci boolean hasil YAML 1.1 (on/off) dikembalikan menjadi teks "on"/"off". */
    public static Object loadYaml(String text) {
        return fixKeys(new Yaml().load(text));
    }

    private static Object fixKeys(Object o) {
        if (o instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                Object k = e.getKey();
                String ks = k instanceof Boolean b ? (b ? "on" : "off") : String.valueOf(k);
                out.put(ks, fixKeys(e.getValue()));
            }
            return out;
        }
        if (o instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object x : l) out.add(fixKeys(x));
            return out;
        }
        return o;
    }

    private static int line(Node n) {
        return n.getStartMark() == null ? 0 : n.getStartMark().getLine() + 1;
    }

    private static Node child(MappingNode m, String key) {
        for (NodeTuple t : m.getValue()) {
            if (t.getKeyNode() instanceof ScalarNode k && k.getValue().equals(key)) return t.getValueNode();
        }
        return null;
    }

    private static String scalar(Node n) {
        return n instanceof ScalarNode s ? s.getValue() : null;
    }

    private void checkKeys(MappingNode m, Set<String> allowed, String what, List<Ui.Issue> issues) {
        for (NodeTuple t : m.getValue()) {
            String k = scalar(t.getKeyNode());
            if (k == null) issues.add(new Ui.Issue(line(t.getKeyNode()), true, "kunci harus teks"));
            else if (!allowed.contains(k)) {
                issues.add(new Ui.Issue(line(t.getKeyNode()), false, "kunci '" + k + "' tidak dikenal di " + what));
            }
        }
    }

    private void checkElement(Node n, Set<String> ids, Set<String> png, List<Ui.Issue> issues) {
        if (!(n instanceof MappingNode m)) {
            issues.add(new Ui.Issue(line(n), true, "tiap elemen harus berupa map"));
            return;
        }
        checkKeys(m, EL_KEYS, "elemen", issues);
        String type = scalar(child(m, "type") == null ? m : child(m, "type"));
        Node tn = child(m, "type");
        if (tn == null || type == null || !TYPES.contains(type)) {
            issues.add(new Ui.Issue(line(tn == null ? m : tn), true,
                    "type wajib salah satu: " + String.join(", ", new TreeSet<>(TYPES))));
            return;
        }
        Node idn = child(m, "id");
        String id = scalar(idn);
        if (id == null || !id.matches("[A-Za-z0-9_\\-]{1,40}")) {
            issues.add(new Ui.Issue(line(idn == null ? m : idn), true, "id wajib (huruf/angka/_/-, maks 40)"));
        } else if (!ids.add(id)) {
            issues.add(new Ui.Issue(line(idn), true, "id ganda: " + id));
        }
        for (NodeTuple t : m.getValue()) {
            String k = scalar(t.getKeyNode());
            if (k != null && NUM_KEYS.contains(k) && !isNumber(scalar(t.getValueNode()))) {
                issues.add(new Ui.Issue(line(t.getValueNode()), true, "'" + k + "' harus angka"));
            }
        }
        for (String req : new String[]{"x", "y"}) {
            if (child(m, req) == null) issues.add(new Ui.Issue(line(m), true, "'" + req + "' wajib ada"));
        }
        if (!type.equals("text") && !type.equals("item")) {
            for (String req : new String[]{"w", "h"}) {
                if (child(m, req) == null) issues.add(new Ui.Issue(line(m), true, "'" + req + "' wajib ada"));
            }
        }
        if (type.equals("image") || type.equals("button")) {
            if (child(m, "image") == null && child(m, "frames") == null) {
                issues.add(new Ui.Issue(line(m), true, "'image' atau 'frames' wajib untuk " + type));
            }
        }
        if (type.equals("item") && child(m, "item") == null) {
            issues.add(new Ui.Issue(line(m), true, "'item' (nama material) wajib untuk type item"));
        }
        for (String tk : new String[]{"image", "hover", "click"}) {
            Node tnode = child(m, tk);
            String v = scalar(tnode);
            if (v != null && !v.isEmpty() && !png.contains(v.toLowerCase())) {
                issues.add(new Ui.Issue(line(tnode), false, "png '" + v + "' tidak ada di folder png/"));
            }
        }
        Node fr = child(m, "frames");
        if (fr != null) {
            if (!(fr instanceof SequenceNode fs)) issues.add(new Ui.Issue(line(fr), true, "'frames' harus list"));
            else for (Node f : fs.getValue()) {
                String v = scalar(f);
                if (v == null || !png.contains(v.toLowerCase())) {
                    issues.add(new Ui.Issue(line(f), false, "frame png '" + v + "' tidak ada"));
                }
            }
        }
        Node on = child(m, "on");
        if (on != null) checkOn(on, EL_TRIGGERS, issues);
    }

    static boolean isNumber(String s) {
        if (s == null) return false;
        try {
            double d = Double.parseDouble(s.trim());
            return !Double.isNaN(d) && !Double.isInfinite(d);
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private void checkOn(Node on, Set<String> allowed, List<Ui.Issue> issues) {
        if (!(on instanceof MappingNode om)) {
            issues.add(new Ui.Issue(line(on), true, "'on' harus map trigger"));
            return;
        }
        for (NodeTuple t : om.getValue()) {
            String k = scalar(t.getKeyNode());
            if (k == null || !allowed.contains(k)) {
                issues.add(new Ui.Issue(line(t.getKeyNode()), true,
                        "trigger '" + k + "' tidak valid. Pilihan: " + String.join(", ", allowed)));
                continue;
            }
            checkActions(t.getValueNode(), issues, 0);
        }
    }

    private void checkActions(Node n, List<Ui.Issue> issues, int depth) {
        if (depth > 10) {
            issues.add(new Ui.Issue(line(n), true, "if/loop bersarang terlalu dalam (maks 10)"));
            return;
        }
        if (!(n instanceof SequenceNode s)) {
            issues.add(new Ui.Issue(line(n), true, "daftar aksi harus berupa list"));
            return;
        }
        for (Node a : s.getValue()) {
            if (!(a instanceof MappingNode am)) {
                issues.add(new Ui.Issue(line(a), true, "aksi harus berupa map, contoh: - message: \"halo\""));
                continue;
            }
            int primary = 0;
            String pk = null;
            for (NodeTuple t : am.getValue()) {
                String k = scalar(t.getKeyNode());
                if (k == null) continue;
                if (ACT_PRIMARY.contains(k)) {
                    primary++;
                    pk = k;
                } else if (!ACT_MOD.contains(k)) {
                    issues.add(new Ui.Issue(line(t.getKeyNode()), true, "aksi tidak dikenal: '" + k + "'"));
                }
            }
            if (primary != 1) {
                issues.add(new Ui.Issue(line(a), true, "tiap aksi harus punya tepat satu jenis ("
                        + String.join(", ", new TreeSet<>(ACT_PRIMARY)) + ")"));
                continue;
            }
            if (pk.equals("if")) {
                Node c = child(am, "if");
                if (!(c instanceof SequenceNode cs)) issues.add(new Ui.Issue(line(c), true, "'if' harus list kondisi"));
                else for (Node cn : cs.getValue()) checkCond(cn, issues);
                Node th = child(am, "then");
                if (th == null) issues.add(new Ui.Issue(line(a), true, "'if' butuh 'then'"));
                else checkActions(th, issues, depth + 1);
                Node el = child(am, "else");
                if (el != null) checkActions(el, issues, depth + 1);
            } else if (pk.equals("loop")) {
                if (!isNumber(scalar(child(am, "loop")))) issues.add(new Ui.Issue(line(a), true, "'loop' harus angka"));
                Node d = child(am, "do");
                if (d == null) issues.add(new Ui.Issue(line(a), true, "'loop' butuh 'do'"));
                else checkActions(d, issues, depth + 1);
            } else if (pk.equals("delay") && !isNumber(scalar(child(am, "delay")))) {
                issues.add(new Ui.Issue(line(a), true, "'delay' harus angka (tick)"));
            } else if (pk.equals("set") && child(am, "value") == null) {
                issues.add(new Ui.Issue(line(a), true, "'set' butuh 'value'"));
            }
        }
    }

    private void checkCond(Node n, List<Ui.Issue> issues) {
        if (!(n instanceof MappingNode m)) {
            issues.add(new Ui.Issue(line(n), true, "kondisi harus map, contoh: - perm: \"vip\""));
            return;
        }
        int primary = 0;
        String pk = null;
        for (NodeTuple t : m.getValue()) {
            String k = scalar(t.getKeyNode());
            if (k == null) continue;
            if (COND_PRIMARY.contains(k)) {
                primary++;
                pk = k;
            } else if (!COND_MOD.contains(k)) {
                issues.add(new Ui.Issue(line(t.getKeyNode()), true, "kondisi tidak dikenal: '" + k + "'"));
            }
        }
        if (primary != 1) {
            issues.add(new Ui.Issue(line(n), true, "tiap kondisi harus tepat satu jenis ("
                    + String.join(", ", new TreeSet<>(COND_PRIMARY)) + ")"));
            return;
        }
        if ((pk.equals("placeholder") || pk.equals("var")) && child(m, "value") == null) {
            issues.add(new Ui.Issue(line(n), true, "kondisi '" + pk + "' butuh 'value'"));
        }
        Node op = child(m, "op");
        if (op != null && !Engine.OPS.contains(scalar(op))) {
            issues.add(new Ui.Issue(line(op), true, "op tidak valid. Pilihan: " + String.join(" ", Engine.OPS)));
        }
    }

    // ---- build model dari Map ----
    @SuppressWarnings("unchecked")
    private Ui build(Map<String, Object> m, String name) {
        Ui ui = new Ui();
        ui.name = name;
        ui.title = str(m.get("title"), name);
        ui.on = triggers(m.get("on"));
        if (m.get("bedrock") instanceof Map<?, ?> b) ui.bedrock = (Map<String, Object>) b;
        Object els = m.get("elements");
        if (els instanceof List<?> l) {
            int idx = 0;
            for (Object o : l) {
                if (!(o instanceof Map<?, ?> em)) continue;
                Map<String, Object> e = (Map<String, Object>) em;
                Ui.El el = new Ui.El();
                el.id = str(e.get("id"), "e" + idx);
                el.type = str(e.get("type"), "image");
                el.image = str(e.get("image"), "").toLowerCase();
                el.hover = str(e.get("hover"), "").toLowerCase();
                el.click = str(e.get("click"), "").toLowerCase();
                el.text = str(e.get("text"), "");
                el.label = str(e.get("label"), "");
                el.item = str(e.get("item"), "");
                el.model = str(e.get("model"), "");
                el.value = str(e.get("value"), "");
                el.max = str(e.get("max"), "100");
                el.color = hex(str(e.get("color"), "#55ff55"));
                el.bgColor = hex(str(e.get("bg-color"), "#333333"));
                el.source = str(e.get("source"), "static");
                el.amount = str(e.get("amount"), "1");
                el.x = num(e.get("x"), 0);
                el.y = num(e.get("y"), 0);
                el.w = num(e.get("w"), 100);
                el.h = num(e.get("h"), 100);
                el.z = (int) num(e.get("z"), idx);
                el.textSize = num(e.get("text-size"), 1.0);
                el.frameTicks = (int) Math.max(1, num(e.get("frame-ticks"), 4));
                el.rows = (int) Math.max(1, Math.min(20, num(e.get("rows"), 5)));
                el.rowH = num(e.get("row-h"), 80);
                if (e.get("frames") instanceof List<?> fl) for (Object f : fl) el.frames.add(String.valueOf(f).toLowerCase());
                if (e.get("items") instanceof List<?> il) for (Object f : il) el.items.add(String.valueOf(f));
                el.on = triggers(e.get("on"));
                if (el.type.equals("bar")) {
                    ui.colors.add(el.color);
                    ui.colors.add(el.bgColor);
                }
                for (String t : new String[]{el.image, el.hover, el.click}) if (!t.isEmpty()) ui.textures.add(t);
                ui.textures.addAll(el.frames);
                ui.elements.add(el);
                idx++;
            }
        }
        return ui;
    }

    static String hex(String s) {
        String h = s.trim().replace("#", "").toLowerCase();
        return h.matches("[0-9a-f]{6}") ? h : "ffffff";
    }

    @SuppressWarnings("unchecked")
    private Map<String, List<Object>> triggers(Object o) {
        Map<String, List<Object>> out = new TreeMap<>();
        if (o instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getValue() instanceof List<?> l) out.put(String.valueOf(e.getKey()), (List<Object>) l);
            }
        }
        return out;
    }

    static String str(Object o, String def) {
        return o == null ? def : String.valueOf(o);
    }

    static double num(Object o, double def) {
        if (o instanceof Number n) return n.doubleValue();
        try {
            return o == null ? def : Double.parseDouble(String.valueOf(o).trim());
        } catch (NumberFormatException ex) {
            return def;
        }
    }
}
