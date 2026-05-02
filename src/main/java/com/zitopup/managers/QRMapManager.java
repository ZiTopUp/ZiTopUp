package com.zitopup.managers;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.zitopup.ZiTopup;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.*;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Generates QR codes and renders them onto in-game maps.
 *
 * Flow:
 *  1. Generate 128×128 QR via ZXing
 *  2. Convert BufferedImage pixels to map colour bytes
 *  3. Create a MapView with a custom MapRenderer
 *  4. Give the player a Filled Map with that MapView
 *
 * Pending maps are tracked so we can revoke them when:
 *  - payment completes (success or fail)
 *  - payment times out
 *  - player quits
 */
public class QRMapManager {

    private final ZiTopup plugin;

    /** transactionId → mapViewId */
    private final Map<String, Integer> pendingMaps = new ConcurrentHashMap<>();
    /** transactionId → playerId */
    private final Map<String, UUID> mapOwners = new ConcurrentHashMap<>();

    public QRMapManager(ZiTopup plugin) {
        this.plugin = plugin;
    }

    /**
     * Record that a QR map was given to a player for a pending transaction.
     * Call this immediately after {@link #createQRMap} succeeds.
     */
    public void trackMap(UUID playerId, String transactionId, int mapId) {
        pendingMaps.put(transactionId, mapId);
        mapOwners.put(transactionId, playerId);
    }

    /**
     * Check whether a map-view ID belongs to a tracked QR map.
     */
    public boolean isTrackedMap(int mapId) {
        return pendingMaps.containsValue(mapId);
    }

    /**
     * Remove the QR map associated with a transaction from its owner's inventory.
     * Safe to call from any thread.
     */
    public void revokeTransactionMap(String transactionId) {
        Integer mapId = pendingMaps.remove(transactionId);
        UUID playerId = mapOwners.remove(transactionId);
        if (mapId == null || playerId == null) return;
        removeMapFromInventory(playerId, mapId);
    }

    /**
     * Remove all pending QR maps for a player (e.g. on quit).
     * Safe to call from any thread.
     */
    public void revokePlayerMaps(UUID playerId) {
        // Collect transactions owned by this player then revoke each
        Set<String> owned = ConcurrentHashMap.newKeySet();
        mapOwners.forEach((txId, owner) -> {
            if (playerId.equals(owner)) owned.add(txId);
        });
        for (String txId : owned) {
            Integer mapId = pendingMaps.remove(txId);
            mapOwners.remove(txId);
            if (mapId != null) removeMapFromInventory(playerId, mapId);
        }
    }

    /** Remove a filled-map item with the given mapViewId from a player's inventory. */
    @SuppressWarnings("deprecation")
    private void removeMapFromInventory(UUID playerId, int mapId) {
        Player player = plugin.getServer().getPlayer(playerId);
        if (player == null || !player.isOnline()) return;
        Runnable task = () -> {
            ItemStack[] contents = player.getInventory().getContents();
            for (int i = 0; i < contents.length; i++) {
                ItemStack item = contents[i];
                if (item == null || item.getType() != Material.FILLED_MAP) continue;
                if (!(item.getItemMeta() instanceof MapMeta meta)) continue;
                MapView view = meta.getMapView();
                if (view != null && view.getId() == mapId) {
                    player.getInventory().setItem(i, null);
                }
            }
            player.updateInventory();
        };
        if (plugin.getServer().isPrimaryThread()) {
            task.run();
        } else {
            plugin.getServer().getScheduler().runTask(plugin, task);
        }
    }

    /**
     * Create a QR-code map item for the given URL/text
     * and give it to an online player.
     *
     * @param player  receiving player
     * @param content text to encode (URL, payment code, etc.)
     * @return mapId of the created map, or -1 on failure
     */
    public int createQRMap(Player player, String content) {
        try {
            BufferedImage qrImage = generateQRImage(content, 128, 128);
            byte[]        colors  = imageToMapColors(qrImage);

            MapView mapView = Bukkit.createMap(player.getWorld());
            mapView.setScale(MapView.Scale.FARTHEST);
            mapView.setTrackingPosition(false);
            mapView.setUnlimitedTracking(false);
            // Remove any default renderer
            mapView.getRenderers().forEach(mapView::removeRenderer);
            mapView.addRenderer(new QRMapRenderer(colors));

            ItemStack mapItem = new ItemStack(Material.FILLED_MAP);
            MapMeta meta = (MapMeta) mapItem.getItemMeta();
            meta.setMapView(mapView);
            meta.setDisplayName("§6QR Code §f- §7" + content);
            mapItem.setItemMeta(meta);

            player.getInventory().addItem(mapItem);

            // Also save the QR as a PNG for reference
            saveQRPng(content, qrImage);

            return mapView.getId();
        } catch (Exception e) {
            plugin.getLogger().severe("[ZiTopup] QR map creation failed: " + e.getMessage());
            return -1;
        }
    }

    /**
     * Generate a QR code image via ZXing.
     */
    public BufferedImage generateQRImage(String content, int width, int height)
            throws WriterException {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.MARGIN, 2);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");

        QRCodeWriter writer = new QRCodeWriter();
        BitMatrix matrix = writer.encode(content, BarcodeFormat.QR_CODE, width, height, hints);

        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                image.setRGB(x, y, matrix.get(x, y) ? Color.BLACK.getRGB() : Color.WHITE.getRGB());
            }
        }
        return image;
    }

    /**
     * Convert BufferedImage to an array of Minecraft map colour bytes (128×128).
     */
    @SuppressWarnings("deprecation")
    private byte[] imageToMapColors(BufferedImage image) {
        // Scale to exactly 128×128 if needed
        if (image.getWidth() != 128 || image.getHeight() != 128) {
            java.awt.Image scaled = image.getScaledInstance(128, 128, java.awt.Image.SCALE_SMOOTH);
            BufferedImage tmp = new BufferedImage(128, 128, BufferedImage.TYPE_INT_RGB);
            tmp.getGraphics().drawImage(scaled, 0, 0, null);
            image = tmp;
        }
        byte[] colors = new byte[128 * 128];
        for (int y = 0; y < 128; y++) {
            for (int x = 0; x < 128; x++) {
                int rgb  = image.getRGB(x, y);
                int r    = (rgb >> 16) & 0xFF;
                int g    = (rgb >>  8) & 0xFF;
                int b    =  rgb        & 0xFF;
                java.awt.Color color = new java.awt.Color(r, g, b);
                colors[y * 128 + x] = MapPalette.matchColor(color);
            }
        }
        return colors;
    }

    private void saveQRPng(String content, BufferedImage image) {
        File dir = new File(plugin.getDataFolder(), "qr-codes");
        dir.mkdirs();
        String safeName = content.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (safeName.length() > 60) safeName = safeName.substring(0, 60);
        File out = new File(dir, safeName + ".png");
        try {
            ImageIO.write(image, "PNG", out);
        } catch (IOException ignored) {}
    }

    // ------------------------------------------------------------------
    // Inner renderer
    // ------------------------------------------------------------------
    private static class QRMapRenderer extends MapRenderer {

        private final byte[] colors;

        QRMapRenderer(byte[] colors) {
            super(false); // not context-sensitive
            this.colors = colors;
        }

        @Override
        public void render(MapView view, MapCanvas canvas, Player player) {
            for (int x = 0; x < 128; x++) {
                for (int y = 0; y < 128; y++) {
                    canvas.setPixel(x, y, colors[y * 128 + x]);
                }
            }
        }
    }
}
