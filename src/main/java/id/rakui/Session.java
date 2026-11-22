package id.rakui;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Satu sesi UI Java untuk satu pemain: seat, display entity, kursor, hover, klik. */
final class Session {
    private static final double ZSTEP = 0.003;

    /** Satu unit visual/interaktif (gambar, tombol, teks, bar, baris list). */
    static final class Part {
        Ui.El el;
        double cx, cy, w, h;
        int z;
        ItemDisplay img, fill;
        TextDisplay txt;
        String tex = "", texHover = "", texClick = "", lastTex = "\u0000";
        String lastText = null;
        Map<String, String> locals = Map.of();
        boolean interactive, hovered, active = true, isRow;
        int clickUntil = -1, rowIndex = -1;
        String barBg = "", barFg = "";
        double lastRatio = -1;
        Location base;
    }

    final RakUI pl;
    final Player p;
    Ui ui;
    ArmorStand seat;
    Interaction hit;
    ItemDisplay cursor;
    Location anchor;
    Vector fwd, right, up;
    Quaternionf rot = new Quaternionf();
    float baseYaw;
    double blk;
    final List<Part> parts = new ArrayList<>();
    final List<Entity> entities = new ArrayList<>();
    ScheduledTask task;
    int tick, page = 1, pages = 1;
    boolean ready, closed;
    double cx = Ui.CW / 2, cy = Ui.CH / 2;
    Part hover;
    final long[] lastClickNs = new long[2];
    double cursorZ;

    Session(RakUI pl, Player p, Ui ui) {
        this.pl = pl;
        this.p = p;
        this.ui = ui;
    }

    // ---------- start ----------
    void start() {
        Location l = p.getLocation();
        World w = l.getWorld();
        seat = w.spawn(l, ArmorStand.class, a -> {
            a.setVisibleByDefault(false);
            a.setPersistent(false);
            a.setInvisible(true);
            a.setMarker(true);
            a.setGravity(false);
            a.setSilent(true);
            a.setSmall(true);
        });
        p.showEntity(pl, seat);
        seat.addPassenger(p);
        Sched.playerLater(p, this::begin, 3);
    }

    private void begin() {
        if (closed || !p.isOnline()) return;
        Location eye = p.getEyeLocation();
        baseYaw = eye.getYaw();
        double yr = Math.toRadians(baseYaw);
        fwd = new Vector(-Math.sin(yr), 0, Math.cos(yr));
        up = new Vector(0, 1, 0);
        right = fwd.clone().crossProduct(up).normalize();
        double d = pl.cfg.uiDistance;
        anchor = eye.clone().add(fwd.clone().multiply(d));
        anchor.setYaw(0);
        anchor.setPitch(0);
        blk = pl.cfg.uiWidth / Ui.CW;
        Vector nf = fwd.clone().multiply(-1);
        Matrix3f m = new Matrix3f((float) right.getX(), (float) right.getY(), (float) right.getZ(),
                (float) up.getX(), (float) up.getY(), (float) up.getZ(),
                (float) nf.getX(), (float) nf.getY(), (float) nf.getZ());
        rot = new Quaternionf().setFromNormalized(m);
        spawnHitbox();
        buildScene();
        ready = true;
        task = p.getScheduler().runAtFixedRate(pl, t -> tick(), () -> pl.ui.drop(this), 1, 1);
        runTrigger(ui.on.get("open"), Map.of());
    }

    private void spawnHitbox() {
        double wB = Math.min(pl.cfg.uiWidth + 0.6, 2 * (pl.cfg.uiDistance - 0.15));
        double hB = pl.cfg.uiWidth * 9.0 / 16.0 + 0.8;
        Location hl = anchor.clone().add(fwd.clone().multiply(-0.05));
        hl.setY(anchor.getY() - hB / 2);
        hit = hl.getWorld().spawn(hl, Interaction.class, e -> {
            e.setVisibleByDefault(false);
            e.setPersistent(false);
            e.setInteractionWidth((float) wB);
            e.setInteractionHeight((float) hB);
            e.setResponsive(true);
        });
        p.showEntity(pl, hit);
        entities.add(hit);
    }

