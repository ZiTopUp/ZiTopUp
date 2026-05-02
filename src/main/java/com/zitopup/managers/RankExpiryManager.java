package com.zitopup.managers;

import com.zitopup.ZiTopup;
import com.zitopup.models.TopupPackage;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.logging.Level;

/**
 * Persists and queries rank expiry data for all ranked players.
 *
 * <p>ZiTopup manages its own expiry ledger (data/rank_expirations.yml) so that:
 * <ul>
 *   <li>LuckPerms nodes can be stored as <em>permanent</em> — no LP auto-removal surprises.</li>
 *   <li>Expiry extension (e.g. server-downtime compensation) is a simple arithmetic operation.</li>
 *   <li>The daily scanner and login check have a single source of truth.</li>
 * </ul>
 *
 * <p>Entry semantics:
 * <ul>
 *   <li>{@code expiresMs <= 0}  → permanent rank (never demoted by expiry logic).</li>
 *   <li>{@code expiresMs > 0}   → timed rank; expired when {@code System.currentTimeMillis() >= expiresMs}.</li>
 * </ul>
 */
public class RankExpiryManager {

    /** Immutable snapshot of one player's stored rank + expiry. */
    public record RankExpiry(String rankName, long expiresMs) {
        /** True when the rank never expires. */
        public boolean isPermanent() { return expiresMs <= 0; }
        /** True when the expiry timestamp has passed (permanent entries are never expired). */
        public boolean isExpired()   { return expiresMs > 0 && System.currentTimeMillis() >= expiresMs; }
        /** Remaining milliseconds, or {@code Long.MAX_VALUE} for permanent entries. */
        public long remainingMs()    { return isPermanent() ? Long.MAX_VALUE : Math.max(0, expiresMs - System.currentTimeMillis()); }
    }

    private final ZiTopup plugin;
    private final File     dataFile;
    private final File     autoRenewFile;
    /** In-memory ledger: UUID → RankExpiry. Modifications must call {@link #save()}. */
    private final Map<UUID, RankExpiry> ledger = new LinkedHashMap<>();
    /** Auto-renew preference per player. True = enabled. */
    private final Map<UUID, Boolean> autoRenew = new LinkedHashMap<>();

    public RankExpiryManager(ZiTopup plugin) {
        this.plugin        = plugin;
        this.dataFile      = new File(plugin.getDataFolder(), "data/rank_expirations.yml");
        this.autoRenewFile = new File(plugin.getDataFolder(), "data/auto_renewal.yml");
    }

    // ------------------------------------------------------------------
    // Persistence
    // ------------------------------------------------------------------

    public void load() {
        ledger.clear();
        if (!dataFile.exists()) {
            // Ensure directory exists for first-time creation
            dataFile.getParentFile().mkdirs();
        } else {
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(dataFile);
            ConfigurationSection sec = cfg.getConfigurationSection("expirations");
            if (sec != null) {
                for (String uuidStr : sec.getKeys(false)) {
                    try {
                        UUID uuid = UUID.fromString(uuidStr);
                        String rank = sec.getString(uuidStr + ".rank", "");
                        long exp    = sec.getLong(uuidStr + ".expires", -1);
                        if (!rank.isBlank()) {
                            ledger.put(uuid, new RankExpiry(rank, exp));
                        }
                    } catch (IllegalArgumentException ignored) {
                        plugin.getLogger().warning("[RankExpiry] Skipping bad UUID key: " + uuidStr);
                    }
                }
            }
        }
        plugin.getLogger().info("[RankExpiry] Loaded " + ledger.size() + " rank expiry entries.");

        // Load auto-renewal preferences
        autoRenew.clear();
        if (autoRenewFile.exists()) {
            YamlConfiguration arCfg = YamlConfiguration.loadConfiguration(autoRenewFile);
            ConfigurationSection arSec = arCfg.getConfigurationSection("auto-renew");
            if (arSec != null) {
                for (String key : arSec.getKeys(false)) {
                    try {
                        autoRenew.put(UUID.fromString(key), arSec.getBoolean(key, false));
                    } catch (IllegalArgumentException ignored) {}
                }
            }
        }
        plugin.getLogger().info("[RankExpiry] Auto-renewal enabled for " +
                autoRenew.values().stream().filter(v -> v).count() + " player(s).");
    }

