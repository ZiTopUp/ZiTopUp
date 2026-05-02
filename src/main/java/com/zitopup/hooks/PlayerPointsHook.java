package com.zitopup.hooks;

import com.zitopup.ZiTopup;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Hook for the PlayerPoints plugin.
 */
public class PlayerPointsHook {

    private final ZiTopup plugin;
    private boolean available = false;
    private Object api;
    private Method giveMethod;
    private Method takeMethod;
    private Method lookMethod;

    public PlayerPointsHook(ZiTopup plugin) {
        this.plugin = plugin;
    }

    public boolean setup() {
        if (!plugin.getConfig().getBoolean("hooks.playerpoints.enabled", false)) return false;
        Plugin pp = plugin.getServer().getPluginManager().getPlugin("PlayerPoints");
        if (pp == null) {
            plugin.getLogger().warning("[ZiTopup] PlayerPoints not found – PlayerPoints hook disabled.");
            return false;
        }
        try {
            Method getApiMethod = pp.getClass().getMethod("getAPI");
            api = getApiMethod.invoke(pp);
            if (api == null) {
                plugin.getLogger().warning("[ZiTopup] PlayerPoints API unavailable – hook disabled.");
                return false;
            }

            Class<?> apiClass = api.getClass();
            giveMethod = apiClass.getMethod("give", UUID.class, int.class);
            lookMethod = apiClass.getMethod("look", UUID.class);
            // PlayerPoints API: "take" removes points; fall back gracefully if absent
            try { takeMethod = apiClass.getMethod("take", UUID.class, int.class); }
            catch (NoSuchMethodException ignored) { takeMethod = null; }

            available = true;
            plugin.getLogger().info("[ZiTopup] PlayerPoints hooked successfully.");
            return true;
        } catch (Exception e) {
            plugin.getLogger().warning("[ZiTopup] PlayerPoints hook setup failed: " + e.getMessage());
            return false;
        }
    }

    public boolean isAvailable() { return available; }

    /**
     * Give {@code amount} points to the player (online or offline).
     */
    public boolean give(UUID playerUUID, int amount) {
        if (!available) return false;
        try {
            Object result = giveMethod.invoke(api, playerUUID, amount);
            return result instanceof Boolean bool ? bool : false;
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] PlayerPoints give error: " + e.getMessage());
            return false;
        }
    }

    /**
     * Take (deduct) {@code amount} points from the player.
     * Returns false if the take API is not available or the call fails.
     */
    public boolean take(UUID playerUUID, int amount) {
        if (!available || takeMethod == null) return false;
        try {
            Object result = takeMethod.invoke(api, playerUUID, amount);
            return result instanceof Boolean bool ? bool : true;
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] PlayerPoints take error: " + e.getMessage());
            return false;
        }
    }

    public int getPoints(UUID playerUUID) {
        if (!available) return 0;
        try {
            Object result = lookMethod.invoke(api, playerUUID);
            return result instanceof Number number ? number.intValue() : 0;
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] PlayerPoints look error: " + e.getMessage());
            return 0;
        }
    }

    public Object getApi() { return api; }
}
