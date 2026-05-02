package com.zitopup.managers;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zitopup.ZiTopup;
import com.zitopup.models.Transaction;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Standardizes bank payment generation and provider callback handling
 * for the ZiTopup payment flow.
 */
public class BankPaymentManager {

    private final ZiTopup plugin;
    private final SecureRandom random = new SecureRandom();
    private final Set<String> processedCassoIds = ConcurrentHashMap.newKeySet();
    private final Set<String> processedSepayIds = ConcurrentHashMap.newKeySet();

    public BankPaymentManager(ZiTopup plugin) {
        this.plugin = plugin;
    }

    public String generateTransferContent() {
        String prefix = plugin.getBankConfig().getString("bank-payment.content-prefix", "DH").toUpperCase(Locale.ROOT);
        int minLen = Math.max(1, plugin.getBankConfig().getInt("bank-payment.content-suffix-min", 4));
        int maxLen = Math.max(minLen, plugin.getBankConfig().getInt("bank-payment.content-suffix-max", 8));

        for (int i = 0; i < 10; i++) {
            int len = minLen == maxLen ? minLen : random.nextInt(maxLen - minLen + 1) + minLen;
            String candidate = prefix + randomDigits(len);
            if (isPaymentContentAvailable(candidate)) {
                return candidate;
            }
        }
        return prefix + System.currentTimeMillis();
    }

    public BankTransferInfo getTransferInfo(String content, double amount) {
        String bankName = plugin.getBankConfig().getString("bank-payment.bank-name", "MBBANK");
        String bankId = plugin.getBankConfig().getString("bank-payment.bank-id", "MB");
        String accountNumber = plugin.getBankConfig().getString("bank-payment.account-number", "");
        String accountName = plugin.getBankConfig().getString("bank-payment.account-name", "SHOP");

        DynamicQrResult dynamicQr = requestVietQrCode(accountNumber, accountName, amount, content);
        String qrUrl = dynamicQr == null ? null : dynamicQr.qrUrl();
        String qrPayload = dynamicQr == null ? null : dynamicQr.qrPayload();

        return new BankTransferInfo(bankName, bankId, accountNumber, accountName, amount, content, qrUrl, qrPayload);
    }

