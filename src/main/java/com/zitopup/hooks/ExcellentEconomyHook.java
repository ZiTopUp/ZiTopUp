package com.zitopup.hooks;

import com.zitopup.ZiTopup;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Hook for ExcellentEconomy API.
 *
 * Uses reflection to avoid a compile-time dependency while still
 * integrating with the official API exposed via Bukkit ServiceManager.
 */
public class ExcellentEconomyHook {

    private final ZiTopup plugin;
    private boolean available = false;

    private Object api;
    private String currencyId;

    private Method canPerformOperationsMethod;
    private Method hasCurrencyMethod;

    private Method getBalanceCachedMethod; // getBalance(Player, String)
    private Method getBalanceAsyncMethod;  // getBalanceAsync(UUID, String)
    private Method depositCachedMethod;    // deposit(Player, String, double)
    private Method depositAsyncMethod;     // depositAsync(UUID, String, double)
    private Method withdrawCachedMethod;   // withdraw(Player, String, double)
    private Method withdrawAsyncMethod;    // withdrawAsync(UUID, String, double)

    public ExcellentEconomyHook(ZiTopup plugin) {
        this.plugin = plugin;
    }

    public boolean setup() {
        if (!plugin.getConfig().getBoolean("hooks.excellenteconomy.enabled", false)) return false;

        Plugin ee = plugin.getServer().getPluginManager().getPlugin("ExcellentEconomy");
        if (ee == null) {
            plugin.getLogger().warning("[ZiTopup] ExcellentEconomy not found - hook disabled.");
            return false;
        }

        try {
            Class<?> apiClass = Class.forName("su.nightexpress.excellenteconomy.api.ExcellentEconomyAPI");
            @SuppressWarnings("unchecked")
            Class<Object> serviceClass = (Class<Object>) apiClass;
            RegisteredServiceProvider<Object> provider = Bukkit.getServicesManager().getRegistration(serviceClass);
            if (provider == null || provider.getProvider() == null) {
                plugin.getLogger().warning("[ZiTopup] ExcellentEconomy API service not found via ServiceManager.");
                return false;
            }

            api = provider.getProvider();
            currencyId = plugin.getConfig().getString("hooks.excellenteconomy.currency", "default");

            canPerformOperationsMethod = apiClass.getMethod("canPerformOperations");
            hasCurrencyMethod = apiClass.getMethod("hasCurrency", String.class);

            getBalanceCachedMethod = apiClass.getMethod("getBalance", Player.class, String.class);
            getBalanceAsyncMethod = apiClass.getMethod("getBalanceAsync", UUID.class, String.class);

            depositCachedMethod = apiClass.getMethod("deposit", Player.class, String.class, double.class);
            depositAsyncMethod = apiClass.getMethod("depositAsync", UUID.class, String.class, double.class);

            withdrawCachedMethod = apiClass.getMethod("withdraw", Player.class, String.class, double.class);
            withdrawAsyncMethod = apiClass.getMethod("withdrawAsync", UUID.class, String.class, double.class);

            Object hasCurrency = hasCurrencyMethod.invoke(api, currencyId);
            if (hasCurrency instanceof Boolean b && !b) {
                plugin.getLogger().warning("[ZiTopup] ExcellentEconomy currency '" + currencyId + "' not found.");
                return false;
            }

            available = true;
            plugin.getLogger().info("[ZiTopup] ExcellentEconomy hooked, currency: " + currencyId);
            return true;
        } catch (Exception e) {
            plugin.getLogger().warning("[ZiTopup] ExcellentEconomy hook setup failed: " + e.getMessage());
            return false;
        }
    }

    public boolean isAvailable() { return available; }

