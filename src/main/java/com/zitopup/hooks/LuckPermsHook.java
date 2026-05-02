package com.zitopup.hooks;

import com.zitopup.ZiTopup;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.InheritanceNode;
import net.luckperms.api.track.Track;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hook for LuckPerms – assigns players to permission groups.
 */
public class LuckPermsHook {

    private final ZiTopup plugin;
    private LuckPerms luckPerms;
    private boolean available = false;

    /**
     * UUIDs đang trong quá trình ZiTopup thực hiện promoteInTrack.
     * LuckPermsGroupMonitor dùng set này để bỏ qua event trong lúc
     * plugin đang tự thay đổi rank, tránh removeExpiry nhầm.
     */
    private final Set<UUID> pendingPromotions = ConcurrentHashMap.newKeySet();

    /** Trả về true nếu ZiTopup đang xử lý promotion LP cho player này. */
    public boolean isPromotionPending(UUID uuid) {
        return pendingPromotions.contains(uuid);
    }

    public LuckPermsHook(ZiTopup plugin) {
        this.plugin = plugin;
    }

    public boolean setup() {
        if (!plugin.getConfig().getBoolean("luckperms.enabled", true)) return false;
        if (plugin.getServer().getPluginManager().getPlugin("LuckPerms") == null) {
            plugin.getLogger().warning("[ZiTopup] LuckPerms not found – group hook disabled.");
            return false;
        }
        try {
            luckPerms = LuckPermsProvider.get();
            available = true;
            plugin.getLogger().info("[ZiTopup] LuckPerms hooked successfully.");
            return true;
        } catch (Exception e) {
            plugin.getLogger().warning("[ZiTopup] LuckPerms hook failed: " + e.getMessage());
            return false;
        }
    }

    public boolean isAvailable() { return available; }

    /**
     * Add player to a LuckPerms group.
     *
     * @param playerUUID target player UUID
     * @param groupName  group to assign
     * @param days       0 = permanent, >0 = temporary duration in days
     */
    public CompletableFuture<Void> addGroup(UUID playerUUID, String groupName, int days) {
        if (!available || groupName == null || groupName.isBlank()) {
            return CompletableFuture.completedFuture(null);
        }
        String server = plugin.getConfig().getString("luckperms.server", "");
        String world  = plugin.getConfig().getString("luckperms.world", "");
        return luckPerms.getUserManager().modifyUser(playerUUID, user -> {
            InheritanceNode.Builder builder = InheritanceNode.builder(groupName);
            if (days > 0) builder.expiry(Duration.ofDays(days));
            if (!server.isBlank()) builder.withContext("server", server);
            if (!world.isBlank())  builder.withContext("world",  world);
            user.data().add(builder.build());
        });
    }

    /**
     * Remove player from a LuckPerms group.
     */
    public CompletableFuture<Void> removeGroup(UUID playerUUID, String groupName) {
        if (!available || groupName == null || groupName.isBlank()) {
            return CompletableFuture.completedFuture(null);
        }
        return luckPerms.getUserManager().modifyUser(playerUUID, user ->
            user.data().clear(n -> n instanceof InheritanceNode in
                    && in.getGroupName().equalsIgnoreCase(groupName))
        );
    }

    /**
     * Check whether a player is in a given group.
     */
    public boolean isInGroup(UUID playerUUID, String groupName) {
        if (!available) return false;
        User user = luckPerms.getUserManager().getUser(playerUUID);
        if (user == null) return false;
        return user.getInheritedGroups(user.getQueryOptions()).stream()
                   .anyMatch(g -> g.getName().equalsIgnoreCase(groupName));
    }

