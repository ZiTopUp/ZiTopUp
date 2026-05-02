package com.zitopup.managers;

import com.google.gson.JsonObject;
import com.google.gson.JsonArray;
import com.zitopup.ZiTopup;
import com.zitopup.models.TopupPackage;
import com.zitopup.models.Transaction;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * Sends Discord webhook notifications on successful top-up transactions.
 */
public class DiscordWebhookManager {

    private final ZiTopup plugin;

    public DiscordWebhookManager(ZiTopup plugin) {
        this.plugin = plugin;
    }

    /**
     * Send a top-up success embed to the configured Discord webhook URL.
     * Runs asynchronously to avoid blocking the server thread.
     */
    public void sendTopupNotification(Transaction transaction, TopupPackage pkg) {
        if (!plugin.getConfig().getBoolean("discord.enabled", false)) return;
        String webhookUrl = plugin.getConfig().getString("discord.webhook-url", "");
        if (webhookUrl.isBlank() || webhookUrl.contains("YOUR_ID")) return;

        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                sendEmbed(webhookUrl, transaction, pkg);
            } catch (Exception e) {
                plugin.getLogger().warning("[ZiTopup] Discord webhook error: " + e.getMessage());
            }
        });
    }

    private void sendEmbed(String webhookUrl, Transaction t, TopupPackage pkg) throws Exception {
        String mentionRole = plugin.getConfig().getString("discord.mention-role", "");
        int    color       = plugin.getConfig().getInt("discord.embed-color", 5763719);

        String dateStr = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss")
                .format(new Date(t.getCompletedAt() > 0 ? t.getCompletedAt() : System.currentTimeMillis()));

        // Build embed JSON using Gson
        JsonObject embed = new JsonObject();
        embed.addProperty("title", "💰 Nạp Tiền Thành Công");
        embed.addProperty("color", color);
        embed.addProperty("timestamp", new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
                .format(new Date()));

        JsonArray fields = new JsonArray();
        fields.add(field("👤 Người chơi", t.getPlayerName(), true));
        fields.add(field("📦 Gói nạp",
                pkg != null ? stripColor(pkg.getDisplayName()) : t.getPackageId(), true));
        fields.add(field("💵 Số tiền",
                formatAmount(t.getPaymentAmount()) + " ₫", true));
        fields.add(field("🎁 Xu nhận",
                String.valueOf(t.getTotalAmount()), true));
        if (t.getBonusAmount() > 0) {
            fields.add(field("✨ Bonus", "+" + t.getBonusAmount(), true));
        }
        fields.add(field("🏦 Phương thức",
                t.getPaymentMethod() != null ? t.getPaymentMethod() : "N/A", true));
        fields.add(field("🆔 Mã GD", t.getId(), false));
        fields.add(field("🕐 Thời gian", dateStr, false));

        embed.add("fields", fields);

        JsonObject footer = new JsonObject();
        footer.addProperty("text", "ZiTopup • " + plugin.getServer().getName());
        embed.add("footer", footer);

        JsonArray embeds = new JsonArray();
        embeds.add(embed);

        JsonObject payload = new JsonObject();
        if (!mentionRole.isBlank()) {
            payload.addProperty("content", "<@&" + mentionRole + ">");
        }
        payload.add("embeds", embeds);

        String json = payload.toString();

        URL url = URI.create(webhookUrl).toURL();
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("User-Agent", "ZiTopup-MC-Plugin/1.0");
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(5000);

        try (OutputStream os = conn.getOutputStream()) {
            os.write(json.getBytes(StandardCharsets.UTF_8));
        }

        int responseCode = conn.getResponseCode();
        if (responseCode < 200 || responseCode >= 300) {
            plugin.getLogger().warning("[ZiTopup] Discord webhook returned HTTP " + responseCode);
        }
        conn.disconnect();
    }

    private JsonObject field(String name, String value, boolean inline) {
        JsonObject f = new JsonObject();
        f.addProperty("name",   name);
        f.addProperty("value",  value != null && !value.isBlank() ? value : "N/A");
        f.addProperty("inline", inline);
        return f;
    }

    private String formatAmount(double amount) {
        return String.format("%,.0f", amount);
    }

    private String stripColor(String s) {
        return s == null ? "" : s.replaceAll("&[0-9a-fk-orA-FK-OR]", "");
    }
}
