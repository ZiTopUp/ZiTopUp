package com.zitopup.managers;

import com.zitopup.ZiTopup;
import com.zitopup.utils.MessageUtil;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.time.YearMonth;
import java.util.*;

/**
 * Server-wide monthly milestone system.
 *
 * Tracks total deposits across ALL players in the current month.
 * When a milestone threshold is reached, rewards ALL online players
 * and shows a title announcement.
 *
 * State is persisted to data/server-milestone-state.yml so it survives restarts.
 */
public class ServerMilestoneManager {

    private final ZiTopup plugin;

    // ── Config ─────────────────────────────────────────────────────────
    private boolean enabled;
    private boolean bossbarEnabled;
    private boolean resetMonthly;
    private int titleFadeIn;
    private int titleStay;
    private int titleFadeOut;

    // ── Milestones ─────────────────────────────────────────────────────
    private final List<ServerMilestone> milestones = new ArrayList<>();

    // ── State (persisted) ──────────────────────────────────────────────
    private String currentMonth; // "2026-03" format
    private final Set<String> claimedIds = new HashSet<>();

    // ── State file ─────────────────────────────────────────────────────
    private File stateFile;

    public ServerMilestoneManager(ZiTopup plugin) {
        this.plugin = plugin;
    }

    // ──────────────────────────────────────────────────────────────────
    // Load config + state
    // ──────────────────────────────────────────────────────────────────

    public void load() {
        loadConfig();
        loadState();
    }

    private void loadConfig() {
        milestones.clear();
        File file = new File(plugin.getDataFolder(), "server-milestones.yml");
        if (!file.exists()) plugin.saveResource("server-milestones.yml", false);

        FileConfiguration cfg = YamlConfiguration.loadConfiguration(file);

        // Settings
        enabled      = cfg.getBoolean("settings.enabled", true);
        resetMonthly = cfg.getBoolean("settings.reset-monthly", true);
        titleFadeIn  = cfg.getInt("settings.title-fade-in", 10);
        titleStay    = cfg.getInt("settings.title-stay", 70);
        titleFadeOut = cfg.getInt("settings.title-fade-out", 20);
        // Đọc từ config.yml (main config)
        bossbarEnabled = plugin.getConfig().getBoolean("server-milestone-bossbar", true);

        // Milestones
        ConfigurationSection section = cfg.getConfigurationSection("milestones");
        if (section == null) return;

        for (String id : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(id);
            if (s == null) continue;
            ServerMilestone m = new ServerMilestone();
            m.id          = id;
            m.displayName = s.getString("display-name", id);
            m.threshold   = s.getLong("threshold", 0);
            m.title       = s.getString("title", "&e{player} đã chạm mốc {milestone} của server");
            m.subtitle    = s.getString("subtitle", "&aToàn bộ player online được tặng quà");
            m.commands    = s.getStringList("commands");
            milestones.add(m);
        }
        milestones.sort(Comparator.comparingLong(m -> m.threshold));
        plugin.getLogger().info("[ZiTopup] Loaded " + milestones.size() + " server milestone(s).");
    }

    private void loadState() {
        stateFile = new File(plugin.getDataFolder(), "data/server-milestone-state.yml");
        if (!stateFile.getParentFile().exists()) stateFile.getParentFile().mkdirs();

        String nowMonth = YearMonth.now().toString(); // "2026-03"

        if (stateFile.exists()) {
            FileConfiguration state = YamlConfiguration.loadConfiguration(stateFile);
            currentMonth = state.getString("month", nowMonth);
            claimedIds.clear();
            claimedIds.addAll(state.getStringList("claimed"));

            // If month changed and reset-monthly is on, auto-reset
            if (!nowMonth.equals(currentMonth) && resetMonthly) {
                claimedIds.clear();
                currentMonth = nowMonth;
                saveState();
                plugin.getLogger().info("[ZiTopup] Server milestones auto-reset for new month: " + nowMonth);
            }
        } else {
            currentMonth = nowMonth;
            claimedIds.clear();
            saveState();
        }
    }

    private void saveState() {
        YamlConfiguration state = new YamlConfiguration();
        state.set("month", currentMonth);
        state.set("claimed", new ArrayList<>(claimedIds));
        try {
            state.save(stateFile);
        } catch (IOException e) {
            plugin.getLogger().severe("[ZiTopup] Failed to save server milestone state: " + e.getMessage());
        }
    }

