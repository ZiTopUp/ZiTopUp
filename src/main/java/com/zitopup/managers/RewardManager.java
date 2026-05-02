package com.zitopup.managers;

import com.zitopup.ZiTopup;
import com.zitopup.models.Milestone;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.*;

/**
 * Loads milestones from milestones.yml and checks whether a player
 * has reached a new milestone after each topup.
 */
public class RewardManager {

    private final ZiTopup plugin;
    private final List<Milestone> milestones = new ArrayList<>();

    public RewardManager(ZiTopup plugin) {
        this.plugin = plugin;
    }

    public void loadMilestones() {
        milestones.clear();
        File file = new File(plugin.getDataFolder(), "milestones.yml");
        if (!file.exists()) plugin.saveResource("milestones.yml", false);

        FileConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = cfg.getConfigurationSection("milestones");
        if (section == null) {
            plugin.getLogger().warning("[ZiTopup] milestones.yml has no 'milestones' section!");
            return;
        }
        for (String id : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(id);
            if (s == null) continue;
            Milestone m = new Milestone();
            m.setId(id);
            m.setDisplayName(s.getString("display-name", id));
            m.setType(s.getString("type", "alltime").toLowerCase());
            m.setThreshold(s.getLong("threshold", 0));
            m.setCommands(s.getStringList("commands"));
            m.setRepeatable(s.getBoolean("repeatable", false));
            if (s.isList("note")) m.setNote(s.getStringList("note"));
            milestones.add(m);
        }
        // Sort by threshold ascending
        milestones.sort(Comparator.comparingLong(Milestone::getThreshold));
        plugin.getLogger().info("[ZiTopup] Loaded " + milestones.size() + " milestone(s).");
    }

    /** Return all milestones of a specific type. */
    public List<Milestone> getMilestonesOfType(String type) {
        return milestones.stream()
                .filter(m -> m.getType().equalsIgnoreCase(type))
                .toList();
    }

    /** All milestones. */
    public List<Milestone> getAllMilestones() { return Collections.unmodifiableList(milestones); }
}
