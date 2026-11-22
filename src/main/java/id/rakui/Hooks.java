package id.rakui;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.lang.reflect.Method;
import java.util.UUID;

/** Integrasi opsional via reflection (Vault, PlaceholderAPI, Floodgate): tidak perlu dependency saat compile. */
public final class Hooks {
    private final RakUI pl;
    public Object economy;
    private Method ecoBalance, ecoWithdraw, ecoDeposit;
    private Method papiSet;
    public Object floodgateApi;
    private Method fgIsPlayer;

    public Hooks(RakUI pl) {
        this.pl = pl;
    }

    public void init() {
        economy = null;
        papiSet = null;
        floodgateApi = null;
        Cfg c = pl.cfg;
        if (c.useVault && Bukkit.getPluginManager().getPlugin("Vault") != null) {
            try {
                Class<?> ec = Class.forName("net.milkbowl.vault.economy.Economy");
                RegisteredServiceProvider<?> rsp = Bukkit.getServicesManager().getRegistration(ec);
                if (rsp != null) {
                    economy = rsp.getProvider();
                    ecoBalance = ec.getMethod("getBalance", OfflinePlayer.class);
                    ecoWithdraw = ec.getMethod("withdrawPlayer", OfflinePlayer.class, double.class);
                    ecoDeposit = ec.getMethod("depositPlayer", OfflinePlayer.class, double.class);
                }
            } catch (Throwable ex) {
                pl.getLogger().warning("Vault ditemukan tapi gagal dihubungkan: " + ex.getMessage());
            }
        }
        if (c.usePapi && Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            try {
                Class<?> pc = Class.forName("me.clip.placeholderapi.PlaceholderAPI");
                papiSet = pc.getMethod("setPlaceholders", Player.class, String.class);
            } catch (Throwable ex) {
                pl.getLogger().warning("PlaceholderAPI gagal dihubungkan: " + ex.getMessage());
            }
        }
        if (c.useFloodgate && (Bukkit.getPluginManager().getPlugin("floodgate") != null
                || Bukkit.getPluginManager().getPlugin("Floodgate") != null)) {
            try {
                Class<?> fc = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
                floodgateApi = fc.getMethod("getInstance").invoke(null);
                fgIsPlayer = fc.getMethod("isFloodgatePlayer", UUID.class);
            } catch (Throwable ex) {
                pl.getLogger().warning("Floodgate gagal dihubungkan: " + ex.getMessage());
            }
        }
    }

    public boolean hasVault() {
        return economy != null;
    }

    public boolean hasPapi() {
        return papiSet != null;
    }

    public boolean hasFloodgate() {
        return floodgateApi != null;
    }

    public double balance(Player p) {
        if (economy == null) return 0;
        try {
            return ((Number) ecoBalance.invoke(economy, p)).doubleValue();
        } catch (Throwable ex) {
            return 0;
        }
    }

    /** amount positif = beri, negatif = ambil. Return false kalau gagal. */
    public boolean money(Player p, double amount) {
        if (economy == null) return false;
        try {
            if (amount >= 0) ecoDeposit.invoke(economy, p, amount);
            else {
                if (balance(p) < -amount) return false;
                ecoWithdraw.invoke(economy, p, -amount);
            }
            return true;
        } catch (Throwable ex) {
            return false;
        }
    }

    public String papi(Player p, String s) {
        if (papiSet == null || s == null || s.indexOf('%') < 0) return s;
        try {
            return (String) papiSet.invoke(null, p, s);
        } catch (Throwable ex) {
            return s;
        }
    }

    public boolean isBedrock(Player p) {
        if (floodgateApi == null) return false;
        try {
            return (Boolean) fgIsPlayer.invoke(floodgateApi, p.getUniqueId());
        } catch (Throwable ex) {
            return false;
        }
    }
}