    private DynamicQrResult requestVietQrCode(String accountNumber, String accountName, double amount, String content) {
        String clientId = plugin.getBankConfig().getString("bank-payment.vietqr.api.x-client-id", "").trim();
        String apiKey = plugin.getBankConfig().getString("bank-payment.vietqr.api.x-api-key", "").trim();
        String acqId = plugin.getBankConfig().getString("bank-payment.vietqr.api.acqId", "").trim();
        if (clientId.isBlank() || apiKey.isBlank() || acqId.isBlank()) {
            plugin.getLogger().warning("[ZiTopup] VietQR API config is incomplete. Missing x-client-id, x-api-key, or acqId.");
            return null;
        }

        String endpoint = plugin.getBankConfig().getString("bank-payment.vietqr.api.url", "https://api.vietqr.io/v2/generate").trim();
        String format = plugin.getBankConfig().getString("bank-payment.vietqr.api.format", "text").trim();
        String template = plugin.getBankConfig().getString("bank-payment.vietqr.api.template", "compact2").trim();
        int connectTimeout = plugin.getBankConfig().getInt("bank-payment.vietqr.api.connect-timeout-ms", 5000);
        int readTimeout = plugin.getBankConfig().getInt("bank-payment.vietqr.api.read-timeout-ms", 10000);

        JsonObject requestBody = new JsonObject();
        requestBody.addProperty("accountNo", accountNumber);
        requestBody.addProperty("accountName", accountName);
        try {
            requestBody.addProperty("acqId", Integer.parseInt(acqId));
        } catch (NumberFormatException ignored) {
            requestBody.addProperty("acqId", acqId);
        }
        requestBody.addProperty("amount", Math.round(amount));
        requestBody.addProperty("addInfo", content);
        requestBody.addProperty("format", format);
        requestBody.addProperty("template", template);

        try {
            HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(connectTimeout);
            connection.setReadTimeout(readTimeout);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("x-client-id", clientId);
            connection.setRequestProperty("x-api-key", apiKey);

            byte[] bodyBytes = requestBody.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream outputStream = connection.getOutputStream()) {
                outputStream.write(bodyBytes);
            }

            int status = connection.getResponseCode();
            InputStream responseStream = status >= 200 && status < 300
                    ? connection.getInputStream()
                    : connection.getErrorStream();
            String responseBody = "";
            if (responseStream != null) {
                try (InputStream stream = responseStream) {
                    responseBody = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                }
            }

            if (status < 200 || status >= 300) {
                plugin.getLogger().warning("[ZiTopup] VietQR API request failed with status " + status + ": " + responseBody);
                return null;
            }

            JsonObject root = JsonParser.parseString(responseBody).getAsJsonObject();
            String code = getString(root, "code");
            if (!"00".equals(code)) {
                plugin.getLogger().warning("[ZiTopup] VietQR API returned code " + code + ": " + getString(root, "desc"));
                return null;
            }

            JsonObject data = root.has("data") && root.get("data").isJsonObject()
                    ? root.getAsJsonObject("data")
                    : null;
            if (data == null) {
                plugin.getLogger().warning("[ZiTopup] VietQR API response does not contain data object.");
                return null;
            }

            String qrPayload = getString(data, "qrCode");
            String qrUrl = getString(data, "qrDataURL", "qrDataUrl");
            if ((qrPayload == null || qrPayload.isBlank()) && (qrUrl == null || qrUrl.isBlank())) {
                plugin.getLogger().warning("[ZiTopup] VietQR API response does not contain qrCode or qrDataURL.");
                return null;
            }

            return new DynamicQrResult(qrPayload, qrUrl);
        } catch (Exception e) {
            plugin.getLogger().warning("[ZiTopup] VietQR API call failed: " + e.getMessage());
            return null;
        }
    }


    public CallbackResult handleCassoWebhook(JsonObject root, String secureToken) {
        String provider = configuredProvider();
        if (!("casso".equals(provider) || "auto".equals(provider))) {
            return CallbackResult.error("Casso is not the active provider");
        }

        String apiKey = plugin.getBankConfig().getString("bank-payment.casso.api-key", "");
        JsonObject data = root != null && root.has("data") && root.get("data").isJsonObject()
                ? root.getAsJsonObject("data") : null;
        if (data == null) {
            return CallbackResult.error("Invalid webhook payload");
        }

        if (!apiKey.isBlank()) {
            String raw = data.toString();
            String expectedHex = hmacSha256Hex(apiKey, raw);
            String expectedBase64 = Base64.getEncoder().encodeToString(hexToBytes(expectedHex));
            if (!equalsAny(secureToken, expectedHex, expectedBase64)) {
                return CallbackResult.error("Invalid signature");
            }
        }

        if (root.has("error") && root.get("error").getAsInt() != 0) {
            return CallbackResult.error("Invalid webhook payload");
        }

        String gatewayId = getString(data, "id");
        String description = getString(data, "description");
        double amount = getDouble(data, "amount");
        if (gatewayId == null || description == null || amount <= 0) {
            return CallbackResult.error("Missing required fields");
        }
        if (!processedCassoIds.add(gatewayId)) {
            return CallbackResult.error("Duplicate transaction");
        }

        return processTransfer(description, amount, gatewayId, "casso");
    }

    public CallbackResult handleSepayWebhook(JsonObject body, String authHeader) {
        String provider = configuredProvider();
        if (!("sepay".equals(provider) || "auto".equals(provider))) {
            return CallbackResult.error("Sepay is not the active provider");
        }

        // SePay sends: Authorization: Apikey <api_token>
        String token = plugin.getBankConfig().getString("bank-payment.sepay.api-token", "");
        if (!token.isBlank()) {
            String provided = authHeader == null ? ""
                    : authHeader.replaceFirst("(?i)^(Apikey|Bearer)\\s+", "").trim();
            if (!token.equals(provided)) {
                return CallbackResult.error("Invalid Sepay token");
            }
        }

        // SePay only fires when a transaction occurs; no "success" field in request body.
        // Filter by transferType: "in" = money received.
        String transferType = stringOrEmpty(getString(body, "transferType", "transfer_type")).toLowerCase(Locale.ROOT);
        if (!transferType.isBlank() && !"in".equals(transferType)) {
            return CallbackResult.error("Not an incoming transfer");
        }

        // Prefer using SePay's own auto-detected payment code field first.
        String codeField = stringOrEmpty(getString(body, "code"));

        String gatewayId = stringOrEmpty(getString(body, "id", "referenceCode"));
        if (gatewayId.isBlank()) {
            gatewayId = "sepay-" + System.currentTimeMillis();
        }
        // "content" = nội dung chuyển khoản; "description" = toàn bộ SMS
        String description = stringOrEmpty(getString(body, "content", "description"));
        double amount = getDouble(body, "transferAmount", "amount");
        if (amount <= 0) {
            return CallbackResult.error("Missing required fields");
        }
        if (!processedSepayIds.add(gatewayId)) {
            return CallbackResult.error("Duplicate transaction");
        }

        // If SePay already detected the payment code, match directly; otherwise fall back to content/description search.
        if (!codeField.isBlank()) {
            CallbackResult direct = processTransfer(codeField, amount, gatewayId, "sepay");
            if (direct.success()) return direct;
        }
        return processTransfer(description, amount, gatewayId, "sepay");
    }

    private CallbackResult processTransfer(String description, double amount, String gatewayId, String provider) {
        List<Transaction> pending = plugin.getDatabaseManager().getPendingTransactions();
        String upperDesc = description.toUpperCase(Locale.ROOT);
        for (Transaction tx : pending) {
            String paymentContent = tx.getPaymentContent();
            if (paymentContent == null || paymentContent.isBlank()) continue;
            if (!upperDesc.contains(paymentContent.toUpperCase(Locale.ROOT))) continue;
            if (amount + acceptedTolerance() < tx.getPaymentAmount()) continue;

            tx.setExternalId(gatewayId);
            tx.setPaymentMethod("bank-" + provider);
            plugin.getDatabaseManager().saveTransaction(tx);
            return CallbackResult.success(tx, gatewayId, provider);
        }
        return CallbackResult.error("No matching transfer");
    }

    private boolean isPaymentContentAvailable(String candidate) {
        for (Transaction tx : plugin.getDatabaseManager().getPendingTransactions()) {
            if (candidate.equalsIgnoreCase(stringOrEmpty(tx.getPaymentContent()))) {
                return false;
            }
        }
        return true;
    }

    private String randomDigits(int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(random.nextInt(10));
        }
        return sb.toString();
    }

    private double acceptedTolerance() {
        boolean acceptUnderpaid = plugin.getBankConfig().getBoolean("bank-payment.accept-underpaid",
            plugin.getBankConfig().getBoolean("bank-payment.callbacks.accept-underpaid", false));
        if (acceptUnderpaid) {
            return Double.MAX_VALUE / 4;
        }
        return plugin.getBankConfig().getDouble("bank-payment.amount-tolerance",
            plugin.getBankConfig().getDouble("bank-payment.callbacks.amount-tolerance", 1000.0D));
    }

    private String configuredProvider() {
        return plugin.getBankConfig().getString("bank-payment.provider", "sepay").toLowerCase(Locale.ROOT);
    }

    private static boolean equalsAny(String candidate, String... values) {
        if (candidate == null) return false;
        for (String value : values) {
            if (MessageDigest.isEqual(candidate.getBytes(StandardCharsets.UTF_8), value.getBytes(StandardCharsets.UTF_8))) {
                return true;
            }
        }
        return false;
    }

    private static String hmacSha256Hex(String secret, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] out = mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(out.length * 2);
            for (byte b : out) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot verify HMAC", e);
        }
    }

    private static byte[] hexToBytes(String hex) {
        int len = hex.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            out[i / 2] = (byte) Integer.parseInt(hex.substring(i, i + 2), 16);
        }
        return out;
    }

    private static String getString(JsonObject obj, String... keys) {
        if (obj == null) return null;
        for (String key : keys) {
            if (obj.has(key) && !obj.get(key).isJsonNull()) {
                try {
                    return obj.get(key).getAsString();
                } catch (Exception ignored) {
                }
            }
        }
        return null;
    }

    private static double getDouble(JsonObject obj, String... keys) {
        if (obj == null) return 0;
        for (String key : keys) {
            if (obj.has(key) && !obj.get(key).isJsonNull()) {
                try {
                    return obj.get(key).getAsDouble();
                } catch (Exception ignored) {
                    try {
                        return Double.parseDouble(obj.get(key).getAsString().replace(",", ""));
                    } catch (Exception ignoredAgain) {
                    }
                }
            }
        }
        return 0;
    }

    private static String stringOrEmpty(String value) {
        return value == null ? "" : value;
    }

    public record BankTransferInfo(
            String bankName,
            String bankId,
            String accountNumber,
            String accountName,
            double amount,
            String content,
            String qrUrl,
            String qrPayload
    ) {}

            private record DynamicQrResult(String qrPayload, String qrUrl) {}


    public static final class CallbackResult {
        private final boolean success;
        private final String error;
        private final Transaction transaction;
        private final String gatewayTransactionId;
        private final String provider;

        private CallbackResult(boolean success, String error, Transaction transaction, String gatewayTransactionId, String provider) {
            this.success = success;
            this.error = error;
            this.transaction = transaction;
            this.gatewayTransactionId = gatewayTransactionId;
            this.provider = provider;
        }

        public static CallbackResult success(Transaction transaction, String gatewayTransactionId, String provider) {
            return new CallbackResult(true, null, transaction, gatewayTransactionId, provider);
        }

        public static CallbackResult error(String error) {
            return new CallbackResult(false, error, null, null, null);
        }

        public boolean success() { return success; }
        public String error() { return error; }
        public Transaction transaction() { return transaction; }
        public String gatewayTransactionId() { return gatewayTransactionId; }
        public String provider() { return provider; }
    }
}