    /**
     * Add a player to a group with configurable duplicate-rank handling.
     *
     * <p>When the player already has the group, behavior is controlled by {@code action}:
     * <ul>
     *   <li>{@code "skip"}  – do nothing, return {@code "skipped"}</li>
     *   <li>{@code "stack"} – extend a timed node by {@code days} on top of remaining time;
     *       returns {@code "stacked:<totalDays>"}</li>
     *   <li>{@code "reset"} – remove existing node, grant fresh node;
     *       returns {@code "reset"}</li>
     * </ul>
     * If {@code action} is null or blank, the global {@code luckperms.duplicate-action}
     * config value is used (default: {@code "stack"}).
     *
     * @param playerUUID target player
     * @param groupName  group to assign
     * @param days       0 = permanent, >0 = temporary (days)
     * @param action     "skip" | "stack" | "reset" | null (use config default)
     * @return CompletableFuture resolving to "granted" | "skipped" | "stacked:X" | "reset"
     */
    public CompletableFuture<String> addGroupWithDuplicateHandling(
            UUID playerUUID, String groupName, int days, String action) {

        if (!available || groupName == null || groupName.isBlank()) {
            return CompletableFuture.completedFuture("skipped");
        }

        String effectiveAction = (action == null || action.isBlank())
                ? plugin.getConfig().getString("luckperms.duplicate-action", "stack")
                : action;
        String server = plugin.getConfig().getString("luckperms.server", "");
        String world  = plugin.getConfig().getString("luckperms.world",  "");

        return luckPerms.getUserManager().loadUser(playerUUID).thenApplyAsync(user -> {
            if (user == null) return "error";

            // Find existing inheritance node for this group
            InheritanceNode existing = user.data().toCollection().stream()
                    .filter(n -> n instanceof InheritanceNode)
                    .map(n -> (InheritanceNode) n)
                    .filter(n -> n.getGroupName().equalsIgnoreCase(groupName))
                    .findFirst().orElse(null);

            boolean hasGroup    = existing != null;
            boolean isPermanent = hasGroup && !existing.hasExpiry();
            boolean wasReset    = false;

            if (hasGroup) {
                String eff = effectiveAction.toLowerCase();
                if ("skip".equals(eff)) {
                    return "skipped";

                } else if ("stack".equals(eff)) {
                    // Can't stack on a permanent node, and permanent new node has nothing to add
                    if (isPermanent || days <= 0) return "skipped";
                    Instant expiry = existing.hasExpiry() ? existing.getExpiry() : Instant.now();
                    long remainSecs = Math.max(0L, Duration.between(Instant.now(), expiry).toSeconds());
                    long totalSecs  = remainSecs + (long) days * 86400L;
                    long totalDays  = (totalSecs + 86399L) / 86400L; // ceil to days

                    user.data().remove(existing);
                    InheritanceNode.Builder nb = InheritanceNode.builder(groupName)
                            .expiry(Duration.ofSeconds(totalSecs));
                    if (!server.isBlank()) nb.withContext("server", server);
                    if (!world.isBlank())  nb.withContext("world",  world);
                    user.data().add(nb.build());
                    luckPerms.getUserManager().saveUser(user);
                    return "stacked:" + totalDays;

                } else {
                    // "reset" (default for unknown action)
                    if (isPermanent && days <= 0) return "skipped"; // already permanent
                    user.data().remove(existing);
                    wasReset = true;
                }
            }

            // Grant new node
            InheritanceNode.Builder builder = InheritanceNode.builder(groupName);
            if (days > 0) builder.expiry(Duration.ofDays(days));
            if (!server.isBlank()) builder.withContext("server", server);
            if (!world.isBlank())  builder.withContext("world",  world);
            user.data().add(builder.build());
            luckPerms.getUserManager().saveUser(user);
            return wasReset ? "reset" : "granted";
        });
    }

