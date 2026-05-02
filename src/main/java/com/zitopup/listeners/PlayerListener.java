package com.zitopup.listeners;

import com.zitopup.ZiTopup;
import com.zitopup.managers.RankExpiryManager;
import com.zitopup.utils.MessageUtil;
import com.zitopup.utils.TaskHelper;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.Material;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapView;

/**
 * Handles player join/quit events relevant to ZiTopup.
 *
 * On join:
 *  • Show active promo boss bars to the player
 *  • Check and demote expired ranks (if configured)
 */
public class PlayerListener implements Listener {

    private final ZiTopup plugin;

    public PlayerListener(ZiTopup plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();

        // Show promo boss bars
        plugin.getBossBarManager().showAllBarsTo(player);

        // Restore timed fly if the player has remaining time
        if (plugin.getFlyTimeManager() != null) {
            plugin.getFlyTimeManager().onPlayerJoin(player);
        }

        // Check and demote expired ranks (async to avoid blocking join)
        if (plugin.getConfig().getBoolean("luckperms.check-expired-on-login", true)
                && plugin.getLuckPermsHook().isAvailable()
                && plugin.getRankExpiryManager() != null) {
            TaskHelper.runAsync(plugin, () -> {
                plugin.getRankExpiryManager().checkAndDemote(player.getUniqueId());

                // Warning: notify if rank is expiring soon
                RankExpiryManager.RankExpiry expiry =
                        plugin.getRankExpiryManager().getExpiry(player.getUniqueId());
                if (expiry != null && expiry.expiresMs() > 0) {
                    long remaining = expiry.expiresMs() - System.currentTimeMillis();
                    int warningDays = plugin.getConfig().getInt("luckperms.expiry-warning-days", 7);
                    if (remaining > 0 && remaining <= (long) warningDays * 86_400_000L) {
                        long days = remaining / 86_400_000L;
                        String msg = plugin.getMessageUtil().get("rank-expiry-warning")
                                .replace("{rank}", expiry.rankName())
                                .replace("{days}", String.valueOf(days));
                        org.bukkit.Bukkit.getScheduler().runTask(plugin, () ->
                                player.sendMessage(MessageUtil.color(msg)));
                    }
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerDropItem(PlayerDropItemEvent event) {
        ItemStack item = event.getItemDrop().getItemStack();
        if (item.getType() != Material.FILLED_MAP) return;
        if (!(item.getItemMeta() instanceof MapMeta meta)) return;
        MapView view = meta.getMapView();
        if (view != null && plugin.getQrMapManager().isTrackedMap(view.getId())) {
            event.getItemDrop().remove();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        // Revoke any pending QR map items so the player doesn't keep them
        plugin.getQrMapManager().revokePlayerMaps(event.getPlayer().getUniqueId());

        // Cleanup pending transaction countdown bars for this player
        if (plugin.getPendingTransactionBossBar() != null) {
            plugin.getPendingTransactionBossBar().onPlayerQuit(event.getPlayer().getUniqueId());
        }

        // Persist remaining fly time to disk
        if (plugin.getFlyTimeManager() != null) {
            plugin.getFlyTimeManager().onPlayerQuit(event.getPlayer());
        }
    }
}