    public double getBalance(UUID uuid, Player onlinePlayer) {
        if (!available) return 0;
        if (!canPerformOperations()) return 0;

        try {
            if (onlinePlayer != null) {
                Object cached = getBalanceCachedMethod.invoke(api, onlinePlayer, currencyId);
                return cached instanceof Number n ? n.doubleValue() : 0;
            }

            Object future = getBalanceAsyncMethod.invoke(api, uuid, currencyId);
            return waitForBalance(future);
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] ExcellentEconomy getBalance error: " + e.getMessage());
            return 0;
        }
    }

    public boolean deposit(UUID uuid, Player onlinePlayer, double amount) {
        if (!available || amount <= 0) return false;
        if (!canPerformOperations()) return false;

        try {
            if (onlinePlayer != null) {
                // Online path: call cached API once (NOT followed by async to avoid double deposit).
                // Use balance-delta as fallback when OperationResult shape is unknown.
                double before = getBalance(uuid, onlinePlayer);
                plugin.debugLog("[ExcellentEconomy] deposit player=" + onlinePlayer.getName()
                        + " before=" + before + " amount=" + amount);

                Object result = depositCachedMethod.invoke(api, onlinePlayer, currencyId, amount);
                Boolean ok = evaluateOperationResult(result);
                plugin.debugLog("[ExcellentEconomy] depositCached result-type="
                        + (result == null ? "null" : result.getClass().getSimpleName()) + " evaluated=" + ok);

                if (ok != null) {
                    // API gave a clear answer — trust it
                    if (!ok) plugin.getLogger().warning("[ZiTopup] ExcellentEconomy deposit returned failure for " + onlinePlayer.getName());
                    return ok;
                }

                // Result shape unknown — verify by balance delta
                double after    = getBalance(uuid, onlinePlayer);
                double expected = before + amount;
                boolean deltaOk = Math.abs(after - expected) < 0.0001;
                plugin.debugLog("[ExcellentEconomy] deposit balance-verify after=" + after
                        + " expected=" + expected + " deltaOk=" + deltaOk);
                return deltaOk;
            }

            // Offline player: async only
            plugin.debugLog("[ExcellentEconomy] deposit async (offline) uuid=" + uuid);
            Object future = depositAsyncMethod.invoke(api, uuid, currencyId, amount);
            return waitForOperation(future);
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] ExcellentEconomy deposit error: " + e.getMessage());
            return false;
        }
    }

    public boolean withdraw(UUID uuid, Player onlinePlayer, double amount) {
        if (!available || amount <= 0) return false;
        if (!canPerformOperations()) return false;

        try {
            if (onlinePlayer != null) {
                double before = getBalance(uuid, onlinePlayer);
                plugin.debugLog("[ExcellentEconomy] withdraw player=" + onlinePlayer.getName()
                        + " before=" + before + " amount=" + amount);

                Object result = withdrawCachedMethod.invoke(api, onlinePlayer, currencyId, amount);
                Boolean ok = evaluateOperationResult(result);
                plugin.debugLog("[ExcellentEconomy] withdrawCached result-type="
                        + (result == null ? "null" : result.getClass().getSimpleName()) + " evaluated=" + ok);

                if (ok != null) {
                    if (!ok) plugin.getLogger().warning("[ZiTopup] ExcellentEconomy withdraw returned failure for " + onlinePlayer.getName());
                    return ok;
                }

                // Verify by balance delta
                double after    = getBalance(uuid, onlinePlayer);
                double expected = before - amount;
                boolean deltaOk = Math.abs(after - expected) < 0.0001;
                plugin.debugLog("[ExcellentEconomy] withdraw balance-verify after=" + after
                        + " expected=" + expected + " deltaOk=" + deltaOk);
                return deltaOk;
            }

            // Offline player: async only
            plugin.debugLog("[ExcellentEconomy] withdraw async (offline) uuid=" + uuid);
            Object future = withdrawAsyncMethod.invoke(api, uuid, currencyId, amount);
            return waitForOperation(future);
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] ExcellentEconomy withdraw error: " + e.getMessage());
            return false;
        }
    }

    public String getCurrencyId() {
        return currencyId;
    }

    private boolean canPerformOperations() {
        try {
            Object value = canPerformOperationsMethod.invoke(api);
            return !(value instanceof Boolean b) || b;
        } catch (Exception e) {
            return true;
        }
    }

    private boolean waitForOperation(Object futureObj) {
        if (!(futureObj instanceof CompletableFuture<?> future)) return false;
        try {
            Object result = future.get(5, TimeUnit.SECONDS);
            Boolean ok = evaluateOperationResult(result);
            return ok != null ? ok : result != null;
        } catch (TimeoutException e) {
            // ExcellentEconomy may complete async slightly later; avoid false transaction failure.
            plugin.getLogger().warning("[ZiTopup] ExcellentEconomy async operation timed out after 5s; treating as pending-success.");
            return true;
        } catch (Exception e) {
            plugin.getLogger().warning("[ZiTopup] ExcellentEconomy async operation timed out/failed: " + e.getMessage());
            return false;
        }
    }

    private Boolean evaluateOperationResult(Object result) {
        if (result == null) return false;
        if (result instanceof Boolean b) return b;

        try {
            Method isSuccess = result.getClass().getMethod("isSuccess");
            Object success = isSuccess.invoke(result);
            if (success instanceof Boolean b) return b;
        } catch (NoSuchMethodException ignored) {
            // Try alternate naming below.
        } catch (Exception ignored) {
        }

        try {
            Method isSuccessful = result.getClass().getMethod("isSuccessful");
            Object success = isSuccessful.invoke(result);
            if (success instanceof Boolean b) return b;
        } catch (NoSuchMethodException ignored) {
            // Unknown result type, let caller decide fallback.
        } catch (Exception ignored) {
        }

        return null;
    }

    private double waitForBalance(Object futureObj) {
        if (!(futureObj instanceof CompletableFuture<?> future)) return 0;
        try {
            Object result = future.get(5, TimeUnit.SECONDS);
            return result instanceof Number n ? n.doubleValue() : 0;
        } catch (Exception e) {
            plugin.getLogger().warning("[ZiTopup] ExcellentEconomy getBalanceAsync timed out/failed: " + e.getMessage());
            return 0;
        }
    }
}