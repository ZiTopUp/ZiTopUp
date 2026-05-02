package com.zitopup.managers;

import com.zitopup.ZiTopup;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.util.HashMap;
import java.util.Map;

/**
 * Manages Adventure API BossBars for active promotions.
 * Each promo gets its own BossBar; they are shown to all online players.
 */
public class BossBarManager {

    private final ZiTopup plugin;
    /** promoId → BossBar */
    private final Map<String, BossBar> promoBars = new HashMap<>();

    private BossBar.Color color  = BossBar.Color.YELLOW;
    private BossBar.Overlay style = BossBar.Overlay.PROGRESS;

    public BossBarManager(ZiTopup plugin) {
        this.plugin = plugin;
        loadConfig();
    }

    private void loadConfig() {
        String colorStr = plugin.getConfig().getString("bossbar.color", "YELLOW").toUpperCase();
        String styleStr = plugin.getConfig().getString("bossbar.style", "SOLID").toUpperCase();
        try { color = BossBar.Color.valueOf(colorStr); } catch (Exception ignored) {}
        style = switch (styleStr) {
            case "SEGMENTED_6"  -> BossBar.Overlay.NOTCHED_6;
            case "SEGMENTED_10" -> BossBar.Overlay.NOTCHED_10;
            case "SEGMENTED_12" -> BossBar.Overlay.NOTCHED_12;
            case "SEGMENTED_20" -> BossBar.Overlay.NOTCHED_20;
            default             -> BossBar.Overlay.PROGRESS;
        };
    }

    /**
     * Create or update the BossBar for the given promo.
     * Adds it to all currently online players.
     */
    public void updatePromoBar(String promoId, String legacyText) {
        Component name    = LegacyComponentSerializer.legacyAmpersand().deserialize(legacyText);
        float     progress = (float) plugin.getConfig().getDouble("bossbar.progress", 1.0);

        BossBar bar = promoBars.get(promoId);
        if (bar == null) {
            bar = BossBar.bossBar(name, progress, color, style);
            promoBars.put(promoId, bar);
            // Show to all online players
            final BossBar finalBar = bar;
            plugin.getServer().getOnlinePlayers()
                    .forEach(p -> p.showBossBar(finalBar));
        } else {
            bar.name(name);
            bar.progress(progress);
        }
    }

    /** Remove a promo's BossBar from all players. */
    public void removePromoBar(String promoId) {
        BossBar bar = promoBars.remove(promoId);
        if (bar != null) {
            plugin.getServer().getOnlinePlayers()
                    .forEach(p -> p.hideBossBar(bar));
        }
    }

    /** Called when a player joins – show all active promo bars. */
    public void showAllBarsTo(org.bukkit.entity.Player player) {
        if (!plugin.getConfig().getBoolean("bossbar.enabled", true)) return;
        promoBars.values().forEach(player::showBossBar);
    }

    /** Called when plugin disables – remove bars from everyone. */
    public void clearAll() {
        promoBars.forEach((id, bar) ->
            plugin.getServer().getOnlinePlayers()
                    .forEach(p -> p.hideBossBar(bar)));
        promoBars.clear();
    }
}
