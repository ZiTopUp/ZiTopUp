package com.zitopup.database;

import com.zitopup.ZiTopup;
import com.zitopup.models.PlayerTopupData;
import com.zitopup.models.Transaction;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Shared SQL implementation for H2 and MySQL / MariaDB.
 * Subclasses only need to supply the HikariDataSource.
 */
public abstract class AbstractSqlDatabase implements Database {

    protected final ZiTopup plugin;
    protected HikariDataSource dataSource;

    protected AbstractSqlDatabase(ZiTopup plugin) {
        this.plugin = plugin;
    }

    /** Subclass creates and configures the HikariCP datasource. */
    protected abstract HikariDataSource createDataSource() throws Exception;

    @Override
    public void initialize() throws Exception {
        dataSource = createDataSource();
        createTables();
    }

    @Override
    public void close() {
        if (dataSource != null && !dataSource.isClosed()) {
            dataSource.close();
        }
    }

    // ------------------------------------------------------------------
    // DDL
    // ------------------------------------------------------------------
    private void createTables() throws SQLException {
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS zt_transactions (
                    id             VARCHAR(64)  NOT NULL PRIMARY KEY,
                    player_uuid    VARCHAR(36)  NOT NULL,
                    player_name    VARCHAR(36)  NOT NULL,
                    package_id     VARCHAR(64),
                    amount         BIGINT       NOT NULL DEFAULT 0,
                    bonus_amount   BIGINT       NOT NULL DEFAULT 0,
                    total_amount   BIGINT       NOT NULL DEFAULT 0,
                    payment_amount DOUBLE       NOT NULL DEFAULT 0,
                    payment_method VARCHAR(32),
                    payment_content VARCHAR(128),
                    status         VARCHAR(16)  NOT NULL DEFAULT 'pending',
                    created_at     BIGINT       NOT NULL DEFAULT 0,
                    completed_at   BIGINT       NOT NULL DEFAULT 0,
                    external_id    VARCHAR(128)
                )
                """);

            safeExec(stmt, "ALTER TABLE zt_transactions ADD COLUMN payment_content VARCHAR(128)");

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS zt_player_data (
                    player_uuid        VARCHAR(36) NOT NULL PRIMARY KEY,
                    player_name        VARCHAR(36) NOT NULL,
                    total_topup        BIGINT      NOT NULL DEFAULT 0,
                    daily_topup        BIGINT      NOT NULL DEFAULT 0,
                    weekly_topup       BIGINT      NOT NULL DEFAULT 0,
                    monthly_topup      BIGINT      NOT NULL DEFAULT 0,
                    last_topup         BIGINT      NOT NULL DEFAULT 0,
                    milestones_claimed TEXT
                )
                """);

