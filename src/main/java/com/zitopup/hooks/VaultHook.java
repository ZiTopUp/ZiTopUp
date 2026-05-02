package com.zitopup.hooks;

import com.zitopup.ZiTopup;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;

/**
 * Hook for Vault Economy API.
 */
public class VaultHook {

    private final ZiTopup plugin;
    private Economy economy;
    private boolean available = false;

    public VaultHook(ZiTopup plugin) {
        this.plugin = plugin;
    }

    public boolean setup() {
        if (!plugin.getConfig().getBoolean("hooks.vault.enabled", true)) return false;
        if (plugin.getServer().getPluginManager().getPlugin("Vault") == null) {
            plugin.getLogger().warning("[ZiTopup] Vault not found – economy hook disabled.");
            return false;
        }
        RegisteredServiceProvider<Economy> rsp =
                plugin.getServer().getServicesManager().getRegistration(Economy.class);
        if (rsp == null) {
            plugin.getLogger().warning("[ZiTopup] No Economy provider registered with Vault.");
            return false;
        }
        economy  = rsp.getProvider();
        available = true;
        plugin.getLogger().info("[ZiTopup] Vault Economy hooked: " + economy.getName());
        return true;
    }

    public boolean isAvailable() { return available; }

    /**
     * Deposit {@code amount} into the player's economy account.
     * Works for both online and offline players.
     */
    public boolean deposit(OfflinePlayer player, double amount) {
        if (!available) return false;
        try {
            return economy.depositPlayer(player, amount).transactionSuccess();
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] Vault deposit error: " + e.getMessage());
            return false;
        }
    }

    public boolean withdraw(OfflinePlayer player, double amount) {
        if (!available) return false;
        try {
            return economy.withdrawPlayer(player, amount).transactionSuccess();
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] Vault withdraw error: " + e.getMessage());
            return false;
        }
    }

    public double getBalance(OfflinePlayer player) {
        if (!available) return 0;
        return economy.getBalance(player);
    }

    public Economy getEconomy() { return economy; }
}
