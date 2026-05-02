package com.zitopup.managers;

import com.zitopup.ZiTopup;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages BossBar countdowns for pending payment transactions.
 *
 * When a player creates a topup request, a BossBar shows:
 * - Package name
 * - Remaining time until expires
 *
 * BossBar auto-removes when:
 * - Transaction completed
 * - Transaction expired
 * - Player quits
 */
public class PendingTransactionBossBar {

    private final ZiTopup plugin;
    private static final class BarState {
        private final BossBar bar;
        private final String packageName;
        private final long totalSeconds;
        private final long expiresAtMillis;

        private BarState(BossBar bar, String packageName, long totalSeconds, long expiresAtMillis) {
            this.bar = bar;
            this.packageName = packageName;
            this.totalSeconds = totalSeconds;
            this.expiresAtMillis = expiresAtMillis;
        }
    }

    /** UUID → (transactionId → BarState) */
    private final Map<UUID, Map<String, BarState>> activeBars = new ConcurrentHashMap<>();
    private int schedulerTaskId = -1;

    public PendingTransactionBossBar(ZiTopup plugin) {
        this.plugin = plugin;
    }

    public void startScheduler() {
        if (schedulerTaskId != -1) return;
        schedulerTaskId = Bukkit.getScheduler()
                .runTaskTimer(plugin, this::tick, 20L, 20L)
                .getTaskId();
    }

    public void stopScheduler() {
        if (schedulerTaskId != -1) {
            Bukkit.getScheduler().cancelTask(schedulerTaskId);
            schedulerTaskId = -1;
        }
    }

    /**
     * Show a BossBar countdown for a pending transaction.
     *
     * @param playerUUID     player UUID
     * @param transactionId  transaction ID (used as key)
     * @param packageName    package display name (colored)
     * @param timeoutSeconds total timeout in seconds
     */
    public void showTransactionBossBar(UUID playerUUID, String transactionId, String packageName, long timeoutSeconds) {
        Player p = Bukkit.getPlayer(playerUUID);
        if (p == null) return;

        long safeTimeoutSeconds = Math.max(1L, timeoutSeconds);
        long expiresAtMillis = System.currentTimeMillis() + (safeTimeoutSeconds * 1000L);

        // Create BossBar with package name + remaining time
        BossBar bar = Bukkit.createBossBar(
            buildTitle(packageName, safeTimeoutSeconds),
                BarColor.YELLOW,
                BarStyle.SOLID
        );
        bar.addPlayer(p);
        bar.setProgress(1.0);  // Start at full

        // Store the bar
        activeBars.computeIfAbsent(playerUUID, k -> new ConcurrentHashMap<>())
            .put(transactionId, new BarState(bar, packageName, safeTimeoutSeconds, expiresAtMillis));
    }

    /**
     * Remove and hide a transaction's BossBar.
     */
    public void hideTransactionBossBar(UUID playerUUID, String transactionId) {
        Map<String, BarState> playerBars = activeBars.get(playerUUID);
        if (playerBars == null) return;

        BarState state = playerBars.remove(transactionId);
        if (state != null) {
            state.bar.removeAll();
        }

        if (playerBars.isEmpty()) {
            activeBars.remove(playerUUID);
        }
    }

    /**
     * Called when player quits — remove all bars.
     */
    public void onPlayerQuit(UUID playerUUID) {
        Map<String, BarState> playerBars = activeBars.remove(playerUUID);
        if (playerBars != null) {
            playerBars.values().forEach(state -> state.bar.removeAll());
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();

        for (Map.Entry<UUID, Map<String, BarState>> playerEntry : activeBars.entrySet()) {
            UUID playerUUID = playerEntry.getKey();
            Player player = Bukkit.getPlayer(playerUUID);
            if (player == null || !player.isOnline()) {
                continue;
            }

            Map<String, BarState> playerBars = playerEntry.getValue();
            Iterator<Map.Entry<String, BarState>> it = playerBars.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, BarState> txEntry = it.next();
                BarState state = txEntry.getValue();

                long remainingSeconds = Math.max(0L, (state.expiresAtMillis - now + 999L) / 1000L);
                double progress = Math.max(0.0D, Math.min(1.0D, remainingSeconds / (double) state.totalSeconds));

                state.bar.setProgress(progress);
                state.bar.setTitle(buildTitle(state.packageName, remainingSeconds));

                if (remainingSeconds <= 0L) {
                    state.bar.removeAll();
                    it.remove();
                }
            }

            if (playerBars.isEmpty()) {
                activeBars.remove(playerUUID);
            }
        }
    }

    private String buildTitle(String packageName, long remainingSeconds) {
        return ChatColor.translateAlternateColorCodes('&', packageName)
                + ChatColor.GRAY + " ("
                + ChatColor.YELLOW + formatTime(remainingSeconds)
                + ChatColor.GRAY + ")";
    }

    private String formatTime(long seconds) {
        long total = Math.max(0L, seconds);
        long m = total / 60L;
        long s = total % 60L;
        return m + "m " + s + "s";
    }
}