    // ---------- scene ----------
    void clearScene() {
        for (Entity e : entities) {
            if (e == hit) continue;
            try {
                e.remove();
            } catch (Throwable ignored) {
                // entity sudah hilang
            }
        }
        entities.removeIf(e -> e != hit);
        parts.clear();
        hover = null;
        cursor = null;
    }

    void buildScene() {
        clearScene();
        int maxZ = 0;
        for (Ui.El el : ui.elements) {
            maxZ = Math.max(maxZ, el.z);
            switch (el.type) {
                case "image" -> addImage(el);
                case "button" -> addButton(el);
                case "text" -> addText(el);
                case "item" -> addItem(el);
                case "bar" -> addBar(el);
                case "list" -> addList(el);
                default -> { }
            }
        }
        cursorZ = (maxZ + 3) * ZSTEP;
        Location cl = anchor.clone();
        cursor = cl.getWorld().spawn(cl, ItemDisplay.class, d -> {
            d.setVisibleByDefault(false);
            d.setPersistent(false);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setDisplayWidth(10f);
            d.setDisplayHeight(8f);
            d.setInterpolationDuration(2);
            d.setItemStack(texItem("cursor"));
            d.setTransformation(tr(0, 0, 0, pl.cfg.cursorSize, pl.cfg.cursorSize, false));
        });
        p.showEntity(pl, cursor);
        entities.add(cursor);
        recalcPages();
        for (Part pt : parts) refreshPart(pt, true);
    }

    Location posOf(double px, double py, double z) {
        double xb = (px - Ui.CW / 2) * blk, yb = (Ui.CH / 2 - py) * blk;
        return anchor.clone().add(right.clone().multiply(xb)).add(up.clone().multiply(yb))
                .add(fwd.clone().multiply(-z * ZSTEP));
    }

    Transformation tr(double tx, double ty, double tz, double sx, double sy, boolean flip) {
        Quaternionf q = new Quaternionf(rot);
        if (flip) q.rotateY((float) Math.PI);
        return new Transformation(new Vector3f((float) tx, (float) ty, (float) tz), q,
                new Vector3f((float) sx, (float) sy, 0.001f), new Quaternionf());
    }

    static ItemStack texItem(String tex) {
        if (tex == null || tex.isEmpty()) return new ItemStack(Material.AIR);
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta m = it.getItemMeta();
        m.setItemModel(new NamespacedKey("rakui", tex));
        it.setItemMeta(m);
        return it;
    }

    private ItemDisplay spawnQuad(Location l, double wPx, double hPx, String tex) {
        ItemDisplay d = l.getWorld().spawn(l, ItemDisplay.class, e -> {
            e.setVisibleByDefault(false);
            e.setPersistent(false);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setDisplayWidth((float) (wPx * blk + 1));
            e.setDisplayHeight((float) (hPx * blk + 1));
            e.setItemStack(texItem(tex));
            e.setTransformation(tr(0, 0, 0, wPx * blk, hPx * blk, false));
        });
        p.showEntity(pl, d);
        entities.add(d);
        return d;
    }

    private TextDisplay spawnText(Location l, double size) {
        TextDisplay t = l.getWorld().spawn(l, TextDisplay.class, e -> {
            e.setVisibleByDefault(false);
            e.setPersistent(false);
            e.setBillboard(Display.Billboard.CENTER);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setAlignment(TextDisplay.TextAlignment.CENTER);
            e.setLineWidth(2000);
            e.setDefaultBackground(false);
            e.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            e.setShadowed(true);
            double s = size * 200 * blk;
            e.setTransformation(new Transformation(new Vector3f(), new Quaternionf(),
                    new Vector3f((float) s, (float) s, (float) s), new Quaternionf()));
        });
        p.showEntity(pl, t);
        entities.add(t);
        return t;
    }

    private Part newPart(Ui.El el, double cxp, double cyp, double w, double h, int z) {
        Part pt = new Part();
        pt.el = el;
        pt.cx = cxp;
        pt.cy = cyp;
        pt.w = w;
        pt.h = h;
        pt.z = z;
        pt.base = posOf(cxp, cyp, z);
        parts.add(pt);
        return pt;
    }

