package com.zitopup.database;

import com.mongodb.client.*;
import com.mongodb.client.model.*;
import com.zitopup.ZiTopup;
import com.zitopup.models.PlayerTopupData;
import com.zitopup.models.Transaction;
import org.bson.Document;

import java.util.*;
import java.util.logging.Level;

/**
 * MongoDB database backend.
 */
public class MongoDatabase implements Database {

    private final ZiTopup plugin;
    private MongoClient mongoClient;
    private com.mongodb.client.MongoDatabase db;
    private MongoCollection<Document> transactions;
    private MongoCollection<Document> playerData;

    public MongoDatabase(ZiTopup plugin) {
        this.plugin = plugin;
    }

    @Override
    public void initialize() throws Exception {
        String uri      = plugin.getConfig().getString("database.mongodb.uri",      "mongodb://localhost:27017");
        String database = plugin.getConfig().getString("database.mongodb.database", "zitopup");

        // Keep mongodb driver diagnostics at warning/error to avoid noisy startup logs.
        java.util.logging.Logger.getLogger("com.zitopup.libs.mongodb").setLevel(Level.WARNING);

        plugin.getLogger().info("[ZiTopup] Connecting to MongoDB at " + maskMongoUri(uri));
        mongoClient  = MongoClients.create(uri);
        db           = mongoClient.getDatabase(database);
        transactions = db.getCollection("zt_transactions");
        playerData   = db.getCollection("zt_player_data");

        // Create indexes for performance
        transactions.createIndex(Indexes.ascending("player_uuid"));
        transactions.createIndex(Indexes.ascending("status"));
        playerData.createIndex(Indexes.descending("total_topup"));
        playerData.createIndex(Indexes.descending("daily_topup"));
        playerData.createIndex(Indexes.descending("weekly_topup"));
        playerData.createIndex(Indexes.descending("monthly_topup"));
    }

    @Override
    public void close() {
        if (mongoClient != null) mongoClient.close();
    }

    // ------------------------------------------------------------------
    // Transactions
    // ------------------------------------------------------------------
    @Override
    public void saveTransaction(Transaction t) {
        Document doc = new Document("_id", t.getId())
            .append("player_uuid",    t.getPlayerUUID().toString())
            .append("player_name",    t.getPlayerName())
            .append("package_id",     t.getPackageId())
            .append("amount",         t.getAmount())
            .append("bonus_amount",   t.getBonusAmount())
            .append("total_amount",   t.getTotalAmount())
            .append("payment_amount", t.getPaymentAmount())
            .append("payment_method", t.getPaymentMethod())
            .append("payment_content", t.getPaymentContent())
            .append("status",         t.getStatus())
            .append("created_at",     t.getCreatedAt())
            .append("completed_at",   t.getCompletedAt())
            .append("external_id",    t.getExternalId());

        transactions.replaceOne(
            Filters.eq("_id", t.getId()),
            doc,
            new ReplaceOptions().upsert(true)
        );
    }

    @Override
    public Transaction getTransaction(String transactionId) {
        Document doc = transactions.find(Filters.eq("_id", transactionId)).first();
        return doc != null ? docToTransaction(doc) : null;
    }

    @Override
    public void updateTransactionStatus(String transactionId, String status) {
        transactions.updateOne(
            Filters.eq("_id", transactionId),
            Updates.combine(
                Updates.set("status",       status),
                Updates.set("completed_at", System.currentTimeMillis())
            )
        );
    }

    @Override
    public List<Transaction> getTransactionsByPlayer(UUID playerUUID, int limit) {
        List<Transaction> result = new ArrayList<>();
        try (MongoCursor<Document> cursor = transactions
                .find(Filters.eq("player_uuid", playerUUID.toString()))
                .sort(new Document("created_at", -1))
                .limit(limit).iterator()) {
            while (cursor.hasNext()) result.add(docToTransaction(cursor.next()));
        }
        return result;
    }

    @Override
    public List<Transaction> getPendingTransactions() {
        List<Transaction> result = new ArrayList<>();
        try (MongoCursor<Document> cursor = transactions
                .find(Filters.eq("status", "pending"))
                .sort(new Document("created_at", 1)).iterator()) {
            while (cursor.hasNext()) result.add(docToTransaction(cursor.next()));
        }
        return result;
    }

    // ------------------------------------------------------------------
    // Player data
    // ------------------------------------------------------------------
    @Override
    public PlayerTopupData getPlayerData(UUID playerUUID) {
        Document doc = playerData.find(Filters.eq("_id", playerUUID.toString())).first();
        return doc != null ? docToPlayerData(doc) : null;
    }

