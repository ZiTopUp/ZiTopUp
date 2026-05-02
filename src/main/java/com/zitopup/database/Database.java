package com.zitopup.database;

import com.zitopup.models.PlayerTopupData;
import com.zitopup.models.Transaction;

import java.util.List;
import java.util.UUID;

/**
 * Common interface for all database backends.
 */
public interface Database {

    /** Called once at startup – create tables / indexes. */
    void initialize() throws Exception;

    /** Release all resources. */
    void close();

    // ---- Transactions ----

    void saveTransaction(Transaction transaction);

    Transaction getTransaction(String transactionId);

    void updateTransactionStatus(String transactionId, String status);

    List<Transaction> getTransactionsByPlayer(UUID playerUUID, int limit);

    /** Returns all transactions with status = "pending". */
    List<Transaction> getPendingTransactions();

    // ---- Player data ----

    PlayerTopupData getPlayerData(UUID playerUUID);

    void savePlayerData(PlayerTopupData data);

    // ---- Leaderboards ----
    /** period: "daily" | "weekly" | "monthly" | "alltime" */
    List<PlayerTopupData> getTopPlayers(String period, int limit);

    // ---- Periodic resets ----

    void resetDailyData();

    void resetWeeklyData();

    void resetMonthlyData();

    /** Remove specific milestone IDs from all players' claimed lists. */
    void clearMilestoneClaims(java.util.List<String> milestoneIds);

    /** Sum of monthly_topup across all players. */
    long getServerMonthlyTotal();

    // ---- Admin cleanup ----
    void deletePlayerData(UUID playerUUID);

    void deleteAllData();
}
