package com.zitopup.hooks;

import com.zitopup.ZiTopup;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Hook for CoinsEngine by NightExpress (su.nightexpress.coinsengine).
 *
 * Uses a static API (no ServiceManager needed). Success is determined by
 * balance-delta verification instead of trusting a return value, since
 * CoinsEngine's addBalance / removeBalance return void.
 *
 * Supported API (via reflection):
 *   su.nightexpress.coinsengine.api.CoinsEngineAPI  [static methods]
 *     getCurrency(String)                          -> Currency
 *     getBalance(Player, Currency)                 -> double
 *     getBalance(UUID, Currency)                   -> double (if available)
 *     addBalance(Player, Currency, double)         -> void
 *     addBalance(UUID, Currency, double)           -> void (if available)
 *     removeBalance(Player, Currency, double)      -> void
 *     removeBalance(UUID, Currency, double)        -> void (if available)
 */
public class CoinsEngineHook {

    private static final double EPSILON = 0.0001;

    private final ZiTopup plugin;
    private boolean available = false;

    private Method getCurrencyMethod;    // static getCurrency(String) -> Currency
    private Method getBalanceMethod;     // static getBalance(Player, Currency) -> double
    private Method getBalanceByUuidMethod;// static getBalance(UUID, Currency/String) -> double
    private Method addBalanceMethod;     // static addBalance(Player, Currency, double) -> void
    private Method addBalanceByUuidMethod;// static addBalance(UUID, Currency/String, double) -> void
    private Method removeBalanceMethod;  // static removeBalance or deductBalance(Player, Currency, double) -> void
    private Method removeBalanceByUuidMethod; // static removeBalance(UUID, Currency/String, double) -> void
    private Object coinType;             // resolved Currency instance

    public CoinsEngineHook(ZiTopup plugin) {
        this.plugin = plugin;
    }

    public boolean setup() {
        if (!plugin.getConfig().getBoolean("hooks.coinsengine.enabled", false)) return false;

        // NightExpress plugin name is "CoinsEngine" (with an 's')
        Plugin ce = plugin.getServer().getPluginManager().getPlugin("CoinsEngine");
        if (ce == null) {
            plugin.getLogger().warning("[ZiTopup] CoinsEngine not found \u2013 hook disabled.");
            return false;
        }
        try {
            String currency    = plugin.getConfig().getString("hooks.coinsengine.currency", "coins");
            Class<?> apiClass      = Class.forName("su.nightexpress.coinsengine.api.CoinsEngineAPI");
            Class<?> currencyClass = Class.forName("su.nightexpress.coinsengine.api.currency.Currency");

            getCurrencyMethod = apiClass.getMethod("getCurrency", String.class);
            getBalanceMethod  = apiClass.getMethod("getBalance",  Player.class, currencyClass);
            addBalanceMethod  = apiClass.getMethod("addBalance",  Player.class, currencyClass, double.class);
            getBalanceByUuidMethod = findUuidMethod(apiClass, "getBalance", currencyClass);
            addBalanceByUuidMethod = findUuidMethod(apiClass, "addBalance", currencyClass);

            // removeBalance method name varies by CE version; try common names
            Method rm = null;
            for (String name : new String[]{"removeBalance", "deductBalance", "withdrawBalance", "takeBalance"}) {
                try { rm = apiClass.getMethod(name, Player.class, currencyClass, double.class); break; }
                catch (NoSuchMethodException ignored) {}
            }
            removeBalanceMethod = rm;

            Method rmUuid = null;
            for (String name : new String[]{"removeBalance", "deductBalance", "withdrawBalance", "takeBalance"}) {
                rmUuid = findUuidMethod(apiClass, name, currencyClass);
                if (rmUuid != null) break;
            }
            removeBalanceByUuidMethod = rmUuid;

            coinType = getCurrencyMethod.invoke(null, currency); // static call
            if (coinType == null) {
                plugin.getLogger().warning("[ZiTopup] CoinsEngine currency '" + currency + "' not found!");
                return false;
            }

            available = true;
            plugin.getLogger().info("[ZiTopup] CoinsEngine hooked, currency: " + currency
                    + (removeBalanceMethod == null ? " (removeBalance unavailable – deduct will fail)" : ""));
            return true;
        } catch (Exception e) {
            plugin.getLogger().warning("[ZiTopup] CoinsEngine hook setup failed: " + e.getMessage());
            return false;
        }
    }

