package id.rakui;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Helper scheduler yang aman untuk Paper dan Folia (memakai API scheduler Paper). */
public final class Sched {
    private Sched() {}

    public static void global(Runnable r) {
        try {
            Bukkit.getGlobalRegionScheduler().run(RakUI.inst, t -> r.run());
        } catch (Throwable ex) {
            RakUI.inst.getLogger().warning("Gagal menjadwalkan task global: " + ex.getMessage());
        }
    }

    public static void globalLater(Runnable r, long ticks) {
        try {
            Bukkit.getGlobalRegionScheduler().runDelayed(RakUI.inst, t -> r.run(), Math.max(1, ticks));
        } catch (Throwable ex) {
            RakUI.inst.getLogger().warning("Gagal menjadwalkan task global: " + ex.getMessage());
        }
    }

    public static void async(Runnable r) {
        try {
            Bukkit.getAsyncScheduler().runNow(RakUI.inst, t -> {
                try {
                    r.run();
                } catch (Throwable ex) {
                    RakUI.inst.getLogger().warning("Error task async: " + ex);
                }
            });
        } catch (Throwable ex) {
            RakUI.inst.getLogger().warning("Gagal menjadwalkan task async: " + ex.getMessage());
        }
    }

    public static void asyncTimer(Runnable r, long periodSeconds) {
        Bukkit.getAsyncScheduler().runAtFixedRate(RakUI.inst, t -> {
            try {
                r.run();
            } catch (Throwable ex) {
                RakUI.inst.getLogger().warning("Error task async: " + ex);
            }
        }, periodSeconds, periodSeconds, java.util.concurrent.TimeUnit.SECONDS);
    }

    public static void player(Player p, Runnable r) {
        try {
            p.getScheduler().run(RakUI.inst, t -> r.run(), null);
        } catch (Throwable ex) {
            RakUI.inst.getLogger().warning("Gagal menjadwalkan task pemain: " + ex.getMessage());
        }
    }

    public static void playerLater(Player p, Runnable r, long ticks) {
        try {
            p.getScheduler().runDelayed(RakUI.inst, t -> r.run(), null, Math.max(1, ticks));
        } catch (Throwable ex) {
            RakUI.inst.getLogger().warning("Gagal menjadwalkan task pemain: " + ex.getMessage());
        }
    }

    /** Kirim pesan ke sender dari thread mana pun. */
    public static void tell(CommandSender s, net.kyori.adventure.text.Component c) {
        if (s instanceof Player p) {
            player(p, () -> p.sendMessage(c));
        } else {
            s.sendMessage(c);
        }
    }
}
