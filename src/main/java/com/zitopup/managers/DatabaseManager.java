package com.zitopup.managers;

import com.zitopup.ZiTopup;
import com.zitopup.database.Database;
import com.zitopup.database.H2Database;
import com.zitopup.database.MongoDatabase;
import com.zitopup.database.MySQLDatabase;
import com.zitopup.models.PlayerTopupData;
import com.zitopup.models.Transaction;

import java.util.List;
import java.util.UUID;

/**
 * Facade that picks the correct database implementation from config
 * and exposes a single access point to the rest of the plugin.
 */
public class DatabaseManager {

    private final ZiTopup plugin;
    private Database database;

    public DatabaseManager(ZiTopup plugin) {
        this.plugin = plugin;
    }

    public void initialize() {
        String type = plugin.getConfig().getString("database.type", "h2").toLowerCase();
        database = switch (type) {
            case "mysql", "mariadb" -> new MySQLDatabase(plugin);
            case "mongodb", "mongo" -> new MongoDatabase(plugin);
            default                 -> new H2Database(plugin);
        };
        try {
            database.initialize();
            plugin.getLogger().info("[ZiTopup] Database initialized: " + type.toUpperCase());
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] Database initialization failed: " + e.getMessage());
            // Fall back to H2 if configured DB is unavailable
            if (!(database instanceof H2Database)) {
                plugin.getLogger().warning("[ZiTopup] Falling back to H2 database.");
                database = new H2Database(plugin);
                try { database.initialize(); } catch (Exception ex) {
                    plugin.getLogger().severe("[ZiTopup] H2 fallback also failed: " + ex.getMessage());
                }
            }
        }
    }

    public void close() {
        if (database != null) database.close();
    }

    // ---- Delegation ----

    public void saveTransaction(Transaction t) {
        database.saveTransaction(t);
    }

    public Transaction getTransaction(String id) {
        return database.getTransaction(id);
    }

    public void updateTransactionStatus(String id, String status) {
        database.updateTransactionStatus(id, status);
    }

    public List<Transaction> getTransactionsByPlayer(UUID uuid, int limit) {
        return database.getTransactionsByPlayer(uuid, limit);
    }

    public List<Transaction> getPendingTransactions() {
        return database.getPendingTransactions();
    }

    public PlayerTopupData getPlayerData(UUID uuid) {
        return database.getPlayerData(uuid);
    }

    public void savePlayerData(PlayerTopupData d) {
        database.savePlayerData(d);
    }

    public List<PlayerTopupData> getTopPlayers(String period, int limit) {
        return database.getTopPlayers(period, limit);
    }

    public void resetDailyData()   { database.resetDailyData(); }
    public void resetWeeklyData()  { database.resetWeeklyData(); }
    public void resetMonthlyData() { database.resetMonthlyData(); }

    public void clearMilestoneClaims(List<String> milestoneIds) { database.clearMilestoneClaims(milestoneIds); }
    public long getServerMonthlyTotal() { return database.getServerMonthlyTotal(); }

    public void deletePlayerData(UUID uuid) { database.deletePlayerData(uuid); }

    public void deleteAllData() { database.deleteAllData(); }

    // ---- Helper: load or create player data ----
    public PlayerTopupData getOrCreatePlayerData(UUID uuid, String name) {
        PlayerTopupData data = database.getPlayerData(uuid);
        if (data == null) {
            data = new PlayerTopupData(uuid, name);
        }
        return data;
    }
}
