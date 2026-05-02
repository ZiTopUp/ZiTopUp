package com.zitopup.api;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonArray;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.zitopup.ZiTopup;
import com.zitopup.managers.FlyTimeManager;
import com.zitopup.managers.RankExpiryManager;
import com.zitopup.models.Transaction;
import com.zitopup.models.TopupPackage;
import com.zitopup.managers.BankPaymentManager;
import com.zitopup.managers.CardPaymentManager;
import com.zitopup.utils.TaskHelper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;

/**
 * Embedded HTTP server that receives payment callbacks.
 *
 * Endpoints:
 *   - Generic webhook: configured by webhook.path
 *   - Discord bot webhook: configured by webhook.discord.path
 *   - Package catalog: configured by webhook.catalog.path
 *   - Sepay callback:  configured by bank-payment.callbacks.sepay-path
 *   - Casso callback:  configured by bank-payment.callbacks.casso-path
 */
public class WebhookHandler {

    private final ZiTopup plugin;
    private HttpServer server;

    public WebhookHandler(ZiTopup plugin) {
        this.plugin = plugin;
    }

    public void start() {
        try {
            String bind = plugin.getConfig().getString("webhook.bind", "");
            int port = plugin.getConfig().getInt("webhook.port", 8085);
            String genericPath = plugin.getConfig().getString("webhook.path", "/topup/webhook");
            String discordPath = plugin.getConfig().getString("webhook.discord.path", "/topup/webhook/discord");
            String catalogPath = plugin.getConfig().getString("webhook.catalog.path", "/topup/catalog");
            String sepayPath = plugin.getBankConfig().getString("bank-payment.callbacks.sepay-path", "/topup/callback/sepay");
            String cassoPath = plugin.getBankConfig().getString("bank-payment.callbacks.casso-path", "/topup/callback/casso");

            InetSocketAddress addr = bind.isBlank()
                    ? new InetSocketAddress(port)
                    : new InetSocketAddress(bind, port);

            server = HttpServer.create(addr, 0);
            server.createContext(genericPath, new GenericWebhookEndpoint());
            server.createContext(discordPath, new DiscordBotWebhookEndpoint());
            server.createContext(catalogPath, new PackageCatalogEndpoint());
            server.createContext(sepayPath, new ProviderCallbackEndpoint("sepay"));
            server.createContext(cassoPath, new ProviderCallbackEndpoint("casso"));

            // Card payment callback (thesieure.com)
            String cardPath = plugin.getConfig().getString("card-payment.callback-path", "/topup/callback/card");
            server.createContext(cardPath, new CardCallbackEndpoint());

            // Admin players endpoint
            server.createContext("/topup/admin/players", new AdminPlayersEndpoint());

            server.createContext("/health", exchange -> {
                byte[] body = "OK".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.setExecutor(Executors.newFixedThreadPool(6));
            server.start();

            plugin.getLogger().info("[ZiTopup] Webhook server started on port " + port);
            plugin.getLogger().info("[ZiTopup] Generic endpoint: " + genericPath);
            plugin.getLogger().info("[ZiTopup] Discord webhook endpoint: " + discordPath);
            plugin.getLogger().info("[ZiTopup] Catalog endpoint: " + catalogPath);
            plugin.getLogger().info("[ZiTopup] Sepay endpoint: " + sepayPath);
            plugin.getLogger().info("[ZiTopup] Casso endpoint: " + cassoPath);
            plugin.getLogger().info("[ZiTopup] Card callback endpoint: " + cardPath);
        } catch (IOException e) {
            plugin.getLogger().severe("[ZiTopup] Failed to start webhook server: " + e.getMessage());
        }
    }

    private final class DiscordBotWebhookEndpoint implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                respond(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                return;
            }

            if (!authorizeSharedKey(exchange)) return;

            JsonObject json = readJsonBody(exchange);
            if (json == null) {
                respond(exchange, 400, "{\"error\":\"Invalid JSON\"}");
                return;
            }

            String transactionId = getStringByPaths(json, "transaction_id", "transactionId", "order_id", "orderId");
            String packageId = getStringByPaths(json, "package_id", "packageId", "plugin_package_id", "pluginPackageId");
            String playerName = getStringByPaths(json, "player_name", "playerName", "ingame_name", "ingameName");
            String playerUuidStr = getStringByPaths(json, "player_uuid", "playerUuid");
            String paymentMethod = getStringByPaths(json, "payment_method", "paymentMethod");
            String externalId = getStringByPaths(json, "external_id", "externalId", "order_id", "orderId");
            double paymentAmount = getDoubleByPaths(json, "payment_amount", "paymentAmount", "amount");

            if (transactionId == null || transactionId.isBlank()) {
                respond(exchange, 400, "{\"error\":\"Missing transaction_id\"}");
                return;
            }
            if (packageId == null || packageId.isBlank()) {
                respond(exchange, 400, "{\"error\":\"Missing package_id\"}");
                return;
            }

            TopupPackage pkg = plugin.getPackageManager().getPackage(packageId);
            if (pkg == null) pkg = plugin.getShopManager().getAnyPackage(packageId);
            if (pkg == null) pkg = plugin.getCoinManager().getCoinPackage(packageId);
            if (pkg == null || !pkg.isEnabled()) {
                respond(exchange, 404, "{\"error\":\"Package not found or disabled\"}");
                return;
            }

            if (playerName != null && !isValidMinecraftName(playerName)) {
                respond(exchange, 400, "{\"error\":\"Invalid player_name\"}");
                return;
            }

            UUID uuid = resolveUUID(playerUuidStr, playerName);
            if (uuid == null) {
                respond(exchange, 404, "{\"error\":\"Player not found\"}");
                return;
            }
            String canonicalName = canonicalNameFor(uuid, playerName);

            Transaction existing = plugin.getDatabaseManager().getTransaction(transactionId);
            if (existing != null && Transaction.STATUS_COMPLETED.equalsIgnoreCase(existing.getStatus())) {
                respond(exchange, 200, "{\"success\":false,\"message\":\"Already processed\"}");
                return;
            }

            Transaction tx = existing != null ? existing : new Transaction();
            tx.setId(transactionId);
            tx.setPlayerUUID(uuid);
            tx.setPlayerName(canonicalName);
            tx.setPackageId(packageId);
            tx.setPaymentAmount(paymentAmount);
            tx.setPaymentMethod(paymentMethod != null ? paymentMethod : "discord-webhook");
            tx.setExternalId(externalId);
            tx.setStatus(Transaction.STATUS_PENDING);
            if (tx.getCreatedAt() == 0) tx.setCreatedAt(System.currentTimeMillis());

            TaskHelper.runAsync(plugin, () -> plugin.getTopupManager().processTopup(tx));
            respond(exchange, 200, "{\"success\":true,\"message\":\"Queued\",\"transaction_id\":\""
                    + escapeJson(tx.getId()) + "\"}");
        }
    }