    public boolean isAvailable() { return available; }

    /** Get the coin balance for an online player. Returns 0 if unavailable. */
    public double getCoins(Player player) {
        if (!available || player == null) return 0;
        try {
            Object result = getBalanceMethod.invoke(null, player, coinType);
            return result instanceof Number n ? n.doubleValue() : 0;
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] CoinsEngine getBalance error: " + e.getMessage());
            return 0;
        }
    }

    /** Get coins using UUID path (works for offline players when API supports it). */
    public double getCoins(UUID uuid, Player onlinePlayer) {
        if (!available || uuid == null) return 0;
        if (onlinePlayer != null) return getCoins(onlinePlayer);

        if (getBalanceByUuidMethod == null) return 0;
        try {
            Object result = invokeUuidMethod(getBalanceByUuidMethod, uuid);
            return result instanceof Number n ? n.doubleValue() : 0;
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] CoinsEngine getBalance(UUID) error: " + e.getMessage());
            return 0;
        }
    }

    /**
     * Add coins to an online player.
     * Success is verified by reading the balance before and after the operation.
     */
    public boolean addCoins(Player player, double amount) {
        if (!available || player == null) return false;
        try {
            double before = getCoins(player);
            plugin.debugLog("[CoinsEngine] addCoins player=" + player.getName()
                    + " before=" + before + " adding=" + amount);

            addBalanceMethod.invoke(null, player, coinType, amount);

            double after    = getCoins(player);
            double expected = before + amount;
            boolean success = Math.abs(after - expected) < EPSILON;

            plugin.debugLog("[CoinsEngine] addCoins after=" + after
                    + " expected=" + expected + " success=" + success);

            if (!success) {
                plugin.getLogger().warning("[ZiTopup] CoinsEngine addCoins delta mismatch:"
                        + " player=" + player.getName()
                        + " before=" + before + " expected=" + expected + " actual=" + after);
            }
            return success;
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] CoinsEngine addCoins error: " + e.getMessage());
            return false;
        }
    }

    /** Add coins with UUID fallback for offline players. */
    public boolean addCoins(UUID uuid, Player onlinePlayer, double amount) {
        if (!available || uuid == null) return false;
        if (onlinePlayer != null) return addCoins(onlinePlayer, amount);
        if (addBalanceByUuidMethod == null) return false;

        try {
            double before = getCoins(uuid, null);
            plugin.debugLog("[CoinsEngine] addCoins(UUID) uuid=" + uuid
                    + " before=" + before + " adding=" + amount);

            invokeUuidMethod(addBalanceByUuidMethod, uuid, amount);

            double after = getCoins(uuid, null);
            double expected = before + amount;
            boolean success = Math.abs(after - expected) < EPSILON;

            plugin.debugLog("[CoinsEngine] addCoins(UUID) after=" + after
                    + " expected=" + expected + " success=" + success);
            return success;
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] CoinsEngine addCoins(UUID) error: " + e.getMessage());
            return false;
        }
    }

    /**
     * Remove coins from an online player.
     * Success is verified by reading the balance before and after the operation.
     */
    public boolean removeCoins(Player player, double amount) {
        if (!available || player == null || removeBalanceMethod == null) return false;
        try {
            double before = getCoins(player);
            if (before < amount - EPSILON) {
                plugin.getLogger().warning("[ZiTopup] CoinsEngine removeCoins insufficient balance:"
                        + " player=" + player.getName() + " has=" + before + " needs=" + amount);
                return false;
            }

            plugin.debugLog("[CoinsEngine] removeCoins player=" + player.getName()
                    + " before=" + before + " removing=" + amount);

            removeBalanceMethod.invoke(null, player, coinType, amount);

            double after    = getCoins(player);
            double expected = before - amount;
            boolean success = Math.abs(after - expected) < EPSILON;

            plugin.debugLog("[CoinsEngine] removeCoins after=" + after
                    + " expected=" + expected + " success=" + success);

            if (!success) {
                plugin.getLogger().warning("[ZiTopup] CoinsEngine removeCoins delta mismatch:"
                        + " player=" + player.getName()
                        + " before=" + before + " expected=" + expected + " actual=" + after);
            }
            return success;
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] CoinsEngine removeCoins error: " + e.getMessage());
            return false;
        }
    }

    /** Remove coins with UUID fallback for offline players. */
    public boolean removeCoins(UUID uuid, Player onlinePlayer, double amount) {
        if (!available || uuid == null) return false;
        if (onlinePlayer != null) return removeCoins(onlinePlayer, amount);
        if (removeBalanceByUuidMethod == null) return false;

        try {
            double before = getCoins(uuid, null);
            if (before < amount - EPSILON) {
                plugin.getLogger().warning("[ZiTopup] CoinsEngine removeCoins(UUID) insufficient balance:"
                        + " uuid=" + uuid + " has=" + before + " needs=" + amount);
                return false;
            }

            plugin.debugLog("[CoinsEngine] removeCoins(UUID) uuid=" + uuid
                    + " before=" + before + " removing=" + amount);

            invokeUuidMethod(removeBalanceByUuidMethod, uuid, amount);

            double after = getCoins(uuid, null);
            double expected = before - amount;
            boolean success = Math.abs(after - expected) < EPSILON;

            plugin.debugLog("[CoinsEngine] removeCoins(UUID) after=" + after
                    + " expected=" + expected + " success=" + success);
            return success;
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] CoinsEngine removeCoins(UUID) error: " + e.getMessage());
            return false;
        }
    }

    private Method findUuidMethod(Class<?> apiClass, String methodName, Class<?> currencyClass) {
        try {
            return apiClass.getMethod(methodName, UUID.class, currencyClass, double.class);
        } catch (NoSuchMethodException ignored) {
        }
        try {
            return apiClass.getMethod(methodName, UUID.class, String.class, double.class);
        } catch (NoSuchMethodException ignored) {
        }
        try {
            if ("getBalance".equals(methodName)) {
                return apiClass.getMethod(methodName, UUID.class, currencyClass);
            }
        } catch (NoSuchMethodException ignored) {
        }
        try {
            if ("getBalance".equals(methodName)) {
                return apiClass.getMethod(methodName, UUID.class, String.class);
            }
        } catch (NoSuchMethodException ignored) {
        }
        return null;
    }

    private Object invokeUuidMethod(Method method, UUID uuid) throws Exception {
        Class<?>[] types = method.getParameterTypes();
        if (types.length == 2 && types[1] == String.class) {
            return method.invoke(null, uuid, plugin.getConfig().getString("hooks.coinsengine.currency", "coins"));
        }
        if (types.length == 2) {
            return method.invoke(null, uuid, coinType);
        }
        return method.invoke(null, uuid);
    }

    private Object invokeUuidMethod(Method method, UUID uuid, double amount) throws Exception {
        Class<?>[] types = method.getParameterTypes();
        if (types.length == 3 && types[1] == String.class) {
            return method.invoke(null, uuid, plugin.getConfig().getString("hooks.coinsengine.currency", "coins"), amount);
        }
        if (types.length == 3) {
            return method.invoke(null, uuid, coinType, amount);
        }
        return method.invoke(null, uuid, amount);
    }
}