    public void save() {
        YamlConfiguration cfg = new YamlConfiguration();
        for (Map.Entry<UUID, RankExpiry> e : ledger.entrySet()) {
            String path = "expirations." + e.getKey() + ".";
            cfg.set(path + "rank",    e.getValue().rankName());
            cfg.set(path + "expires", e.getValue().expiresMs());
        }
        try {
            dataFile.getParentFile().mkdirs();
            cfg.save(dataFile);
        } catch (IOException ex) {
            plugin.getLogger().log(Level.SEVERE, "[RankExpiry] Failed to save rank_expirations.yml", ex);
        }
    }

    private void saveAutoRenew() {
        YamlConfiguration cfg = new YamlConfiguration();
        for (Map.Entry<UUID, Boolean> e : autoRenew.entrySet()) {
            cfg.set("auto-renew." + e.getKey(), e.getValue());
        }
        try {
            autoRenewFile.getParentFile().mkdirs();
            cfg.save(autoRenewFile);
        } catch (IOException ex) {
            plugin.getLogger().log(Level.SEVERE, "[RankExpiry] Failed to save auto_renewal.yml", ex);
        }
    }

    // ------------------------------------------------------------------
    // Mutation
    // ------------------------------------------------------------------

    /**
     * Record (or update) the active rank and expiry for a player.
     *
     * @param uuid     player UUID
     * @param rankName LuckPerms group name  (the rank being granted)
     * @param expiresMs epoch milliseconds; use {@code <=0} for permanent
     */
    public void setExpiry(UUID uuid, String rankName, long expiresMs) {
        ledger.put(uuid, new RankExpiry(rankName, expiresMs));
        save();
    }

    /** Remove the expiry record for a player (e.g. after successful demotion or buyout). */
    public void removeExpiry(UUID uuid) {
        if (ledger.remove(uuid) != null) save();
    }

    // ------------------------------------------------------------------
    // Query
    // ------------------------------------------------------------------

    public RankExpiry getExpiry(UUID uuid) {
        return ledger.get(uuid);
    }

    public boolean hasExpiry(UUID uuid) {
        return ledger.containsKey(uuid);
    }

    public boolean isExpired(UUID uuid) {
        RankExpiry e = ledger.get(uuid);
        return e != null && e.isExpired();
    }

