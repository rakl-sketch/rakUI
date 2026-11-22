package id.rakui;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Variabel per pemain dan global, tersimpan di data/vars.yml (disimpan async). */
public final class Vars {
    private final RakUI pl;
    private final File file;
    private final Map<String, String> global = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, String>> players = new ConcurrentHashMap<>();
    private volatile boolean dirty;

    public Vars(RakUI pl) {
        this.pl = pl;
        this.file = new File(pl.getDataFolder(), "data/vars.yml");
    }

    public void load() {
        if (!file.isFile()) return;
        try {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
            ConfigurationSection g = y.getConfigurationSection("global");
            if (g != null) for (String k : g.getKeys(false)) global.put(k, String.valueOf(g.get(k)));
            ConfigurationSection ps = y.getConfigurationSection("players");
            if (ps != null) {
                for (String u : ps.getKeys(false)) {
                    ConfigurationSection s = ps.getConfigurationSection(u);
                    if (s == null) continue;
                    UUID id;
                    try {
                        id = UUID.fromString(u);
                    } catch (IllegalArgumentException ex) {
                        continue;
                    }
                    Map<String, String> m = new ConcurrentHashMap<>();
                    for (String k : s.getKeys(false)) m.put(k, String.valueOf(s.get(k)));
                    players.put(id, m);
                }
            }
        } catch (Throwable ex) {
            pl.getLogger().warning("Gagal membaca vars.yml: " + ex.getMessage());
        }
    }

    public void save() {
        if (!dirty) return;
        dirty = false;
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<String, String> e : new TreeMap<>(global).entrySet()) y.set("global." + e.getKey(), e.getValue());
        for (Map.Entry<UUID, Map<String, String>> pe : players.entrySet()) {
            for (Map.Entry<String, String> e : pe.getValue().entrySet()) {
                y.set("players." + pe.getKey() + "." + e.getKey(), e.getValue());
            }
        }
        try {
            file.getParentFile().mkdirs();
            y.save(file);
        } catch (IOException ex) {
            dirty = true;
            pl.getLogger().warning("Gagal menyimpan vars.yml: " + ex.getMessage());
        }
    }

    public static boolean validName(String n) {
        return n != null && n.matches("[A-Za-z0-9_\\-]{1,40}");
    }

    public String get(boolean isGlobal, UUID id, String name) {
        if (isGlobal || id == null) return global.getOrDefault(name, "");
        Map<String, String> m = players.get(id);
        return m == null ? "" : m.getOrDefault(name, "");
    }

    public void set(boolean isGlobal, UUID id, String name, String value) {
        if (!validName(name)) return;
        if (value == null) value = "";
        if (value.length() > 500) value = value.substring(0, 500);
        if (isGlobal || id == null) global.put(name, value);
        else players.computeIfAbsent(id, k -> new ConcurrentHashMap<>()).put(name, value);
        dirty = true;
    }

    public void reset(boolean isGlobal, UUID id, String name) {
        if (isGlobal || id == null) global.remove(name);
        else {
            Map<String, String> m = players.get(id);
            if (m != null) m.remove(name);
        }
        dirty = true;
    }

    public Map<String, String> allGlobal() {
        return new TreeMap<>(global);
    }

    public Map<String, String> allOf(UUID id) {
        Map<String, String> m = players.get(id);
        return m == null ? new TreeMap<>() : new TreeMap<>(m);
    }
}