            // Indexes (safe to ignore errors if already exist)
            safeExec(stmt, "CREATE INDEX IF NOT EXISTS idx_zt_trans_player ON zt_transactions(player_uuid)");
            safeExec(stmt, "CREATE INDEX IF NOT EXISTS idx_zt_trans_status ON zt_transactions(status)");
            safeExec(stmt, "CREATE INDEX IF NOT EXISTS idx_zt_pd_total    ON zt_player_data(total_topup)");
            safeExec(stmt, "CREATE INDEX IF NOT EXISTS idx_zt_pd_daily    ON zt_player_data(daily_topup)");
            safeExec(stmt, "CREATE INDEX IF NOT EXISTS idx_zt_pd_weekly   ON zt_player_data(weekly_topup)");
            safeExec(stmt, "CREATE INDEX IF NOT EXISTS idx_zt_pd_monthly  ON zt_player_data(monthly_topup)");
        }
    }

    private void safeExec(Statement stmt, String sql) {
        try { stmt.execute(sql); } catch (SQLException ignored) {}
    }

    // ------------------------------------------------------------------
    // Transactions
    // ------------------------------------------------------------------
    @Override
    public void saveTransaction(Transaction t) {
        String sql = """
            INSERT INTO zt_transactions
              (id, player_uuid, player_name, package_id, amount, bonus_amount,
                             total_amount, payment_amount, payment_method, payment_content, status,
                             created_at, completed_at, external_id)
                        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON DUPLICATE KEY UPDATE
                            payment_method = VALUES(payment_method),
                            payment_content = VALUES(payment_content),
              status         = VALUES(status),
              completed_at   = VALUES(completed_at),
              bonus_amount   = VALUES(bonus_amount),
                            total_amount   = VALUES(total_amount),
                            external_id    = VALUES(external_id)
            """;
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1,  t.getId());
            ps.setString(2,  t.getPlayerUUID().toString());
            ps.setString(3,  t.getPlayerName());
            ps.setString(4,  t.getPackageId());
            ps.setLong(5,    t.getAmount());
            ps.setLong(6,    t.getBonusAmount());
            ps.setLong(7,    t.getTotalAmount());
            ps.setDouble(8,  t.getPaymentAmount());
            ps.setString(9,  t.getPaymentMethod());
            ps.setString(10, t.getPaymentContent());
            ps.setString(11, t.getStatus());
            ps.setLong(12,   t.getCreatedAt());
            ps.setLong(13,   t.getCompletedAt());
            ps.setString(14, t.getExternalId());
            ps.executeUpdate();
        } catch (SQLException e) {
            plugin.getLogger().severe("[ZiTopup-DB] saveTransaction failed: " + e.getMessage());
        }
    }

    @Override
    public Transaction getTransaction(String transactionId) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM zt_transactions WHERE id = ?")) {
            ps.setString(1, transactionId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return mapTransaction(rs);
            }
        } catch (SQLException e) {
            plugin.getLogger().severe("[ZiTopup-DB] getTransaction failed: " + e.getMessage());
        }
        return null;
    }

    @Override
    public void updateTransactionStatus(String transactionId, String status) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE zt_transactions SET status = ?, completed_at = ? WHERE id = ?")) {
            ps.setString(1, status);
            ps.setLong(2,   System.currentTimeMillis());
            ps.setString(3, transactionId);
            ps.executeUpdate();
        } catch (SQLException e) {
            plugin.getLogger().severe("[ZiTopup-DB] updateTransactionStatus failed: " + e.getMessage());
        }
    }

    @Override
    public List<Transaction> getTransactionsByPlayer(UUID playerUUID, int limit) {
        List<Transaction> result = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM zt_transactions WHERE player_uuid = ? ORDER BY created_at DESC LIMIT ?")) {
            ps.setString(1, playerUUID.toString());
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) result.add(mapTransaction(rs));
            }
        } catch (SQLException e) {
            plugin.getLogger().severe("[ZiTopup-DB] getTransactionsByPlayer failed: " + e.getMessage());
        }
        return result;
    }

    @Override
    public List<Transaction> getPendingTransactions() {
        List<Transaction> result = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM zt_transactions WHERE status = 'pending' ORDER BY created_at ASC")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) result.add(mapTransaction(rs));
            }
        } catch (SQLException e) {
            plugin.getLogger().severe("[ZiTopup-DB] getPendingTransactions failed: " + e.getMessage());
        }
        return result;
    }

    // ------------------------------------------------------------------
    // Player data
    // ------------------------------------------------------------------
    @Override
    public PlayerTopupData getPlayerData(UUID playerUUID) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM zt_player_data WHERE player_uuid = ?")) {
            ps.setString(1, playerUUID.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return mapPlayerData(rs);
            }
        } catch (SQLException e) {
            plugin.getLogger().severe("[ZiTopup-DB] getPlayerData failed: " + e.getMessage());
        }
        return null;
    }

    @Override
    public void savePlayerData(PlayerTopupData d) {
        String sql = """
            INSERT INTO zt_player_data
              (player_uuid, player_name, total_topup, daily_topup,
               weekly_topup, monthly_topup, last_topup, milestones_claimed)
            VALUES (?,?,?,?,?,?,?,?)
            ON DUPLICATE KEY UPDATE
              player_name        = VALUES(player_name),
              total_topup        = VALUES(total_topup),
              daily_topup        = VALUES(daily_topup),
              weekly_topup       = VALUES(weekly_topup),
              monthly_topup      = VALUES(monthly_topup),
              last_topup         = VALUES(last_topup),
              milestones_claimed = VALUES(milestones_claimed)
            """;
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, d.getPlayerUUID().toString());
            ps.setString(2, d.getPlayerName());
            ps.setLong(3,   d.getTotalTopup());
            ps.setLong(4,   d.getDailyTopup());
            ps.setLong(5,   d.getWeeklyTopup());
            ps.setLong(6,   d.getMonthlyTopup());
            ps.setLong(7,   d.getLastTopup());
            ps.setString(8, d.getMilestonesClaimedJson());
            ps.executeUpdate();
        } catch (SQLException e) {
            plugin.getLogger().severe("[ZiTopup-DB] savePlayerData failed: " + e.getMessage());
        }
    }

    @Override
    public List<PlayerTopupData> getTopPlayers(String period, int limit) {
        String col = switch (period.toLowerCase()) {
            case "daily"   -> "daily_topup";
            case "weekly"  -> "weekly_topup";
            case "monthly" -> "monthly_topup";
            default        -> "total_topup";
        };
        List<PlayerTopupData> result = new ArrayList<>();
        String sql = "SELECT * FROM zt_player_data WHERE " + col +
                     " > 0 ORDER BY " + col + " DESC LIMIT ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) result.add(mapPlayerData(rs));
            }
        } catch (SQLException e) {
            plugin.getLogger().severe("[ZiTopup-DB] getTopPlayers failed: " + e.getMessage());
        }
        return result;
    }

    @Override
    public void resetDailyData() {
        executeUpdate("UPDATE zt_player_data SET daily_topup = 0");
    }

    @Override
    public void resetWeeklyData() {
        // Also clear weekly milestones claimed flags
        executeUpdate("UPDATE zt_player_data SET weekly_topup = 0");
    }

    @Override
    public void resetMonthlyData() {
        executeUpdate("UPDATE zt_player_data SET monthly_topup = 0");
    }

    @Override
    public void clearMilestoneClaims(List<String> milestoneIds) {
        if (milestoneIds == null || milestoneIds.isEmpty()) return;
        String selectSql = "SELECT player_uuid, milestones_claimed FROM zt_player_data "
                + "WHERE milestones_claimed IS NOT NULL AND milestones_claimed != '[]' AND milestones_claimed != ''";
        String updateSql = "UPDATE zt_player_data SET milestones_claimed = ? WHERE player_uuid = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement select = conn.prepareStatement(selectSql);
             ResultSet rs = select.executeQuery()) {
            while (rs.next()) {
                String uuid = rs.getString("player_uuid");
                String json = rs.getString("milestones_claimed");
                PlayerTopupData tmp = new PlayerTopupData();
                tmp.setMilestonesClaimedJson(json);
                if (tmp.removeMilestoneClaims(milestoneIds)) {
                    try (PreparedStatement update = conn.prepareStatement(updateSql)) {
                        update.setString(1, tmp.getMilestonesClaimedJson());
                        update.setString(2, uuid);
                        update.executeUpdate();
                    }
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().severe("[ZiTopup-DB] clearMilestoneClaims failed: " + e.getMessage());
        }
    }

    @Override
    public long getServerMonthlyTotal() {
        String sql = "SELECT COALESCE(SUM(monthly_topup), 0) FROM zt_player_data";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) return rs.getLong(1);
        } catch (SQLException e) {
            plugin.getLogger().severe("[ZiTopup-DB] getServerMonthlyTotal failed: " + e.getMessage());
        }
        return 0;
    }

    @Override
    public void deletePlayerData(UUID playerUUID) {
        try (Connection conn = dataSource.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM zt_player_data WHERE player_uuid = ?")) {
                ps.setString(1, playerUUID.toString());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM zt_transactions WHERE player_uuid = ?")) {
                ps.setString(1, playerUUID.toString());
                ps.executeUpdate();
            }
        } catch (SQLException e) {
            plugin.getLogger().severe("[ZiTopup-DB] deletePlayerData failed: " + e.getMessage());
        }
    }

    @Override
    public void deleteAllData() {
        executeUpdate("DELETE FROM zt_transactions");
        executeUpdate("DELETE FROM zt_player_data");
    }

    private void executeUpdate(String sql) {
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.executeUpdate(sql);
        } catch (SQLException e) {
            plugin.getLogger().severe("[ZiTopup-DB] executeUpdate failed: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Mappers
    // ------------------------------------------------------------------
    private Transaction mapTransaction(ResultSet rs) throws SQLException {
        Transaction t = new Transaction();
        t.setId(rs.getString("id"));
        t.setPlayerUUID(UUID.fromString(rs.getString("player_uuid")));
        t.setPlayerName(rs.getString("player_name"));
        t.setPackageId(rs.getString("package_id"));
        t.setAmount(rs.getLong("amount"));
        t.setBonusAmount(rs.getLong("bonus_amount"));
        t.setTotalAmount(rs.getLong("total_amount"));
        t.setPaymentAmount(rs.getDouble("payment_amount"));
        t.setPaymentMethod(rs.getString("payment_method"));
        t.setPaymentContent(rs.getString("payment_content"));
        t.setStatus(rs.getString("status"));
        t.setCreatedAt(rs.getLong("created_at"));
        t.setCompletedAt(rs.getLong("completed_at"));
        t.setExternalId(rs.getString("external_id"));
        return t;
    }

    private PlayerTopupData mapPlayerData(ResultSet rs) throws SQLException {
        PlayerTopupData d = new PlayerTopupData();
        d.setPlayerUUID(UUID.fromString(rs.getString("player_uuid")));
        d.setPlayerName(rs.getString("player_name"));
        d.setTotalTopup(rs.getLong("total_topup"));
        d.setDailyTopup(rs.getLong("daily_topup"));
        d.setWeeklyTopup(rs.getLong("weekly_topup"));
        d.setMonthlyTopup(rs.getLong("monthly_topup"));
        d.setLastTopup(rs.getLong("last_topup"));
        d.setMilestonesClaimedJson(rs.getString("milestones_claimed"));
        return d;
    }
}
