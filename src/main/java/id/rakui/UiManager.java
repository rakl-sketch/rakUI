package id.rakui;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerDeathEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Mengelola sesi UI (Java via display entity, Bedrock via form) dan event pemain. */
public final class UiManager implements Listener {
    private final RakUI pl;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<String>> history = new ConcurrentHashMap<>();
    private final Map<UUID, String> bedrockCurrent = new ConcurrentHashMap<>();
    public final Map<UUID, String> packStatus = new ConcurrentHashMap<>();

    public UiManager(RakUI pl) {
        this.pl = pl;
    }

    public boolean isOpen(Player p) {
        return sessions.containsKey(p.getUniqueId());
    }

    public int openCount() {
        return sessions.size();
    }

    public String currentName(Player p) {
        Session s = sessions.get(p.getUniqueId());
        if (s != null) return s.ui.name;
        String b = bedrockCurrent.get(p.getUniqueId());
        return b == null ? "" : b;
    }

    public int[] pageOf(Player p) {
        Session s = sessions.get(p.getUniqueId());
        return s == null ? new int[]{1, 1} : new int[]{s.page, s.pages};
    }

    /** Buka UI. Aman dipanggil dari thread pemain. */
    public boolean open(Player p, String name) {
        Ui ui = pl.store.get(name);
        if (ui == null) {
            p.sendMessage(pl.cfg.msg("ui-not-found", "ui", String.valueOf(name)));
            return false;
        }
        if (pl.hooks.isBedrock(p)) {
            bedrockCurrent.put(p.getUniqueId(), ui.name);
            pl.bedrock.open(p, ui);
            return true;
        }
        Session cur = sessions.get(p.getUniqueId());
        if (cur != null) {
            if (!cur.ui.name.equals(ui.name)) {
                history.computeIfAbsent(p.getUniqueId(), k -> new ArrayDeque<>()).push(cur.ui.name);
            }
            cur.switchTo(ui);
            return true;
        }
        history.remove(p.getUniqueId());
        Session s = new Session(pl, p, ui);
        sessions.put(p.getUniqueId(), s);
        try {
            s.start();
        } catch (Throwable ex) {
            sessions.remove(p.getUniqueId());
            s.shutdown(false);
            pl.getLogger().warning("Gagal membuka UI " + name + ": " + ex);
            p.sendMessage(pl.cfg.msg("open-fail", "ui", ui.name));
            return false;
        }
        return true;
    }

    public void close(Player p) {
        Session s = sessions.remove(p.getUniqueId());
        history.remove(p.getUniqueId());
        bedrockCurrent.remove(p.getUniqueId());
        if (s != null) s.shutdown(true);
    }

    /** Dipanggil dari scheduler sesi saat pemain hilang / turun dari seat. */
    void drop(Session s) {
        sessions.remove(s.p.getUniqueId(), s);
        history.remove(s.p.getUniqueId());
        s.shutdown(true);
    }

    public void back(Player p) {
        Deque<String> h = history.get(p.getUniqueId());
        if (h == null || h.isEmpty()) {
            close(p);
            return;
        }
        String prev = h.pop();
        Session s = sessions.get(p.getUniqueId());
        Ui ui = pl.store.get(prev);
        if (s == null || ui == null) {
            close(p);
            return;
        }
        s.switchTo(ui);
    }

    public void page(Player p, String arg) {
        Session s = sessions.get(p.getUniqueId());
        if (s == null) return;
        s.recalcPages();
        int target;
        switch (arg.toLowerCase()) {
            case "next" -> target = s.page + 1;
            case "prev", "previous" -> target = s.page - 1;
            case "first" -> target = 1;
            case "last" -> target = s.pages;
            default -> target = (int) UiStore.num(arg, s.page);
        }
        s.setPage(target);
    }

    public void closeAll() {
        for (Session s : sessions.values()) {
            try {
                s.shutdown(false);
            } catch (Throwable ignored) {
                // abaikan saat shutdown
            }
        }
        sessions.clear();
    }

    /** Setelah reload: UI yang masih terbuka dimuat ulang dari definisi baru, atau ditutup bila dihapus. */
    public void refreshOpen() {
        for (Session s : sessions.values()) {
            Sched.player(s.p, () -> {
                Ui nu = pl.store.get(s.ui.name);
                if (nu == null) close(s.p);
                else if (s.ready) {
                    s.ui = nu;
                    s.buildScene();
                }
            });
        }
    }

    // ---------- event ----------
    private Session of(Player p) {
        return sessions.get(p.getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent e) {
        Session s = of(e.getPlayer());
        if (s == null) return;
        e.setCancelled(true);
        if (e.getHand() != null && e.getHand() != EquipmentSlot.HAND) return;
        Action a = e.getAction();
        if (a == Action.LEFT_CLICK_AIR || a == Action.LEFT_CLICK_BLOCK) s.click(true);
        else if (a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK) s.click(false);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        Session s = of(e.getPlayer());
        if (s == null) return;
        e.setCancelled(true);
        if (e.getHand() == EquipmentSlot.HAND) s.click(false);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAttack(PrePlayerAttackEntityEvent e) {
        Session s = of(e.getPlayer());
        if (s == null) return;
        e.setCancelled(true);
        s.click(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p) {
            Session s = of(p);
            if (s == null) return;
            e.setCancelled(true);
            s.click(true);
        }
    }

    @EventHandler
    public void onSwing(PlayerAnimationEvent e) {
        Session s = of(e.getPlayer());
        if (s != null) s.click(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSneak(PlayerToggleSneakEvent e) {
        Session s = of(e.getPlayer());
        if (s == null || !e.isSneaking()) return;
        if (pl.cfg.closeOnSneak) {
            e.setCancelled(true);
            close(e.getPlayer());
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (of(e.getPlayer()) != null) e.setCancelled(true);
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (of(e.getPlayer()) != null) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        Session s = sessions.remove(id);
        history.remove(id);
        bedrockCurrent.remove(id);
        packStatus.remove(id);
        if (s != null) s.shutdown(false);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        if (of(e.getEntity()) != null) close(e.getEntity());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (pl.cfg.packEnabled && pl.cfg.packSendOnJoin) {
            Sched.playerLater(p, () -> pl.pack.send(p), 20);
        }
    }

    @EventHandler
    public void onPackStatus(PlayerResourcePackStatusEvent e) {
        packStatus.put(e.getPlayer().getUniqueId(), e.getStatus().name());
        if (pl.cfg.debug) pl.getLogger().info("Pack " + e.getPlayer().getName() + ": " + e.getStatus());
    }

    /** Dipakai untuk memastikan Entity bukan milik sesi mana pun (debug). */
    public boolean isSessionEntity(Entity en) {
        for (Session s : sessions.values()) if (s.entities.contains(en) || en == s.seat) return true;
        return false;
    }
}
