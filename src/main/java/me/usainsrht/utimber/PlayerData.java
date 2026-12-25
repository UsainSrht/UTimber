package me.usainsrht.utimber;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Per-player state kept in players.yml, separate from config.yml so admins can edit
 * and reload the config without it being rewritten by the plugin.
 */
public class PlayerData {

    private static final String DISABLED_KEY = "timber_disabled";

    private final UTimber plugin;
    private final File file;
    private final Set<UUID> timberDisabled = ConcurrentHashMap.newKeySet();

    public PlayerData(UTimber plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "players.yml");
    }

    public void load() {
        timberDisabled.clear();

        if (!file.exists()) {
            migrateFromConfig();
            return;
        }

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        for (String entry : yaml.getStringList(DISABLED_KEY)) {
            UUID uuid = parse(entry);
            if (uuid != null) timberDisabled.add(uuid);
        }
    }

    /**
     * Older versions stored the list in config.yml. Copy it over once, the first time
     * players.yml is created. config.yml itself is left untouched.
     */
    private void migrateFromConfig() {
        List<String> old = plugin.getConfig().getStringList(DISABLED_KEY);
        if (old.isEmpty()) return;

        for (String entry : old) {
            UUID uuid = parse(entry);
            if (uuid != null) timberDisabled.add(uuid);
        }
        save();
        plugin.getLogger().info("Moved " + timberDisabled.size() + " timber disabled player(s) from config.yml to players.yml."
                + " The timber_disabled list in config.yml is no longer used and can be removed.");
    }

    public boolean isTimberDisabled(UUID uuid) {
        return timberDisabled.contains(uuid);
    }

    public void setTimberDisabled(UUID uuid, boolean disabled) {
        boolean changed = disabled ? timberDisabled.add(uuid) : timberDisabled.remove(uuid);
        if (changed) save();
    }

    private synchronized void save() {
        List<String> list = new ArrayList<>();
        for (UUID uuid : timberDisabled) list.add(uuid.toString());

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set(DISABLED_KEY, list);
        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not save " + file.getName(), e);
        }
    }

    private UUID parse(String entry) {
        try {
            return UUID.fromString(entry.trim());
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("Ignoring invalid UUID in " + DISABLED_KEY + ": " + entry);
            return null;
        }
    }
}