    private final class PackageCatalogEndpoint implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                respond(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                return;
            }

            // Fail-closed: refuse if no shared secret is configured.
            if (!authorizeSharedKey(exchange)) return;

            List<TopupPackage> rankPkgs = plugin.getPackageManager().getEnabledPackages();
            List<TopupPackage> flyPkgs = plugin.getShopManager().getEnabledFlyPackages();
            List<TopupPackage> coinBankPkgs = plugin.getCoinManager().getEnabledBankPackages();
            List<TopupPackage> coinCardPkgs = plugin.getCoinManager().getEnabledCardPackages();

            StringBuilder sb = new StringBuilder();
            sb.append("{\"success\":true");
            sb.append(",\"rank\":").append(packagesToJson(rankPkgs, "rank"));
            sb.append(",\"fly\":").append(packagesToJson(flyPkgs, "fly"));
            sb.append(",\"coinBank\":").append(packagesToJson(coinBankPkgs, "coin-bank"));
            sb.append(",\"coinCard\":").append(packagesToJson(coinCardPkgs, "coin-card"));
            sb.append("}");

            respond(exchange, 200, sb.toString());
        }

        private String packagesToJson(List<TopupPackage> packages, String type) {
            List<String> items = new ArrayList<>();
            for (TopupPackage pkg : packages) {
                StringBuilder item = new StringBuilder();
                item.append("{");
                item.append("\"id\":\"").append(escapeJson(pkg.getId())).append("\"");
                item.append(",\"type\":\"").append(escapeJson(type)).append("\"");
                item.append(",\"displayName\":\"").append(escapeJson(pkg.getDisplayName())).append("\"");
                item.append(",\"enabled\":").append(pkg.isEnabled());
                // --- Pricing ---
                item.append(",\"bankPrice\":").append(pkg.getBankPrice());
                item.append(",\"coinPrice\":").append(pkg.getCoinPrice());
                item.append(",\"price\":").append(pkg.getPrice());
                // --- Rank fields ---
                item.append(",\"rankName\":\"").append(escapeJson(pkg.getRankName())).append("\"");
                item.append(",\"rankDurationDays\":").append(pkg.getRankDurationDays());
                // --- Renewal fields (rank packages) ---
                item.append(",\"renewalBankPrice\":").append(pkg.getRenewalBankPrice());
                item.append(",\"renewalCoinPrice\":").append(pkg.getRenewalCoinPrice());
                item.append(",\"renewalDurationDays\":").append(pkg.getRenewalDurationDays());
                item.append(",\"renewalFlyMinutes\":").append(pkg.getRenewalFlyMinutes());
                // --- Fly time ---
                item.append(",\"flyMinutes\":").append(pkg.getFlyMinutes());
                // --- Coin reward fields (coin/fly packages) ---
                item.append(",\"vaultAmount\":").append(pkg.getVaultAmount());
                item.append(",\"playerPointsAmount\":").append(pkg.getPlayerPointsAmount());
                item.append(",\"coinsEngineAmount\":").append(pkg.getCoinsEngineAmount());
                item.append(",\"coinsEngineCurrency\":\"").append(escapeJson(pkg.getCoinsEngineCurrency() != null ? pkg.getCoinsEngineCurrency() : "")).append("\"");
                item.append(",\"bonusPercent\":").append(pkg.getBonusPercent());
                // --- Note / description ---
                List<String> note = pkg.getNote();
                item.append(",\"note\":[");
                for (int i = 0; i < note.size(); i++) {
                    if (i > 0) item.append(",");
                    item.append("\"").append(escapeJson(note.get(i))).append("\"");
                }
                item.append("]");
                item.append("}");
                items.add(item.toString());
            }
            return "[" + String.join(",", items) + "]";
        }
    }

    public void stop() {
        if (server != null) {
            server.stop(1);
            plugin.getLogger().info("[ZiTopup] Webhook server stopped.");
        }
    }

    private final class GenericWebhookEndpoint implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                respond(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                return;
            }

            // Fail-closed: refuse if no shared secret is configured, else require matching key.
            if (!authorizeSharedKey(exchange)) return;

            JsonObject json = readJsonBody(exchange);
            if (json == null) {
                respond(exchange, 400, "{\"error\":\"Invalid JSON\"}");
                return;
            }

            String transactionId = getStringByPaths(json, "transaction_id", "transactionId", "data.transaction_id");
            String packageId = getStringByPaths(json, "package_id", "packageId", "data.package_id");
            if (transactionId == null || packageId == null) {
                respond(exchange, 400, "{\"error\":\"Missing required fields: transaction_id, package_id\"}");
                return;
            }

            String playerName = getStringByPaths(json, "player_name", "playerName", "data.player_name");
            String playerUuidStr = getStringByPaths(json, "player_uuid", "playerUuid", "data.player_uuid");
            double paymentAmount = getDoubleByPaths(json, "payment_amount", "amount", "data.amount");
            String paymentMethod = getStringByPaths(json, "payment_method", "method", "data.method");
            String externalId = getStringByPaths(json, "external_id", "externalId", "data.external_id");

            if (playerName != null && !isValidMinecraftName(playerName)) {
                respond(exchange, 400, "{\"error\":\"Invalid player_name\"}");
                return;
            }

            UUID uuid = resolveUUID(playerUuidStr, playerName);
            if (uuid == null) {
                respond(exchange, 404, "{\"error\":\"Player not found\"}");
                return;
            }
            String canonicalName = canonicalNameFor(uuid, playerName);

            Transaction existing = plugin.getDatabaseManager().getTransaction(transactionId);
            if (existing != null && Transaction.STATUS_COMPLETED.equalsIgnoreCase(existing.getStatus())) {
                respond(exchange, 200, "{\"success\":false,\"message\":\"Already processed\"}");
                return;
            }

            Transaction tx = existing != null ? existing : new Transaction();
            tx.setId(transactionId);
            tx.setPlayerUUID(uuid);
            tx.setPlayerName(canonicalName);
            tx.setPackageId(packageId);
            tx.setPaymentAmount(paymentAmount);
            tx.setPaymentMethod(paymentMethod != null ? paymentMethod : "webhook");
            tx.setExternalId(externalId);
            tx.setStatus(Transaction.STATUS_PENDING);
            if (tx.getCreatedAt() == 0) tx.setCreatedAt(System.currentTimeMillis());

            TaskHelper.runAsync(plugin, () -> plugin.getTopupManager().processTopup(tx));
            respond(exchange, 200, "{\"success\":true,\"message\":\"Queued\",\"transaction_id\":\""
                    + escapeJson(tx.getId()) + "\"}");
        }
    }

    private final class ProviderCallbackEndpoint implements HttpHandler {
        private final String provider;

        private ProviderCallbackEndpoint(String provider) {
            this.provider = provider;
        }

        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                respond(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                return;
            }
            // Provider-specific endpoints authenticate via their own mechanism
            // (Sepay: Authorization: Apikey <token>, Casso: secure-token HMAC).
            // There is no shared X-Webhook-Secret layer.

            String selectedProvider = plugin.getBankConfig().getString("bank-payment.provider", "sepay").toLowerCase(Locale.ROOT);
            if (!"auto".equals(selectedProvider) && !provider.equalsIgnoreCase(selectedProvider)) {
                respond(exchange, 409, "{\"error\":\"Provider mismatch with config\"}");
                return;
            }

            JsonObject json = readJsonBody(exchange);
            if (json == null) {
                respond(exchange, 400, "{\"error\":\"Invalid JSON\"}");
                return;
            }

            String status = normalizeLower(getStringByPaths(json,
                    "status", "code", "data.status", "data.code", "error"));
            if (status != null && (status.contains("fail") || status.contains("error") || status.contains("cancel"))) {
                respond(exchange, 200, "{\"success\":false,\"message\":\"Ignored failed callback\"}");
                return;
            }

            BankPaymentManager.CallbackResult result = "casso".equals(provider)
                    ? plugin.getBankPaymentManager().handleCassoWebhook(json,
                        exchange.getRequestHeaders().getFirst(plugin.getBankConfig().getString("bank-payment.casso.signature-header", "secure-token")))
                    : plugin.getBankPaymentManager().handleSepayWebhook(json,
                        exchange.getRequestHeaders().getFirst(plugin.getBankConfig().getString("bank-payment.sepay.auth-header", "Authorization")));

            if (!result.success()) {
                int statusCode = "Duplicate transaction".equals(result.error()) ? 200 : 422;
                respond(exchange, statusCode, "{\"success\":false,\"error\":\"" + escapeJson(result.error()) + "\"}");
                return;
            }

            Transaction tx = result.transaction();
            TaskHelper.runAsync(plugin, () -> plugin.getTopupManager().processTopup(tx));
            respond(exchange, 200, "{\"success\":true,\"provider\":\"" + result.provider() + "\",\"transaction_id\":\"" + tx.getId() + "\",\"gateway_id\":\"" + escapeJson(result.gatewayTransactionId()) + "\"}");
        }
    }

    private final class CardCallbackEndpoint implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                respond(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                return;
            }

            CardPaymentManager cardManager = plugin.getCardPaymentManager();
            if (cardManager == null || !cardManager.isEnabled()) {
                respond(exchange, 503, "{\"error\":\"Card payment not enabled\"}");
                return;
            }

            JsonObject json = readJsonBody(exchange);
            if (json == null) {
                respond(exchange, 400, "{\"error\":\"Invalid JSON\"}");
                return;
            }

            boolean ok = cardManager.processCardCallback(json);
            if (ok) {
                respond(exchange, 200, "{\"success\":true}");
            } else {
                respond(exchange, 422, "{\"success\":false,\"error\":\"Processing failed\"}");
            }
        }
    }

    private JsonObject readJsonBody(HttpExchange exchange) throws IOException {
        try (InputStream is = exchange.getRequestBody()) {
            String body = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            if (body.isBlank()) return null;
            return JsonParser.parseString(body).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }

    private UUID resolveUUID(String playerUuidStr, String playerName) {
        if (playerUuidStr != null && !playerUuidStr.isBlank()) {
            try {
                return UUID.fromString(playerUuidStr);
            } catch (Exception ignored) {
            }
        }
        if (playerName == null || playerName.isBlank()) return null;

        var online = plugin.getServer().getPlayerExact(playerName);
        if (online != null) return online.getUniqueId();

        var offline = plugin.getServer().getOfflinePlayer(playerName);
        return offline.hasPlayedBefore() ? offline.getUniqueId() : null;
    }

    private String getStringByPaths(JsonObject root, String... paths) {
        for (String path : paths) {
            JsonElement e = getElementByPath(root, path);
            if (e != null && !e.isJsonNull()) {
                try {
                    String value = e.getAsString();
                    if (value != null && !value.isBlank()) return value;
                } catch (Exception ignored) {
                }
            }
        }
        return null;
    }

    private double getDoubleByPaths(JsonObject root, String... paths) {
        for (String path : paths) {
            JsonElement e = getElementByPath(root, path);
            if (e != null && !e.isJsonNull()) {
                try {
                    return e.getAsDouble();
                } catch (Exception ignored) {
                    try {
                        String s = e.getAsString().replace(",", "").trim();
                        return Double.parseDouble(s);
                    } catch (Exception ignoredAgain) {
                    }
                }
            }
        }
        return 0;
    }

    private JsonElement getElementByPath(JsonObject root, String path) {
        String[] parts = path.split("\\.");
        JsonElement current = root;
        for (String part : parts) {
            if (current == null || !current.isJsonObject()) return null;
            current = current.getAsJsonObject().get(part);
        }
        return current;
    }

    private String normalizeLower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private String escapeJson(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /**
     * Fail-closed shared-key check used by the generic / catalog / admin endpoints.
     * Reads the top-level webhook.api-key (falling back to webhook.discord.api-key
     * for backward compat with older configs). Returns true if the request is
     * authorised, otherwise writes a 401/503 response and returns false.
     */
    private boolean authorizeSharedKey(HttpExchange exchange) throws IOException {
        String configured = plugin.getConfig().getString("webhook.api-key", "").trim();
        if (configured.isBlank()) {
            configured = plugin.getConfig().getString("webhook.discord.api-key", "").trim();
        }
        if (configured.isBlank()) {
            respond(exchange, 503, "{\"error\":\"Webhook api key is not configured\"}");
            return false;
        }
        String headerName = plugin.getConfig().getString("webhook.auth-header",
                plugin.getConfig().getString("webhook.discord.auth-header", "X-Api-Key"));
        String provided = exchange.getRequestHeaders().getFirst(headerName);
        if (provided == null || !constantTimeEquals(configured, provided.trim())) {
            respond(exchange, 401, "{\"error\":\"Unauthorized\"}");
            return false;
        }
        return true;
    }

    /** Constant-time string compare to avoid timing leaks on the shared secret. */
    private static boolean constantTimeEquals(String a, String b) {
        byte[] ba = a.getBytes(StandardCharsets.UTF_8);
        byte[] bb = b.getBytes(StandardCharsets.UTF_8);
        if (ba.length != bb.length) return false;
        int diff = 0;
        for (int i = 0; i < ba.length; i++) diff |= ba[i] ^ bb[i];
        return diff == 0;
    }

    /** Mojang username rules: 3–16 chars, [A-Za-z0-9_]. Reject anything else. */
    static boolean isValidMinecraftName(String name) {
        if (name == null) return false;
        int len = name.length();
        if (len < 3 || len > 16) return false;
        for (int i = 0; i < len; i++) {
            char c = name.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '_';
            if (!ok) return false;
        }
        return true;
    }

    /**
     * Resolve the canonical, server-known name for a UUID. Falls back to the
     * provided (already-validated) name only if the server has no record.
     * Never trusts an attacker-supplied name without validation.
     */
    private String canonicalNameFor(UUID uuid, String providedName) {
        var op = plugin.getServer().getOfflinePlayer(uuid);
        String canon = op.getName();
        if (canon != null && isValidMinecraftName(canon)) return canon;
        if (providedName != null && isValidMinecraftName(providedName)) return providedName;
        return uuid.toString();
    }

    private void respond(HttpExchange exchange, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    /**
     * GET /topup/admin/players
        * Returns all players with rank and/or fly data.
     * Requires webhook.discord.api-key header (same as Discord webhook endpoint).
     */
    private final class AdminPlayersEndpoint implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                respond(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                return;
            }

            // Fail-closed: refuse if no shared secret is configured.
            if (!authorizeSharedKey(exchange)) return;

            RankExpiryManager rem = plugin.getRankExpiryManager();
            FlyTimeManager ftm = plugin.getFlyTimeManager();
            java.util.Map<UUID, Long> flyMap = ftm != null ? ftm.getAllRemainingSeconds() : java.util.Collections.emptyMap();

            java.util.Map<String, TopupPackage> rankPackageByRank = new java.util.HashMap<>();
            for (TopupPackage p : plugin.getPackageManager().getEnabledPackages()) {
                if (p.getRankName() != null && !p.getRankName().isBlank()) {
                    rankPackageByRank.putIfAbsent(p.getRankName().toLowerCase(Locale.ROOT), p);
                }
            }

            java.util.Set<UUID> allPlayers = new java.util.LinkedHashSet<>();
            if (rem != null) {
                allPlayers.addAll(rem.getAllExpirations().keySet());
            }
            allPlayers.addAll(flyMap.keySet());

            StringBuilder sb = new StringBuilder();
            sb.append("{\"success\":true,\"players\":[");
            boolean first = true;

            for (UUID uuid : allPlayers) {
                RankExpiryManager.RankExpiry expiry = rem != null ? rem.getExpiry(uuid) : null;
                String rankName = expiry != null ? expiry.rankName() : "";
                TopupPackage rankPkg = rankName.isBlank()
                        ? null
                        : rankPackageByRank.get(rankName.toLowerCase(Locale.ROOT));

                // Resolve player name
                org.bukkit.OfflinePlayer op = plugin.getServer().getOfflinePlayer(uuid);
                String name = op.getName() != null ? op.getName() : uuid.toString();

                long rankExpiresMs = expiry != null ? expiry.expiresMs() : -1L;
                long rankRemainingMs = expiry == null ? 0L : (expiry.isPermanent() ? -1L : expiry.remainingMs());
                boolean rankPermanent = expiry != null && expiry.isPermanent();
                boolean rankExpired = expiry != null && expiry.isExpired();
                long flySecs = flyMap.getOrDefault(uuid, 0L);

                if (!first) sb.append(",");
                first = false;

                sb.append("{");
                sb.append("\"uuid\":\"").append(uuid).append("\"");
                sb.append(",\"name\":\"").append(escapeJson(name)).append("\"");
                sb.append(",\"rank\":\"").append(escapeJson(rankName)).append("\"");
                sb.append(",\"rankPackageId\":\"").append(escapeJson(rankPkg != null ? rankPkg.getId() : "")).append("\"");
                sb.append(",\"rankPackageName\":\"").append(escapeJson(rankPkg != null ? rankPkg.getDisplayName() : "")).append("\"");
                sb.append(",\"rankPackageDays\":").append(rankPkg != null ? rankPkg.getRankDurationDays() : 0);
                sb.append(",\"rankExpiresMs\":").append(rankExpiresMs);
                sb.append(",\"rankRemainingMs\":").append(rankRemainingMs);
                sb.append(",\"rankPermanent\":").append(rankPermanent);
                sb.append(",\"rankExpired\":").append(rankExpired);
                sb.append(",\"flyRemainingSeconds\":").append(flySecs);
                sb.append("}");
            }

            sb.append("]}");
            respond(exchange, 200, sb.toString());
        }
    }
}