    @Override
    public void savePlayerData(PlayerTopupData d) {
        Document doc = new Document("_id", d.getPlayerUUID().toString())
            .append("player_name",        d.getPlayerName())
            .append("total_topup",        d.getTotalTopup())
            .append("daily_topup",        d.getDailyTopup())
            .append("weekly_topup",       d.getWeeklyTopup())
            .append("monthly_topup",      d.getMonthlyTopup())
            .append("last_topup",         d.getLastTopup())
            .append("milestones_claimed", d.getMilestonesClaimedJson());

        playerData.replaceOne(
            Filters.eq("_id", d.getPlayerUUID().toString()),
            doc,
            new ReplaceOptions().upsert(true)
        );
    }

    @Override
    public List<PlayerTopupData> getTopPlayers(String period, int limit) {
        String field = switch (period.toLowerCase()) {
            case "daily"   -> "daily_topup";
            case "weekly"  -> "weekly_topup";
            case "monthly" -> "monthly_topup";
            default        -> "total_topup";
        };
        List<PlayerTopupData> result = new ArrayList<>();
        try (MongoCursor<Document> cursor = playerData
                .find(Filters.gt(field, 0L))
                .sort(new Document(field, -1))
                .limit(limit).iterator()) {
            while (cursor.hasNext()) result.add(docToPlayerData(cursor.next()));
        }
        return result;
    }

    @Override
    public void resetDailyData() {
        playerData.updateMany(new Document(), Updates.set("daily_topup", 0L));
    }

    @Override
    public void resetWeeklyData() {
        playerData.updateMany(new Document(), Updates.set("weekly_topup", 0L));
    }

    @Override
    public void resetMonthlyData() {
        playerData.updateMany(new Document(), Updates.set("monthly_topup", 0L));
    }

    @Override
    public void clearMilestoneClaims(List<String> milestoneIds) {
        if (milestoneIds == null || milestoneIds.isEmpty()) return;
        for (Document doc : playerData.find(Filters.and(
                Filters.exists("milestones_claimed"),
                Filters.ne("milestones_claimed", "[]"),
                Filters.ne("milestones_claimed", "")))) {
            String json = doc.getString("milestones_claimed");
            PlayerTopupData tmp = new PlayerTopupData();
            tmp.setMilestonesClaimedJson(json);
            if (tmp.removeMilestoneClaims(milestoneIds)) {
                playerData.updateOne(
                        Filters.eq("_id", doc.getString("_id")),
                        Updates.set("milestones_claimed", tmp.getMilestonesClaimedJson()));
            }
        }
    }

    @Override
    public long getServerMonthlyTotal() {
        long total = 0;
        for (Document doc : playerData.find()) {
            Object val = doc.get("monthly_topup");
            if (val instanceof Number n) total += n.longValue();
        }
        return total;
    }

    @Override
    public void deletePlayerData(UUID playerUUID) {
        String key = playerUUID.toString();
        playerData.deleteOne(Filters.eq("_id", key));
        transactions.deleteMany(Filters.eq("player_uuid", key));
    }

    @Override
    public void deleteAllData() {
        transactions.deleteMany(new Document());
        playerData.deleteMany(new Document());
    }

    // ------------------------------------------------------------------
    // Mappers
    // ------------------------------------------------------------------
    private Transaction docToTransaction(Document d) {
        Transaction t = new Transaction();
        t.setId(d.getString("_id"));
        t.setPlayerUUID(UUID.fromString(d.getString("player_uuid")));
        t.setPlayerName(d.getString("player_name"));
        t.setPackageId(d.getString("package_id"));
        t.setAmount(d.getLong("amount"));
        t.setBonusAmount(d.getLong("bonus_amount"));
        t.setTotalAmount(d.getLong("total_amount"));
        t.setPaymentAmount(d.getDouble("payment_amount"));
        t.setPaymentMethod(d.getString("payment_method"));
        t.setPaymentContent(d.getString("payment_content"));
        t.setStatus(d.getString("status"));
        t.setCreatedAt(d.getLong("created_at"));
        t.setCompletedAt(d.getLong("completed_at"));
        t.setExternalId(d.getString("external_id"));
        return t;
    }

    private PlayerTopupData docToPlayerData(Document d) {
        PlayerTopupData pd = new PlayerTopupData();
        pd.setPlayerUUID(UUID.fromString(d.getString("_id")));
        pd.setPlayerName(d.getString("player_name"));
        pd.setTotalTopup(d.getLong("total_topup"));
        pd.setDailyTopup(d.getLong("daily_topup"));
        pd.setWeeklyTopup(d.getLong("weekly_topup"));
        pd.setMonthlyTopup(d.getLong("monthly_topup"));
        pd.setLastTopup(d.getLong("last_topup"));
        pd.setMilestonesClaimedJson(d.getString("milestones_claimed"));
        return pd;
    }

    private static String maskMongoUri(String uri) {
        if (uri == null) return "";
        int schemeIdx = uri.indexOf("://");
        if (schemeIdx < 0) return uri;
        int atIdx = uri.indexOf('@', schemeIdx + 3);
        if (atIdx < 0) return uri;
        String prefix = uri.substring(0, schemeIdx + 3);
        String rest = uri.substring(atIdx);
        return prefix + "<redacted>" + rest;
    }
}
