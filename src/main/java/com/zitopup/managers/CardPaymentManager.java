package com.zitopup.managers;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zitopup.ZiTopup;
import com.zitopup.models.TopupPackage;
import com.zitopup.models.Transaction;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Handles phone card (thẻ cào) payments via thesieure.com API v2.
 *
 * Flow:
 *   1. Player runs /ex card <denomination> → prompted for telco + serial + code
 *   2. Plugin sends POST to thesieure.com/chargingws/v2
 *   3. Callback from thesieure.com → WebhookHandler → processCardCallback()
 *   4. On success: create Transaction → TopupManager.processTopup()
 */
public class CardPaymentManager {

    private final ZiTopup plugin;

    /** Pending card submissions: request_id → PendingCard */
    private final Map<String, PendingCard> pendingCards = new ConcurrentHashMap<>();

    /** Scheduler that evicts pending cards older than PENDING_TIMEOUT_MS. */
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ZiTopup-CardCleanup");
        t.setDaemon(true);
        return t;
    });

    /** Pending cards older than this will be removed and the player notified. */
    private static final long PENDING_TIMEOUT_MS = 30 * 60 * 1000L; // 30 minutes

    public CardPaymentManager(ZiTopup plugin) {
        this.plugin = plugin;
        // Evict stale pending cards every 5 minutes
        scheduler.scheduleAtFixedRate(this::evictStalePending, 5, 5, TimeUnit.MINUTES);
    }

    /** Remove and notify players for cards that have been pending >30 minutes without a callback. */
    private void evictStalePending() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, PendingCard>> it = pendingCards.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, PendingCard> entry = it.next();
            PendingCard p = entry.getValue();
            if (now - p.createdAt() > PENDING_TIMEOUT_MS) {
                it.remove();
                plugin.getLogger().warning("[ZiTopup] Card pending timed out after 30m: requestId="
                        + p.requestId() + ", player=" + p.playerName());
                notifyPlayer(p.playerUUID(),
                        "&eThẻ của bạn đã gửi nhưng chưa nhận được phản hồi sau 30 phút. "
                        + "Vui lòng liên hệ admin kèm mã yêu cầu: &f" + p.requestId());
            }
        }
    }

    public void shutdown() {
        scheduler.shutdownNow();
    }

    // ------------------------------------------------------------------
    // Configuration helpers
    // ------------------------------------------------------------------

    public boolean isEnabled() {
        return plugin.getConfig().getBoolean("card-payment.enabled", false);
    }

    public String getApiUrl() {
        return plugin.getConfig().getString("card-payment.api-url", "https://thesieure.com/chargingws/v2");
    }

    public String getPartnerId() {
        return plugin.getConfig().getString("card-payment.partner-id", "");
    }

    public String getPartnerKey() {
        return plugin.getConfig().getString("card-payment.partner-key", "");
    }

    /** Returns list of enabled telco names (e.g. VIETTEL, VINAPHONE). */
    public List<String> getEnabledTelcos() {
        List<String> result = new ArrayList<>();
        var section = plugin.getConfig().getConfigurationSection("card-payment.telcos");
        if (section == null) return result;
        for (String key : section.getKeys(false)) {
            if (section.getBoolean(key, false)) {
                result.add(key.toUpperCase(Locale.ROOT));
            }
        }
        return result;
    }

    /** Returns configured denominations list. */
    public List<Long> getDenominations() {
        return plugin.getConfig().getLongList("card-payment.denominations");
    }

    // ------------------------------------------------------------------
    // Submit card to thesieure.com
    // ------------------------------------------------------------------

    /**
     * Submit a phone card to thesieure.com for processing.
     *
     * @param playerUUID player UUID
     * @param playerName player name
     * @param telco      telco code (VIETTEL, VINAPHONE, etc.)
     * @param code       card code (mã nạp)
     * @param serial     card serial
     * @param amount     declared denomination
     * @param packageId  matching card package ID from coin.yml
     * @return CardSubmitResult with status info
     */
    public CardSubmitResult submitCard(UUID playerUUID, String playerName,
                                       String telco, String code, String serial,
                                       long amount, String packageId) {
        String partnerId = getPartnerId();
        String partnerKey = getPartnerKey();
        if (partnerId.isBlank() || partnerKey.isBlank()) {
            return new CardSubmitResult(false, "Cấu hình card-payment chưa hoàn tất (partner-id/partner-key).", null);
        }

        String requestId = "card-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String command = "charging";

        // sign = md5(partner_key + code + command + partner_id + request_id + serial + telco)
        String signInput = partnerKey + code + command + partnerId + requestId + serial + telco;
        String sign = md5(signInput);

        // Store pending
        PendingCard pending = new PendingCard(requestId, playerUUID, playerName, packageId, telco, amount, System.currentTimeMillis());
        pendingCards.put(requestId, pending);

        try {
            JsonObject body = new JsonObject();
            body.addProperty("telco", telco);
            body.addProperty("code", code);
            body.addProperty("serial", serial);
            body.addProperty("amount", amount);
            body.addProperty("request_id", requestId);
            body.addProperty("partner_id", partnerId);
            body.addProperty("command", command);
            body.addProperty("sign", sign);

            HttpURLConnection conn = (HttpURLConnection) URI.create(getApiUrl()).toURL().openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Content-Type", "application/json");

            byte[] bodyBytes = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bodyBytes);
            }

            int httpCode = conn.getResponseCode();
            String responseBody;
            try (InputStream is = httpCode >= 400 ? conn.getErrorStream() : conn.getInputStream()) {
                responseBody = is != null ? new String(is.readAllBytes(), StandardCharsets.UTF_8) : "";
            }

            JsonObject resp = JsonParser.parseString(responseBody).getAsJsonObject();
            int status = resp.has("status") ? resp.get("status").getAsInt() : -1;
            String message = resp.has("message") ? resp.get("message").getAsString() : "Unknown";

            if (status == 99) {
                // Card sent, waiting for processing
                plugin.getLogger().info("[ZiTopup] Card submitted: requestId=" + requestId
                        + ", telco=" + telco + ", amount=" + amount + ", player=" + playerName);
                return new CardSubmitResult(true, message, requestId);
            } else if (status == 1) {
                // Immediately successful (rare for v2)
                return new CardSubmitResult(true, message, requestId);
            } else {
                // Error
                pendingCards.remove(requestId);
                plugin.getLogger().warning("[ZiTopup] Card submit failed: status=" + status + ", msg=" + message);
                return new CardSubmitResult(false, message + " (status=" + status + ")", requestId);
            }
        } catch (Exception e) {
            pendingCards.remove(requestId);
            plugin.getLogger().severe("[ZiTopup] Card API error: " + e.getMessage());
            return new CardSubmitResult(false, "Lỗi kết nối API: " + e.getMessage(), requestId);
        }
    }

    // ------------------------------------------------------------------
    // Callback processing (called from WebhookHandler)
    // ------------------------------------------------------------------

    /**
     * Process a callback from thesieure.com.
     *
     * @param json the callback JSON body
     * @return true if processed successfully
     */
    public boolean processCardCallback(JsonObject json) {
        int status = json.has("status") ? json.get("status").getAsInt() : -1;
        String requestId = json.has("request_id") ? json.get("request_id").getAsString() : null;
        // trans_id: TheSieure's internal transaction ID, used for reconciliation
        String transId = json.has("trans_id") ? json.get("trans_id").getAsString() : null;
        String callbackMessage = json.has("message") ? json.get("message").getAsString() : "";
        long declaredValue = json.has("declared_value") ? json.get("declared_value").getAsLong() : 0;
        // value = actual card denomination; amount = merchant credited amount (may be penalised)
        long actualValue = 0;
        if (json.has("value") && !json.get("value").isJsonNull()) {
            try { actualValue = json.get("value").getAsLong(); } catch (Exception ignored) {
                try { actualValue = Long.parseLong(json.get("value").getAsString()); } catch (Exception ignored2) {}
            }
        }
        String callbackSign = json.has("callback_sign") ? json.get("callback_sign").getAsString() : "";
        String code = json.has("code") ? json.get("code").getAsString() : "";
        String serial = json.has("serial") ? json.get("serial").getAsString() : "";

        if (requestId == null) {
            plugin.getLogger().warning("[ZiTopup] Card callback missing request_id");
            return false;
        }

        PendingCard pending = pendingCards.remove(requestId);
        if (pending == null) {
            plugin.getLogger().warning("[ZiTopup] Card callback for unknown/already-processed request_id: " + requestId);
            return false;
        }

        // Verify callback_sign = md5(partner_key + code + serial)
        String expectedSign = md5(getPartnerKey() + code + serial);
        if (!expectedSign.equalsIgnoreCase(callbackSign)) {
            plugin.getLogger().warning("[ZiTopup] Card callback sign mismatch for requestId=" + requestId
                    + " — re-queuing for retry");
            // Restore to pending so a legitimate retry from thesieure can still be handled
            pendingCards.put(requestId, pending);
            return false;
        }

        if (status == 1) {
            // Card correct – award the package
            plugin.getLogger().info("[ZiTopup] Card SUCCESS: requestId=" + requestId
                    + ", transId=" + transId
                    + ", declared=" + declaredValue + ", actual=" + actualValue
                    + ", player=" + pending.playerName);
            processSuccessfulCard(pending, transId);
            return true;
        } else if (status == 2) {
            // Card valid but declared denomination was wrong; award based on actual card value
            plugin.getLogger().warning("[ZiTopup] Card WRONG DENOMINATION: requestId=" + requestId
                    + ", transId=" + transId
                    + ", declared=" + declaredValue + ", actual=" + actualValue
                    + ", player=" + pending.playerName);
            TopupPackage actualPkg = plugin.getCoinManager().getCardPackageByPrice(actualValue);
            if (actualPkg != null) {
                PendingCard adjusted = new PendingCard(pending.requestId, pending.playerUUID,
                        pending.playerName, actualPkg.getId(), pending.telco, actualValue, pending.createdAt);
                processSuccessfulCard(adjusted, transId);
                notifyPlayer(pending.playerUUID, "&eThẻ sai mệnh giá! Khai &c"
                        + declaredValue + "₫ &enhưng thực tế &a" + actualValue
                        + "₫&e. Đã nạp theo mệnh giá thực tế.");
            } else {
                notifyPlayer(pending.playerUUID, "&cThẻ sai mệnh giá (thực tế: &f" + actualValue
                        + "₫&c). Không có gói tương ứng — liên hệ admin kèm mã: &f" + requestId);
            }
            return true;
        } else if (status == 3) {
            // Card invalid or already used – use server message if available
            String reason = callbackMessage.isBlank() ? "Thẻ không hợp lệ hoặc đã được sử dụng." : callbackMessage;
            plugin.getLogger().warning("[ZiTopup] Card INVALID: requestId=" + requestId
                    + ", transId=" + transId + ", reason=" + reason + ", player=" + pending.playerName);
            notifyPlayer(pending.playerUUID, "&c" + reason + " Không trừ tiền.");
            return true;
        } else if (status == 4) {
            // TheSieure system maintenance
            String reason = callbackMessage.isBlank() ? "Hệ thống thẻ cào đang bảo trì." : callbackMessage;
            plugin.getLogger().warning("[ZiTopup] Card MAINTENANCE: requestId=" + requestId
                    + " — " + reason);
            notifyPlayer(pending.playerUUID, "&c" + reason + " Vui lòng thử lại sau.");
            return true;
        }

        plugin.getLogger().warning("[ZiTopup] Card callback unknown status=" + status
                + " for requestId=" + requestId + ", transId=" + transId);
        return false;
    }

    /**
     * Award the card package reward.
     * @param pending the original pending card submission
     * @param transId TheSieure's internal transaction ID (stored as externalId for reconciliation)
     */
    private void processSuccessfulCard(PendingCard pending, String transId) {
        TopupPackage pkg = plugin.getCoinManager().getCardPackage(pending.packageId);
        if (pkg == null) {
            plugin.getLogger().warning("[ZiTopup] Card package '" + pending.packageId + "' not found!");
            return;
        }

        Transaction tx = new Transaction();
        tx.setId(pending.requestId);
        tx.setPlayerUUID(pending.playerUUID);
        tx.setPlayerName(pending.playerName);
        tx.setPackageId(pkg.getId());
        tx.setPaymentAmount(pending.amount);
        tx.setPaymentMethod("card-" + pending.telco.toLowerCase(Locale.ROOT));
        tx.setCreatedAt(pending.createdAt);
        if (transId != null && !transId.isBlank()) {
            tx.setExternalId(transId);
        }

        plugin.getTopupManager().processTopup(tx);
    }

    private void notifyPlayer(UUID uuid, String message) {
        org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
            var player = org.bukkit.Bukkit.getPlayer(uuid);
            if (player != null) {
                player.sendMessage(com.zitopup.utils.MessageUtil.color(
                        plugin.getConfig().getString("prefix", "&8[&6ZiTopup&8] &r") + message));
            }
        });
    }

    /** Check if a request_id has a pending card. */
    public boolean hasPending(UUID playerUUID) {
        return pendingCards.values().stream().anyMatch(p -> p.playerUUID.equals(playerUUID));
    }

    public PendingCard getPendingByPlayer(UUID playerUUID) {
        return pendingCards.values().stream()
                .filter(p -> p.playerUUID.equals(playerUUID))
                .findFirst().orElse(null);
    }

    // ------------------------------------------------------------------
    // Utility
    // ------------------------------------------------------------------

    private String md5(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException("MD5 not available", e);
        }
    }

    // ------------------------------------------------------------------
    // Data classes
    // ------------------------------------------------------------------

    public record PendingCard(
            String requestId,
            UUID playerUUID,
            String playerName,
            String packageId,
            String telco,
            long amount,
            long createdAt
    ) {}

    public record CardSubmitResult(
            boolean success,
            String message,
            String requestId
    ) {}
}
