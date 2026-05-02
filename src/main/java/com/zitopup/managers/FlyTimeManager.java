package com.zitopup.managers;

import com.zitopup.ZiTopup;
import com.zitopup.utils.MessageUtil;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages timed /fly access granted after topup.
 *
 * Time ONLY counts when the player is online AND player.getAllowFlight() == true
 * (i.e. EssentialsX /fly is toggled on by the player).
 *
 * State persists across restarts in plugins/ZiTopup/data/fly-time.yml.
 */
public class FlyTimeManager {

    private final ZiTopup plugin;
    /** Remaining seconds per player UUID (only players with >0 remain stored). */
    private final Map<UUID, Long> flySeconds = new ConcurrentHashMap<>();
    private int schedulerTaskId = -1;
    private File dataFile;

    public FlyTimeManager(ZiTopup plugin) {
        this.plugin = plugin;
    }

    // ── Lifecycle ──────────────────────────────────────────────────────

    /** Load remaining fly-time from disk. Call on plugin enable or reload. */
    public void load() {
        dataFile = new File(plugin.getDataFolder(), "data/fly-time.yml");
        flySeconds.clear();
        if (!dataFile.exists()) return;

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection section = cfg.getConfigurationSection("remaining");
        if (section == null) return;

        int count = 0;
        for (String key : section.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(key);
                long secs = section.getLong(key, 0L);
                if (secs > 0) { flySeconds.put(uuid, secs); count++; }
            } catch (IllegalArgumentException ignored) {}
        }
        if (count > 0) {
            plugin.getLogger().info("[ZiTopup] FlyTime: " + count + " player(s) have remaining fly time.");
        }
    }

    /** Persist current state to disk. Thread-safe; can be called from any thread. */
    public void save() {
        if (dataFile == null) return;
        try {
            dataFile.getParentFile().mkdirs();
            YamlConfiguration cfg = new YamlConfiguration();
            // Snapshot to avoid CME during iteration
            new HashMap<>(flySeconds).forEach((uuid, secs) ->
                    cfg.set("remaining." + uuid, secs));
            cfg.save(dataFile);
        } catch (IOException e) {
            plugin.getLogger().warning("[ZiTopup] Failed to save fly-time.yml: " + e.getMessage());
        }
    }

    /** Start the per-second tick scheduler. Must be called on the main thread. */
    public void startScheduler() {
        if (schedulerTaskId != -1) return;
        schedulerTaskId = Bukkit.getScheduler()
                .runTaskTimer(plugin, this::tick, 20L, 20L)
                .getTaskId();
    }

    /** Stop the scheduler and do a final save. */
    public void stopScheduler() {
        if (schedulerTaskId != -1) {
            Bukkit.getScheduler().cancelTask(schedulerTaskId);
            schedulerTaskId = -1;
        }
        save();
    }

    // ── Tick (runs every 1 second on main thread) ──────────────────────

    private void tick() {
        if (flySeconds.isEmpty()) return;
        List<UUID> toRevoke = new ArrayList<>();

        for (Map.Entry<UUID, Long> entry : flySeconds.entrySet()) {
            Player p = Bukkit.getPlayer(entry.getKey());
            if (p == null) continue;           // offline → don't count down
            if (!p.getAllowFlight()) continue;  // /fly is off → don't count down

            long remaining = entry.getValue() - 1L;
            if (remaining <= 0) {
                toRevoke.add(entry.getKey());
                p.setAllowFlight(false);
                p.setFlying(false);
                // Revoke LP permission
                if (plugin.getLuckPermsHook().isAvailable()) {
                    plugin.getLuckPermsHook().revokeFlyPermission(entry.getKey());
                }
                sendMsg(p, "fly-expired", null);
            } else {
                flySeconds.put(entry.getKey(), remaining);
                // Milestone warnings
                if (remaining == 300L || remaining == 60L || remaining == 30L) {
                    sendMsg(p, "fly-time-warning",
                            Map.of("{remaining}", formatTime(remaining)));
                }
            }
        }

        if (!toRevoke.isEmpty()) {
            toRevoke.forEach(flySeconds::remove);
            // Save after revocation so expired entries aren't restored on restart
            save();
        }
    }

    // ── Public API ─────────────────────────────────────────────────────

    /**
     * Grant fly minutes to a player. Stacks on top of existing remaining time.
     * If the player is currently online, fly is enabled immediately.
     *
     * @param uuid    player UUID
     * @param minutes minutes to add (>0)
     */
    public void addFlyMinutes(UUID uuid, int minutes) {
        addFlyMinutes(uuid, minutes, true);
    }

    /**
     * Grant fly minutes to a player.
     *
     * @param uuid    player UUID
     * @param minutes minutes to grant (>0)
     * @param stack   true = add to existing time; false = overwrite with new time
     */
    public void addFlyMinutes(UUID uuid, int minutes, boolean stack) {
        if (minutes <= 0) return;
        long addSeconds = (long) minutes * 60L;
        if (stack) {
            flySeconds.merge(uuid, addSeconds, Long::sum);
        } else {
            flySeconds.put(uuid, addSeconds);
        }

        // Grant LP permission (async)
        if (plugin.getLuckPermsHook().isAvailable()) {
            plugin.getLuckPermsHook().grantFlyPermission(uuid);
        }

        Player p = Bukkit.getPlayer(uuid);
        if (p != null) {
            p.setAllowFlight(true);
            long total = flySeconds.getOrDefault(uuid, addSeconds);
            sendMsg(p, "fly-granted",
                    Map.of("{minutes}", String.valueOf(minutes),
                           "{remaining}", formatTime(total)));
        }
        save();
    }

    /**
     * Called when a player joins.
     * Re-enables fly if they have remaining time.
     */
    public void onPlayerJoin(Player player) {
        long remaining = flySeconds.getOrDefault(player.getUniqueId(), 0L);
        if (remaining <= 0) return;
        player.setAllowFlight(true);
        sendMsg(player, "fly-remaining",
                Map.of("{remaining}", formatTime(remaining)));
    }

    /**
     * Called when a player quits.
     * Persists the current remaining time to disk.
     */
    public void onPlayerQuit(Player player) {
        if (flySeconds.containsKey(player.getUniqueId())) {
            save();
        }
    }

    /** Returns remaining fly seconds for a player (0 if none). */
    public long getRemainingSeconds(UUID uuid) {
        return flySeconds.getOrDefault(uuid, 0L);
    }

    /** Snapshot of all players with remaining fly time (UUID -> seconds). */
    public Map<UUID, Long> getAllRemainingSeconds() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(flySeconds));
    }

    /** Returns true if the player has any remaining fly time. */
    public boolean hasFlyTime(UUID uuid) {
        return flySeconds.getOrDefault(uuid, 0L) > 0L;
    }

    /**
     * Remove all fly time from a player immediately.
     * Disables flight if the player is online.
     *
     * @return true if the player had fly time that was removed
     */
    public boolean removeFly(UUID uuid) {
        if (flySeconds.remove(uuid) == null) return false;
        // Revoke LP permission
        if (plugin.getLuckPermsHook().isAvailable()) {
            plugin.getLuckPermsHook().revokeFlyPermission(uuid);
        }
        Player p = Bukkit.getPlayer(uuid);
        if (p != null) {
            p.setAllowFlight(false);
            p.setFlying(false);
        }
        save();
        return true;
    }

    // ── Helpers ────────────────────────────────────────────────────────

    private void sendMsg(Player p, String key, Map<String, String> replacements) {
        String raw = plugin.getMessageUtil().get(key);
        if (replacements != null) {
            for (Map.Entry<String, String> e : replacements.entrySet()) {
                raw = raw.replace(e.getKey(), e.getValue());
            }
        }
        p.sendMessage(MessageUtil.color(raw));
    }

    /** Formats a duration in seconds into human-readable string, e.g. "2h30m", "5m10s", "45s". */
    public static String formatTime(long seconds) {
        if (seconds >= 3600) {
            long h = seconds / 3600;
            long m = (seconds % 3600) / 60;
            return h + "h" + (m > 0 ? m + "m" : "");
        } else if (seconds >= 60) {
            long m = seconds / 60;
            long s = seconds % 60;
            return m + "m" + (s > 0 ? s + "s" : "");
        } else {
            return seconds + "s";
        }
    }
}
