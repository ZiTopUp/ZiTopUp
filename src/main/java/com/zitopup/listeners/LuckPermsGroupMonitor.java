package com.zitopup.listeners;

import com.zitopup.ZiTopup;
import com.zitopup.managers.RankExpiryManager;
import net.luckperms.api.event.EventBus;
import net.luckperms.api.event.user.UserDataRecalculateEvent;
import net.luckperms.api.model.user.User;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;

/**
 * Monitors LuckPerms group changes and enforces rank expiry policy.
 */
public class LuckPermsGroupMonitor {
    private final ZiTopup plugin;
    private final String trackName;
    private final String defaultGroup;

    public LuckPermsGroupMonitor(ZiTopup plugin) {
        this.plugin = plugin;
        this.trackName = plugin.getConfig().getString("luckperms.track", "rank");
        this.defaultGroup = plugin.getConfig().getString("luckperms.default-group", "default");
    }

    public void register() {
        EventBus bus = plugin.getLuckPermsHook().getLuckPerms().getEventBus();
        bus.subscribe(plugin, UserDataRecalculateEvent.class, this::onUserDataRecalculate);
    }

    private void onUserDataRecalculate(UserDataRecalculateEvent event) {
        User user = event.getUser();
        UUID uuid = user.getUniqueId();
        Player player = Bukkit.getPlayer(uuid);
        if (player != null && player.isOp()) return; // Bypass OP

        List<String> trackGroups = plugin.getLuckPermsHook().getTrackGroups(trackName);
        String currentRank = null;
        int highestIdx = -1;
        for (var node : user.data().toCollection()) {
            if (node instanceof net.luckperms.api.node.types.InheritanceNode in) {
                int idx = trackGroups.indexOf(in.getGroupName().toLowerCase());
                if (idx > highestIdx) {
                    highestIdx = idx;
                    currentRank = in.getGroupName();
                }
            }
        }
        RankExpiryManager.RankExpiry stored = plugin.getRankExpiryManager().getExpiry(uuid);
        String storedRank = stored != null ? stored.rankName() : null;

        // Nếu trackGroups rỗng (track chưa load xong hoặc cấu hình sai), bỏ qua hoàn toàn.
        // Không được xóa expiry khi không xác định được rank thực sự — tránh xóa nhầm
        // expiry vừa được set bởi processRankPackage.
        if (trackGroups.isEmpty()) {
            plugin.getLogger().warning("[LPMonitor] Track '" + trackName
                    + "' không có group nào, bỏ qua kiểm tra cho " + uuid);
            return;
        }

        // Nếu về rank mặc định (player không còn rank nào trong track).
        // Chỉ xóa expiry khi ZiTopup KHÔNG đang xử lý promotion cho player này —
        // để tránh xóa nhầm khi LP fire intermediate event trong lúc promoteInTrack đang chạy.
        if (currentRank == null || currentRank.equalsIgnoreCase(defaultGroup)) {
            if (stored != null && !plugin.getLuckPermsHook().isPromotionPending(uuid)) {
                plugin.getRankExpiryManager().removeExpiry(uuid);
                plugin.getLogger().info("[LPMonitor] " + uuid + " về rank mặc định, đã clear expiry.");
            }
            return;
        }

        // Nếu rank mới khác rank đang lưu (có thể do admin đổi thủ công)
        if (storedRank == null || !currentRank.equalsIgnoreCase(storedRank)) {
            if (!plugin.getLuckPermsHook().isPromotionPending(uuid)) {
                plugin.getLogger().warning("[LPMonitor] " + uuid + " bị đổi rank thủ công từ '"
                        + storedRank + "' sang '" + currentRank
                        + "'. Không tự động gắn hạn - admin cần cấu hình qua ZiTopup.");
            }
        }
    }
}