    /**
     * Grant the fly permission (essentials.fly) to a player (permanent).
     * Used by FlyTimeManager when fly time is granted.
     *
     * <p>Uses {@link Node#builder} to create a PermissionNode — NOT an InheritanceNode.
     */
    public void grantFlyPermission(UUID playerUUID) {
        if (!available) return;
        String server = plugin.getConfig().getString("luckperms.server", "");
        String world  = plugin.getConfig().getString("luckperms.world",  "");
        luckPerms.getUserManager().modifyUser(playerUUID, user -> {
            var builder = Node.builder("essentials.fly");
            if (!server.isBlank()) builder.withContext("server", server);
            if (!world.isBlank())  builder.withContext("world",  world);
            user.data().add(builder.build());
            plugin.getLogger().info("[ZiTopup] Granted fly permission to " + playerUUID);
        });
    }

    /**
     * Revoke the fly permission (essentials.fly) from a player.
     * Used by FlyTimeManager when fly time expires.
     */
    public void revokeFlyPermission(UUID playerUUID) {
        if (!available) return;
        luckPerms.getUserManager().modifyUser(playerUUID, user -> {
            user.data().clear(NodeType.PERMISSION.predicate(n -> n.getPermission().equals("essentials.fly")));
            plugin.getLogger().info("[ZiTopup] Revoked fly permission from " + playerUUID);
        });
    }

    public LuckPerms getLuckPerms() { return luckPerms; }

    // ==================================================================
    // Track-based promote / demote (new rank package architecture)
    // ==================================================================

    /**
     * Promote a player to a specific rank within a LuckPerms track.
     *
     * <p>Any group the player currently holds that belongs to {@code trackName} is removed first,
     * then {@code rankName} is added as a <em>permanent</em> node (ZiTopup manages its own expiry
     * via {@link com.zitopup.managers.RankExpiryManager}).
     *
     * @param playerUUID target player
     * @param trackName  LuckPerms track name (as configured in config.yml luckperms.track)
     * @param rankName   target group name (must be a member of the track)
     * @return CompletableFuture that completes when LP has saved the user
     */
    public CompletableFuture<Void> promoteInTrack(UUID playerUUID, String trackName, String rankName) {
        if (!available || rankName == null || rankName.isBlank()) {
            return CompletableFuture.completedFuture(null);
        }
        Track track = luckPerms.getTrackManager().getTrack(trackName);
        if (track == null) {
            plugin.getLogger().warning("[ZiTopup] LuckPerms track '" + trackName + "' not found! "
                    + "Create it with: /lp track " + trackName + " create");
            return CompletableFuture.completedFuture(null);
        }
        List<String> trackGroups = track.getGroups();
        String server = plugin.getConfig().getString("luckperms.server", "");
        String world  = plugin.getConfig().getString("luckperms.world",  "");

        // Đánh dấu đang thực hiện promotion để LuckPermsGroupMonitor bỏ qua event trung gian
        pendingPromotions.add(playerUUID);

        return luckPerms.getUserManager().modifyUser(playerUUID, user -> {
            // Remove all existing groups in this track
            user.data().clear(node ->
                node instanceof InheritanceNode in
                    && trackGroups.contains(in.getGroupName().toLowerCase()));

            // Grant the target rank (permanent — expiry managed by ZiTopup RankExpiryManager)
            InheritanceNode.Builder builder = InheritanceNode.builder(rankName);
            if (!server.isBlank()) builder.withContext("server", server);
            if (!world.isBlank())  builder.withContext("world",  world);
            user.data().add(builder.build());

            plugin.getLogger().info("[ZiTopup] promoteInTrack: " + playerUUID
                    + " → " + rankName + " (track: " + trackName + ")");
        }).whenComplete((v, ex) -> pendingPromotions.remove(playerUUID));
    }