    private void addImage(Ui.El el) {
        Part pt = newPart(el, el.x, el.y, el.w, el.h, el.z);
        pt.tex = el.image;
        pt.interactive = el.clickable();
        pt.img = spawnQuad(pt.base, el.w, el.h, pt.tex);
    }

    private void addButton(Ui.El el) {
        addImage(el);
        Part pt = parts.get(parts.size() - 1);
        pt.interactive = true;
        pt.texHover = el.hover;
        pt.texClick = el.click;
        if (!el.text.isEmpty()) pt.txt = spawnText(posOf(el.x, el.y, el.z + 1), el.textSize);
    }

    private void addText(Ui.El el) {
        Part pt = newPart(el, el.x, el.y, Math.max(el.w, 10), Math.max(el.h, 10), el.z);
        pt.interactive = el.clickable();
        pt.txt = spawnText(pt.base, el.textSize);
    }

    private void addItem(Ui.El el) {
        Part pt = newPart(el, el.x, el.y, el.w, el.h, el.z);
        pt.interactive = el.clickable();
        double s = Math.min(el.w, el.h) * blk;
        pt.img = pt.base.getWorld().spawn(pt.base, ItemDisplay.class, e -> {
            e.setVisibleByDefault(false);
            e.setPersistent(false);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GUI);
            e.setTransformation(new Transformation(new Vector3f(), flipRot(), new Vector3f((float) s, (float) s, (float) s * 0.2f),
                    new Quaternionf()));
        });
        p.showEntity(pl, pt.img);
        entities.add(pt.img);
    }

    private Quaternionf flipRot() {
        Quaternionf q = new Quaternionf(rot);
        if (pl.getConfig().getBoolean("cursor.flip-items", false)) q.rotateY((float) Math.PI);
        return q;
    }

    private void addBar(Ui.El el) {
        Part pt = newPart(el, el.x, el.y, el.w, el.h, el.z);
        pt.barBg = "px_" + el.bgColor;
        pt.barFg = "px_" + el.color;
        pt.img = spawnQuad(pt.base, el.w, el.h, pt.barBg);
        pt.fill = spawnQuad(posOf(el.x, el.y, el.z + 1), 1, el.h, pt.barFg);
        pt.interactive = el.clickable();
    }

    private void addList(Ui.El el) {
        for (int i = 0; i < el.rows; i++) {
            double ry = el.y - (el.rows - 1) * el.rowH / 2.0 + i * el.rowH;
            Part pt = newPart(el, el.x, ry, el.w, el.rowH * 0.94, el.z);
            pt.isRow = true;
            pt.rowIndex = i;
            pt.interactive = true;
            pt.tex = el.image;
            pt.texHover = el.hover;
            pt.texClick = el.click;
            if (!el.image.isEmpty()) pt.img = spawnQuad(pt.base, el.w, pt.h, el.image);
            pt.txt = spawnText(posOf(el.x, ry, el.z + 1), el.textSize);
        }
    }

    // ---------- data list ----------
    List<String> listData(Ui.El el) {
        List<String> out = new ArrayList<>();
        String src = el.source == null ? "static" : el.source;
        if (src.equals("players")) {
            for (Player o : Bukkit.getOnlinePlayers()) out.add(o.getName());
        } else if (src.equals("worlds")) {
            for (World w : Bukkit.getWorlds()) out.add(w.getName());
        } else if (src.startsWith("var:")) {
            String v = pl.engine.expand(p, null, "{" + src.substring(4) + "}");
            if (!v.isEmpty()) for (String s : v.split(",")) out.add(s.trim());
        } else {
            for (String s : el.items) out.add(pl.engine.expand(p, null, s));
        }
        return out;
    }

    void recalcPages() {
        int mx = 1;
        for (Part pt : parts) {
            if (pt.isRow && pt.rowIndex == 0) {
                int n = listData(pt.el).size();
                mx = Math.max(mx, (int) Math.ceil(n / (double) pt.el.rows));
            }
        }
        pages = Math.max(1, mx);
        page = Math.max(1, Math.min(page, pages));
    }

    void setPage(int pg) {
        recalcPages();
        page = Math.max(1, Math.min(pg, pages));
        for (Part pt : parts) if (pt.isRow) refreshPart(pt, true);
    }

    // ---------- refresh ----------
    void refreshPart(Part pt, boolean force) {
        Ui.El el = pt.el;
        Map<String, String> loc = new HashMap<>();
        if (pt.isRow) {
            List<String> data = listData(el);
            int idx = (page - 1) * el.rows + pt.rowIndex;
            pt.active = idx < data.size();
            if (pt.active) {
                loc.put("item", data.get(idx));
                loc.put("index", String.valueOf(idx + 1));
            }
            pt.locals = loc;
            if (pt.img != null) pt.img.setItemStack(pt.active ? texItem(pt.lastTex.equals("\u0000") ? pt.tex : pt.tex) : texItem(""));
            pt.lastTex = "\u0000";
        }
        if (pt.txt != null) {
            String raw = el.text;
            if (raw.isEmpty() && el.type.equals("text")) raw = "";
            String s = pt.active ? pl.engine.expand(p, pt.locals, raw) : "";
            if (force || !s.equals(pt.lastText)) {
                pt.lastText = s;
                Component c = Cfg.color(s);
                pt.txt.text(c);
                Location tl = posOf(pt.cx, pt.cy, el.z + 1);
                if (pt.txt.getLocation().distanceSquared(tl) > 1e-6) pt.txt.teleportAsync(tl);
            }
        }
        if (el.type.equals("item") && pt.img != null) {
            Material m = Material.matchMaterial(pl.engine.expand(p, null, el.item).trim());
            int amt = (int) UiStore.num(Engine.evalStr(pl.engine.expand(p, null, el.amount)), 1);
            ItemStack it = m == null || m.isAir() ? new ItemStack(Material.BARRIER) : new ItemStack(m, Math.max(1, Math.min(99, amt)));
            pt.img.setItemStack(it);
        }
        if (el.type.equals("bar") && pt.fill != null) {
            double v = UiStore.num(Engine.eval(pl.engine.expand(p, null, el.value)), 0);
            double mx = UiStore.num(Engine.eval(pl.engine.expand(p, null, el.max)), 100);
            double ratio = mx <= 0 ? 0 : Math.max(0, Math.min(1, v / mx));
            if (force || Math.abs(ratio - pt.lastRatio) > 0.001) {
                pt.lastRatio = ratio;
                double fw = Math.max(0.0001, ratio * el.w);
                double shift = -(el.w - fw) / 2.0 * blk;
                pt.fill.setInterpolationDuration(3);
                pt.fill.setTransformation(tr(right.getX() * shift, right.getY() * shift, right.getZ() * shift,
                        fw * blk, el.h * blk, false));
                pt.fill.setItemStack(ratio <= 0 ? texItem("") : texItem(pt.barFg));
            }
        }
    }

    private void updateTextures(Part pt) {
        if (pt.img == null || !(pt.el.type.equals("image") || pt.el.type.equals("button") || pt.isRow)) return;
        if (!pt.isRow && !pt.el.frames.isEmpty()) {
            pt.tex = pt.el.frames.get((tick / pt.el.frameTicks) % pt.el.frames.size());
        }
        String want = pt.tex;
        if (pt.active || !pt.isRow) {
            if (pt.clickUntil > tick && !pt.texClick.isEmpty()) want = pt.texClick;
            else if (pt.hovered && !pt.texHover.isEmpty()) want = pt.texHover;
        } else want = "";
        if (!want.equals(pt.lastTex)) {
            pt.lastTex = want;
            pt.img.setItemStack(texItem(want));
        }
    }

    // ---------- tick ----------
    private void tick() {
        if (closed) return;
        if (!p.isOnline() || p.isDead() || seat == null || !seat.isValid() || !seat.getPassengers().contains(p)) {
            pl.ui.drop(this);
            return;
        }
        tick++;
        updateCursor();
        Part top = hitTest();
        if (top != hover) {
            if (hover != null) hover.hovered = false;
            hover = top;
            if (hover != null) {
                hover.hovered = true;
                String hs = pl.getConfig().getString("sounds.hover", "");
                if (hs != null && !hs.isEmpty()) pl.engine.sound(p, hs);
                if (hover.el.on.containsKey("hover")) runTrigger(hover.el.on.get("hover"), hover.locals);
            }
        }
        for (Part pt : parts) {
            updateTextures(pt);
            if (tick % 10 == 0 && (pt.txt != null || pt.fill != null || pt.el.type.equals("item"))) {
                refreshPart(pt, false);
            }
        }
        if (tick % 40 == 0) {
            int oldPages = pages;
            recalcPages();
            if (oldPages != pages) setPage(page);
        }
    }

    private static double wrap(double a) {
        a %= 360;
        if (a >= 180) a -= 360;
        if (a < -180) a += 360;
        return a;
    }

    void updateCursor() {
        Location l = p.getLocation();
        double dyaw = Math.max(-80, Math.min(80, wrap(l.getYaw() - baseYaw)));
        double dpit = Math.max(-70, Math.min(70, l.getPitch()));
        double d = pl.cfg.uiDistance, s = pl.cfg.sensitivity;
        double xb = d * Math.tan(Math.toRadians(dyaw)) * s;
        double yb = -d * Math.tan(Math.toRadians(dpit)) * s;
        cx = Math.max(0, Math.min(Ui.CW, Ui.CW / 2 + xb / blk));
        cy = Math.max(0, Math.min(Ui.CH, Ui.CH / 2 - yb / blk));
        if (cursor == null) return;
        double px = (cx - Ui.CW / 2) * blk, py = (Ui.CH / 2 - cy) * blk;
        double sz = pl.cfg.cursorSize;
        px += sz / 2;
        py -= sz / 2;
        double tx = right.getX() * px + up.getX() * py - fwd.getX() * cursorZ;
        double ty = right.getY() * px + up.getY() * py - fwd.getY() * cursorZ;
        double tz = right.getZ() * px + up.getZ() * py - fwd.getZ() * cursorZ;
        cursor.setTransformation(tr(tx, ty, tz, sz, sz, false));
    }

    Part hitTest() {
        Part best = null;
        for (Part pt : parts) {
            if (!pt.interactive || !pt.active) continue;
            if (Math.abs(cx - pt.cx) <= pt.w / 2 && Math.abs(cy - pt.cy) <= pt.h / 2) {
                if (best == null || pt.z >= best.z) best = pt;
            }
        }
        return best;
    }

    // ---------- klik ----------
    void click(boolean left) {
        if (!ready || closed) return;
        long now = System.nanoTime();
        int b = left ? 0 : 1;
        if (now - lastClickNs[b] < 150_000_000L) return;
        lastClickNs[b] = now;
        updateCursor();
        Part pt = hitTest();
        if (pt == null) return;
        pt.clickUntil = tick + 4;
        String cs = pl.getConfig().getString("sounds.click", "ui.button.click");
        if (cs != null && !cs.isEmpty()) pl.engine.sound(p, cs);
        List<Object> acts = pt.el.on.get(left ? "left" : "right");
        if (acts != null) runTrigger(acts, pt.locals);
    }

    void runTrigger(List<Object> acts, Map<String, String> locals) {
        if (acts == null || acts.isEmpty()) return;
        pl.engine.run(p, ui.name, acts, locals);
    }

    // ---------- ganti UI / tutup ----------
    void switchTo(Ui next) {
        if (closed) return;
        runTrigger(ui.on.get("close"), Map.of());
        this.ui = next;
        this.page = 1;
        buildScene();
        runTrigger(ui.on.get("open"), Map.of());
    }

    void shutdown(boolean runClose) {
        if (closed) return;
        if (runClose && ready) {
            try {
                runTrigger(ui.on.get("close"), Map.of());
            } catch (Throwable ignored) {
                // abaikan
            }
        }
        closed = true;
        if (task != null) task.cancel();
        for (Entity e : entities) {
            try {
                e.remove();
            } catch (Throwable ignored) {
                // entity sudah hilang
            }
        }
        entities.clear();
        try {
            if (seat != null) {
                seat.removePassenger(p);
                seat.remove();
            }
        } catch (Throwable ignored) {
            // abaikan
        }
    }
}