    // ──────────────────────────────────────────────────────────────────
    // Check milestones after a transaction is completed
    // ──────────────────────────────────────────────────────────────────

    /**
     * Called from TopupManager.finalizeTransaction() on the main thread.
     *
     * @param triggerPlayerName the player who triggered the milestone
     */
    public void checkServerMilestones(String triggerPlayerName) {
        if (!enabled || milestones.isEmpty()) return;

        // Query total from DB asynchronously, then check on main thread
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            long serverTotal = plugin.getDatabaseManager().getServerMonthlyTotal();

            // Switch back to main thread for player interaction
            plugin.getServer().getScheduler().runTask(plugin, () ->
                    processServerMilestones(serverTotal, triggerPlayerName));
        });
    }

    private void processServerMilestones(long serverTotal, String triggerPlayerName) {
        boolean changed = false;
        for (ServerMilestone m : milestones) {
            if (claimedIds.contains(m.id)) continue;
            if (serverTotal < m.threshold) continue;

            // Milestone reached!
            claimedIds.add(m.id);
            changed = true;

            plugin.getLogger().info("[ZiTopup] Server milestone '" + m.id
                    + "' reached! Total: " + serverTotal + ", trigger: " + triggerPlayerName);

            // Send title to ALL online players
            String title    = colorize(m.title
                    .replace("{player}", triggerPlayerName)
                    .replace("{milestone}", stripColor(m.displayName))
                    .replace("{threshold}", String.valueOf(m.threshold)));
            String subtitle = colorize(m.subtitle
                    .replace("{player}", triggerPlayerName)
                    .replace("{milestone}", stripColor(m.displayName))
                    .replace("{threshold}", String.valueOf(m.threshold)));

            for (Player online : Bukkit.getOnlinePlayers()) {
                // Show title on screen
                online.sendTitle(title, subtitle, titleFadeIn, titleStay, titleFadeOut);

                // Run reward commands for each online player
                for (String cmd : m.commands) {
                    String resolved = cmd
                            .replace("{online_player}",  online.getName())
                            .replace("{trigger_player}", triggerPlayerName)
                            .replace("{milestone}",      m.id)
                            .replace("{threshold}",      String.valueOf(m.threshold));
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), resolved);
                }
            }
        }
        if (changed) saveState();
    }

    // ──────────────────────────────────────────────────────────────────
    // Monthly reset (called from ZiTopup scheduler)
    // ──────────────────────────────────────────────────────────────────

    public void onMonthlyReset() {
        if (!resetMonthly) return;
        // Run on main thread to synchronize state access
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            claimedIds.clear();
            currentMonth = YearMonth.now().toString();
            saveState();
            plugin.getLogger().info("[ZiTopup] Server milestones reset for new month.");
        });
    }

    // ──────────────────────────────────────────────────────────────────
    // Public query (for placeholders, etc.)
    // ──────────────────────────────────────────────────────────────────

    public boolean isEnabled() { return enabled; }

    /**
     * Trả về true nếu bossbar mốc nạp server được bật trong config.yml
     */
    public boolean isBossbarEnabled() { return bossbarEnabled; }

    public int getMilestoneCount() { return milestones.size(); }

    public int getClaimedCount() { return claimedIds.size(); }

    /** Returns the next unclaimed milestone (lowest threshold), or null. */
    public ServerMilestone getNextUnclaimed() {
        for (ServerMilestone m : milestones) {
            if (!claimedIds.contains(m.id)) return m;
        }
        return null;
    }

    // ──────────────────────────────────────────────────────────────────
    // Helpers
    // ──────────────────────────────────────────────────────────────────

    private String colorize(String s) {
        return MessageUtil.color(s);
    }

    private String stripColor(String s) {
        return MessageUtil.color(s).replaceAll("§[0-9a-fk-or]", "");
    }

    // ──────────────────────────────────────────────────────────────────
    // Inner model
    // ──────────────────────────────────────────────────────────────────

    public static class ServerMilestone {
        String id;
        String displayName;
        long   threshold;
        String title;
        String subtitle;
        List<String> commands = new ArrayList<>();

        public String getId()          { return id; }
        public String getDisplayName() { return displayName; }
        public long   getThreshold()   { return threshold; }
    }
}