    /** Snapshot of all entries — safe for iteration (returns a copy). */
    public Map<UUID, RankExpiry> getAllExpirations() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(ledger));
    }

    // ------------------------------------------------------------------
    // Auto-renewal preference
    // ------------------------------------------------------------------

    public boolean isAutoRenewEnabled(UUID uuid) {
        return autoRenew.getOrDefault(uuid, false);
    }

    public void setAutoRenew(UUID uuid, boolean enabled) {
        autoRenew.put(uuid, enabled);
        saveAutoRenew();
    }

    public boolean toggleAutoRenew(UUID uuid) {
        boolean newState = !isAutoRenewEnabled(uuid);
        setAutoRenew(uuid, newState);
        return newState;
    }

    // ------------------------------------------------------------------
    // Renewal helpers
    // ------------------------------------------------------------------

    /**
     * Extend the expiry for a player who already has a rank entry.
     *
     * @param uuid  player UUID
     * @param addDays days to add
     */
    public void extendExpiry(UUID uuid, int addDays) {
        RankExpiry current = ledger.get(uuid);
        if (current == null || current.isPermanent()) return;
        long addMs = (long) addDays * 86_400_000L;
        // If already expired, extend from NOW rather than from the old expiry
        long base = current.isExpired() ? System.currentTimeMillis() : current.expiresMs();
        ledger.put(uuid, new RankExpiry(current.rankName(), base + addMs));
        save();
    }

    /**
     * Attempt to auto-renew a player's rank using their coin balance.
     * Called just before demotion when the rank has expired.
     *
     * @return true if renewal succeeded
     */
    public boolean attemptAutoRenewal(UUID uuid) {
        if (!isAutoRenewEnabled(uuid)) return false;

        RankExpiry expiry = getExpiry(uuid);
        if (expiry == null) return false;

        // Find the matching rank package
        TopupPackage pkg = null;
        for (TopupPackage p : plugin.getPackageManager().getEnabledPackages()) {
            if (p.getRankName() != null && p.getRankName().equalsIgnoreCase(expiry.rankName())) {
                pkg = p;
                break;
            }
        }
        if (pkg == null) return false;

        long renewalCost = pkg.getEffectiveRenewalCoinPrice();
        if (renewalCost <= 0) return false;

        // Check balance
        org.bukkit.entity.Player onlinePlayer = Bukkit.getPlayer(uuid);
        long balance = plugin.getTopupManager().getPlayerCoinBalance(uuid, onlinePlayer);
        if (balance < renewalCost) {
            // Not enough coins — notify if online
            if (onlinePlayer != null) {
                String msg = plugin.getMessageUtil().get("renewal-auto-failed")
                        .replace("{rank}", pkg.getDisplayName())
                        .replace("{cost}", String.valueOf(renewalCost))
                        .replace("{balance}", String.valueOf(balance));
                onlinePlayer.sendMessage(com.zitopup.utils.MessageUtil.color(msg));
            }
            return false;
        }

        // Deduct coins (must run on main thread for Vault)
        int renewDays = pkg.getEffectiveRenewalDays();
        int flyMinutes = pkg.getRenewalFlyMinutes();
        final TopupPackage finalPkg = pkg;

        Runnable doRenewal = () -> {
            // Deduct
            plugin.getTopupManager().deductCoinsPublic(uuid, Bukkit.getPlayer(uuid), renewalCost);

            // Extend expiry
            extendExpiry(uuid, renewDays);

            // Grant fly bonus
            if (flyMinutes > 0 && plugin.getFlyTimeManager() != null) {
                plugin.getFlyTimeManager().addFlyMinutes(uuid, flyMinutes);
            }

            org.bukkit.entity.Player p = Bukkit.getPlayer(uuid);
            if (p != null) {
                String msg = plugin.getMessageUtil().get("renewal-auto-success")
                        .replace("{rank}", finalPkg.getDisplayName())
                        .replace("{cost}", String.valueOf(renewalCost))
                        .replace("{days}", String.valueOf(renewDays));
                p.sendMessage(com.zitopup.utils.MessageUtil.color(msg));
            }
            plugin.getLogger().info("[RankExpiry] Auto-renewed rank '" + finalPkg.getRankName()
                    + "' for " + uuid + " (" + renewDays + " days, -" + renewalCost + " coins)");
        };

        if (Bukkit.isPrimaryThread()) {
            doRenewal.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, doRenewal);
        }
        return true;
    }

    // ------------------------------------------------------------------
    // Compensation: /ex denbu <days>
    // ------------------------------------------------------------------

    /**
     * Extend expiry of ALL non-permanent ranked players by {@code days} days.
     * <p>Players with the configured {@code default-group} (i.e. no real rank) are skipped
     * automatically because they have no entry in the ledger.
     *
     * @param days number of days to add (must be > 0)
     * @return number of players whose expiry was extended
     */
    public int compensateDays(int days) {
        if (days <= 0) return 0;
        long addMs = (long) days * 86_400_000L;
        int count = 0;

        for (Map.Entry<UUID, RankExpiry> entry : ledger.entrySet()) {
            RankExpiry old = entry.getValue();
            if (old.isPermanent()) continue; // permanent ranks are unaffected

            long newExpiry = old.expiresMs() + addMs;
            ledger.put(entry.getKey(), new RankExpiry(old.rankName(), newExpiry));
            count++;
        }

        if (count > 0) save();
        return count;
    }

    // ------------------------------------------------------------------
    // Expiry check + demotion (called from PlayerListener and daily task)
    // ------------------------------------------------------------------

    /**
     * Check whether a player's stored rank has expired and, if so, demote them
     * one step down the configured LP track.
     *
     * <p>This method blocks briefly (LP user load is async, but we wrap it here
     * so callers can fire-and-forget from the main thread via a scheduler helper).
     *
     * @param uuid player UUID to check
     */
    public void checkAndDemote(UUID uuid) {
        if (!isExpired(uuid)) return;

        RankExpiry expiry = getExpiry(uuid);
        if (expiry == null) return;

        // Attempt auto-renewal first
        if (attemptAutoRenewal(uuid)) return;

        String trackName  = plugin.getConfig().getString("luckperms.track", "rank");
        String defaultGrp = plugin.getConfig().getString("luckperms.default-group", "default");

        // Pre-compute the expected demoted-to rank BEFORE the LP call.
        // This avoids relying on getCurrentRankInTrack() (which uses the in-memory cache and
        // may return null for offline players whose LP user object was unloaded).
        List<String> trackGroups = plugin.getLuckPermsHook().getTrackGroups(trackName);
        int currentIdx = trackGroups.indexOf(expiry.rankName().toLowerCase());
        String preComputedLowerRank = null;
        if (currentIdx > 0) {
            String lowerGroup = trackGroups.get(currentIdx - 1);
            if (!lowerGroup.equalsIgnoreCase(defaultGrp)) {
                preComputedLowerRank = lowerGroup;
            }
        }
        final String finalLowerRank = preComputedLowerRank;

        plugin.getLogger().info("[RankExpiry] Rank '" + expiry.rankName()
                + "' expired for " + uuid + ". Demoting in track '" + trackName + "'.");

        // Remove ledger entry first (prevents repeat demotions if LP call is slow)
        removeExpiry(uuid);

        // Async LP call: demote one step in track
        if (plugin.getLuckPermsHook().isAvailable()) {
            plugin.getLuckPermsHook().demoteInTrack(uuid, trackName)
                    .thenRun(() -> {
                        // Use pre-computed rank so offline players get an expiry entry too
                        if (finalLowerRank != null) {
                            TopupPackage lowerPkg = null;
                            for (TopupPackage p : plugin.getPackageManager().getEnabledPackages()) {
                                if (p.getRankName() != null
                                        && p.getRankName().equalsIgnoreCase(finalLowerRank)) {
                                    lowerPkg = p;
                                    break;
                                }
                            }
                            if (lowerPkg != null && lowerPkg.getRankDurationDays() > 0) {
                                long newExpiry = System.currentTimeMillis()
                                        + (long) lowerPkg.getRankDurationDays() * 86_400_000L;
                                setExpiry(uuid, finalLowerRank, newExpiry);
                                plugin.getLogger().info("[RankExpiry] Demoted " + uuid
                                        + " to '" + finalLowerRank + "', new expiry in "
                                        + lowerPkg.getRankDurationDays() + " days.");
                            }
                        }

                        // Notify if online
                        org.bukkit.entity.Player p = Bukkit.getPlayer(uuid);
                        if (p != null) {
                            String demotedRank = finalLowerRank != null ? finalLowerRank : defaultGrp;
                            String msg = plugin.getMessageUtil().get("rank-demoted")
                                    .replace("{old_rank}", expiry.rankName())
                                    .replace("{new_rank}", demotedRank);
                            p.sendMessage(com.zitopup.utils.MessageUtil.color(msg));
                        }
                    });
        }
    }

    /**
     * Run expiry check + demotion for ALL tracked players.
     * Called by the daily scheduler task (runs async).
     */
    public void runDailyExpiryCheck() {
        // Snapshot to avoid ConcurrentModificationException from removeExpiry() calls
        List<UUID> toCheck = new ArrayList<>(ledger.keySet());
        int demoted = 0;
        for (UUID uuid : toCheck) {
            if (isExpired(uuid)) {
                checkAndDemote(uuid);
                demoted++;
            }
        }
        plugin.getLogger().info("[RankExpiry] Daily expiry check complete. Demoted: " + demoted
                + " / Checked: " + toCheck.size());
    }
}