    /**
     * Demote a player one step down the track.
     *
     * <p>Finds the player's current group inside the track, removes it, then grants the
     * group one position below it (permanently).  If the player is already at the first
     * (lowest) group in the track — or has no group in the track — only the existing node
     * is removed and LP's default group automatically applies.
     *
     * @param playerUUID target player
     * @param trackName  LuckPerms track name
     */
    public CompletableFuture<Void> demoteInTrack(UUID playerUUID, String trackName) {
        if (!available) return CompletableFuture.completedFuture(null);
        Track track = luckPerms.getTrackManager().getTrack(trackName);
        if (track == null) {
            plugin.getLogger().warning("[ZiTopup] Track '" + trackName + "' not found during demotion for " + playerUUID);
            return CompletableFuture.completedFuture(null);
        }
        List<String> trackGroups = track.getGroups(); // ordered lowest → highest
        String server = plugin.getConfig().getString("luckperms.server", "");
        String world  = plugin.getConfig().getString("luckperms.world",  "");

        return luckPerms.getUserManager().modifyUser(playerUUID, user -> {
            // Find the highest track group the player currently has
            String currentGroup = null;
            int currentIndex = -1;
            for (Node node : user.data().toCollection()) {
                if (!(node instanceof InheritanceNode in)) continue;
                int idx = trackGroups.indexOf(in.getGroupName().toLowerCase());
                if (idx > currentIndex) {
                    currentIndex = idx;
                    currentGroup = in.getGroupName();
                }
            }

            if (currentGroup == null) {
                plugin.getLogger().info("[ZiTopup] demoteInTrack: " + playerUUID
                        + " has no group in track '" + trackName + "', nothing to demote.");
                return;
            }

            // Remove the current group node
            final String finalCurrentGroup = currentGroup;
            final int finalCurrentIndex = currentIndex;
            user.data().clear(node ->
                node instanceof InheritanceNode in
                    && in.getGroupName().equalsIgnoreCase(finalCurrentGroup));

            // Grant the group one step below (if any)
            int lowerIndex = finalCurrentIndex - 1;
            if (lowerIndex >= 0) {
                String lowerGroup = trackGroups.get(lowerIndex);
                String defaultGroup = plugin.getConfig().getString("luckperms.default-group", "default");
                // Don't explicitly re-grant the default group — LP handles it automatically
                if (!lowerGroup.equalsIgnoreCase(defaultGroup)) {
                    InheritanceNode.Builder builder = InheritanceNode.builder(lowerGroup);
                    if (!server.isBlank()) builder.withContext("server", server);
                    if (!world.isBlank())  builder.withContext("world",  world);
                    user.data().add(builder.build());
                    plugin.getLogger().info("[ZiTopup] demoteInTrack: " + playerUUID
                            + " → " + lowerGroup + " (from " + finalCurrentGroup + ")");
                } else {
                    plugin.getLogger().info("[ZiTopup] demoteInTrack: " + playerUUID
                            + " demoted to default (removed " + finalCurrentGroup + ")");
                }
            } else {
                plugin.getLogger().info("[ZiTopup] demoteInTrack: " + playerUUID
                        + " was at bottom of track, rank removed (falls back to default).");
            }
        });
    }

    /**
     * Returns the ordered list of group names in the given track (lowest → highest),
     * or an empty list if the track doesn't exist or LP is unavailable.
     */
    public List<String> getTrackGroups(String trackName) {
        if (!available) return List.of();
        Track track = luckPerms.getTrackManager().getTrack(trackName);
        return track != null ? track.getGroups() : List.of();
    }

    /**
     * Returns the player's current group name inside the given track,
     * or {@code null} if the player has no group in that track.
     * Uses cached LP user (player must be loaded/online).
     */
    public String getCurrentRankInTrack(UUID playerUUID, String trackName) {
        if (!available) return null;
        Track track = luckPerms.getTrackManager().getTrack(trackName);
        if (track == null) return null;
        User user = luckPerms.getUserManager().getUser(playerUUID);
        if (user == null) return null;

        List<String> groups = track.getGroups();
        String current = null;
        int highestIdx = -1;
        for (Node node : user.data().toCollection()) {
            if (!(node instanceof InheritanceNode in)) continue;
            int idx = groups.indexOf(in.getGroupName().toLowerCase());
            if (idx > highestIdx) {
                highestIdx = idx;
                current = in.getGroupName();
            }
        }
        return current;
    }
}
