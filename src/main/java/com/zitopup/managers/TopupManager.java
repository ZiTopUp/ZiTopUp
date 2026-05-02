package com.zitopup.managers;

import com.zitopup.ZiTopup;
import com.zitopup.models.*;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.text.DecimalFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Core reward processing engine.
 *
 * Rank packages (shop/packages.yml):
 *   1. Resolve package
 *   2. (If paymentMethod="coin") Deduct coin-price from global coin system
 *   3. Promote rank via LuckPerms track
 *   4. Store expiry in RankExpiryManager
 *   5. Run custom commands
 *   6. Update player data in DB + check milestones
 *   7. Discord notification + in-game broadcast
 *   8. Mark transaction completed
 *
 * Legacy coin / fly packages (shop/coin.yml, shop/fly_sell.yml):
 *   Same old flow: award Vault/PlayerPoints/CoinsEngine + fly time.
 */
public class TopupManager {

    private final ZiTopup plugin;
    private final DecimalFormat numFmt;

    /** In-memory map: transactionId → target UUID for fly gift purchases. */
    private final Map<String, UUID> giftFlyRecipients = new ConcurrentHashMap<>();

    /** TX ids currently being processed in-process. Used to defeat double-spend
     *  when two webhooks for the same id race past the DB completed-check. */
    private final Set<String> inflightTxIds = ConcurrentHashMap.newKeySet();

    public TopupManager(ZiTopup plugin) {
        this.plugin = plugin;
        String pattern = plugin.getConfig().getString("format.number-format", "#,###");
        numFmt = new DecimalFormat(pattern);
    }

    /**
     * Register a gift fly recipient so that when the transaction completes,
     * fly time goes to the target instead of the buyer.
     */
    public void setGiftFlyRecipient(String transactionId, UUID targetUUID) {
        giftFlyRecipients.put(transactionId, targetUUID);
    }

    /**
     * Process a top-up transaction. Thread-safe; dispatches main-thread work via scheduler.
     */
    public void processTopup(Transaction transaction) {
        // Atomic in-flight reservation. add() returns false if a concurrent
        // call for the same id is already in progress → reject duplicate to
        // prevent double-spend when two webhooks race past the DB check.
        String txId = transaction.getId();
        if (txId == null || !inflightTxIds.add(txId)) {
            plugin.getLogger().info("[ZiTopup] Transaction " + txId
                    + " already in-flight or null id, skipping duplicate.");
            return;
        }

        // Already processed guard
        Transaction existing = plugin.getDatabaseManager().getTransaction(txId);
        if (existing != null && Transaction.STATUS_COMPLETED.equals(existing.getStatus())) {
            plugin.getLogger().info("[ZiTopup] Transaction " + txId + " already completed, skipping.");
            inflightTxIds.remove(txId);
            return;
        }

        // Resolve package — check rank packages (PackageManager) first so rank-name is set correctly
        TopupPackage pkg = plugin.getPackageManager().getPackage(transaction.getPackageId());
        if (pkg == null) pkg = plugin.getShopManager().getAnyPackage(transaction.getPackageId());
        if (pkg == null) pkg = plugin.getCoinManager().getCoinPackage(transaction.getPackageId());
        if (pkg == null) {
            plugin.getLogger().warning("[ZiTopup] Unknown package '" + transaction.getPackageId()
                    + "' in transaction " + txId);
            plugin.getDatabaseManager().updateTransactionStatus(txId, Transaction.STATUS_FAILED);
            plugin.getQrMapManager().revokeTransactionMap(txId);
            inflightTxIds.remove(txId);
            return;
        }

        transaction.setStatus(Transaction.STATUS_PENDING);
        if (transaction.getCreatedAt() == 0) transaction.setCreatedAt(System.currentTimeMillis());
        plugin.getDatabaseManager().saveTransaction(transaction);

        final Transaction finalTx  = transaction;
        final TopupPackage finalPkg = pkg;
        UUID uuid = transaction.getPlayerUUID();
        OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(uuid);
        Player onlinePlayer = Bukkit.getPlayer(uuid);

        Runnable giveRewards = () -> {
            if (finalPkg.isRankPackage()) {
                processRankPackage(finalTx, finalPkg, uuid, onlinePlayer);
            } else {
                processLegacyPackage(finalTx, finalPkg, uuid, offlinePlayer, onlinePlayer);
            }
        };

        if (Bukkit.isPrimaryThread()) {
            giveRewards.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, giveRewards);
        }
    }

    // ------------------------------------------------------------------
    // Rank package flow (new architecture)
    // ------------------------------------------------------------------

    private void processRankPackage(Transaction tx, TopupPackage pkg, UUID uuid, Player onlinePlayer) {
        // Explicit renewal: caller set paymentMethod to a string containing "renewal"
        boolean isExplicitRenewal = tx.getPaymentMethod() != null
                && tx.getPaymentMethod().contains("renewal");

        // Check ledger: does the player already own this exact rank with remaining time?
        RankExpiryManager.RankExpiry existingExpiry =
                plugin.getRankExpiryManager().getExpiry(uuid);
        boolean alreadyOwnsRank = existingExpiry != null
                && existingExpiry.rankName().equalsIgnoreCase(pkg.getRankName())
                && !existingExpiry.isPermanent();

        // shouldExtend = true means we ADD days to existing time rather than reset.
        // Only applicable when renewable=true.
        boolean shouldExtend = pkg.isRenewable() && (isExplicitRenewal || alreadyOwnsRank);

        plugin.getLogger().info("[ZiTopup] processRankPackage: txId=" + tx.getId()
                + " pkg=" + pkg.getId() + " rank=" + pkg.getRankName()
                + " method=" + tx.getPaymentMethod()
                + " renewable=" + pkg.isRenewable()
                + " explicitRenewal=" + isExplicitRenewal
                + " alreadyOwns=" + alreadyOwnsRank
                + " shouldExtend=" + shouldExtend);

        // Deduct in-game coins if paid with coins.
        if (tx.getPaymentMethod() != null && tx.getPaymentMethod().startsWith("coin")) {
            long coinAmount = isExplicitRenewal
                    ? pkg.getEffectiveRenewalCoinPrice()
                    : pkg.getCoinPrice();
            if (!deductCoins(uuid, onlinePlayer, coinAmount)) {
                failTransaction(tx, uuid, onlinePlayer, buildCoinFailureReason("coin deduction failed", uuid, onlinePlayer));
                return;
            }
        }

        // Record transaction amounts (no currency reward for rank packages)
        tx.setAmount(0);
        tx.setBonusAmount(0);
        tx.setTotalAmount(0);
        tx.setPaymentAmount(isExplicitRenewal
                ? pkg.getEffectiveRenewalBankPrice()
                : (pkg.getBankPrice() > 0 ? pkg.getBankPrice() : pkg.getPrice()));

        // Run custom commands
        runCommands(pkg.getCommands(), tx, pkg);

        String trackName = plugin.getConfig().getString("luckperms.track", "rank");

        if (shouldExtend) {
            // ── EXTENSION PATH: player already owns this rank, add time on top ──────
            int daysToAdd = isExplicitRenewal
                    ? pkg.getEffectiveRenewalDays()
                    : pkg.getRankDurationDays();

            plugin.getLogger().info("[ZiTopup] Extend path: adding " + daysToAdd
                    + " days to '" + pkg.getRankName() + "' for " + uuid);

            // Nếu ledger không có entry (bị xóa nhầm hoặc data bị mất), set fresh thay vì extend
            if (existingExpiry == null || existingExpiry.isPermanent()) {
                long freshExpiry = daysToAdd > 0
                        ? System.currentTimeMillis() + (long) daysToAdd * 86_400_000L
                        : -1L;
                plugin.getRankExpiryManager().setExpiry(uuid, pkg.getRankName(), freshExpiry);
                plugin.getLogger().info("[ZiTopup] Extend fallback (no ledger entry): set fresh expiry "
                        + daysToAdd + " days for " + uuid);
            } else {
                plugin.getRankExpiryManager().extendExpiry(uuid, daysToAdd);
            }

            // Fly bonus chỉ cấp khi gia hạn tường minh
            if (isExplicitRenewal) {
                int flyMins = pkg.getRenewalFlyMinutes();
                if (flyMins > 0 && plugin.getFlyTimeManager() != null) {
                    plugin.getFlyTimeManager().addFlyMinutes(uuid, flyMins, true);
                    plugin.getLogger().info("[ZiTopup] Renewal fly bonus: +" + flyMins + " min for " + uuid);
                }
            }

            Bukkit.getScheduler().runTask(plugin, () -> {
                Player p = Bukkit.getPlayer(uuid);
                if (p != null) notifyRankRenewed(p, pkg);
            });

        } else {
            // ── FRESH GRANT PATH ───────────────────────────────────────────────────
            plugin.getLogger().info("[ZiTopup] Fresh grant path: promoting " + uuid
                    + " to '" + pkg.getRankName() + "' in track '" + trackName + "'"
                    + " | LP available=" + plugin.getLuckPermsHook().isAvailable());

            // renewable=false → không gắn hạn dùng (LP node vĩnh viễn, không có ledger entry)
            long expiresMs = (!pkg.isRenewable() || pkg.getRankDurationDays() <= 0)
                    ? -1L
                    : System.currentTimeMillis() + (long) pkg.getRankDurationDays() * 86_400_000L;

            // Fly bonus cho mua mới
            int flyMinsNew = pkg.getFlyMinutes();
            if (flyMinsNew > 0 && plugin.getFlyTimeManager() != null) {
                plugin.getFlyTimeManager().addFlyMinutes(uuid, flyMinsNew, true);
                plugin.getLogger().info("[ZiTopup] New purchase fly bonus: +" + flyMinsNew + " min for " + uuid);
            }

            if (!pkg.getRankName().isBlank() && plugin.getLuckPermsHook().isAvailable()) {
                plugin.getLuckPermsHook().promoteInTrack(uuid, trackName, pkg.getRankName())
                        .thenRun(() -> Bukkit.getScheduler().runTask(plugin, () -> {
                            // Set expiry sau khi LP hoàn tất (pendingPromotions đã được clear
                            // trong whenComplete của promoteInTrack nên monitor sẽ không can thiệp).
                            // Nếu renewable=false thì expiresMs=-1 (vĩnh viễn) — không ghi ledger.
                            if (pkg.isRenewable()) {
                                plugin.getRankExpiryManager().setExpiry(uuid, pkg.getRankName(), expiresMs);
                            }
                            Player p = Bukkit.getPlayer(uuid);
                            if (p != null) notifyRankGranted(p, pkg);
                        }))
                        .exceptionally(ex -> {
                            if (pkg.isRenewable()) {
                                plugin.getRankExpiryManager().setExpiry(uuid, pkg.getRankName(), expiresMs);
                            }
                            plugin.getLogger().severe("[ZiTopup] LP promoteInTrack FAILED for "
                                    + uuid + ": " + ex.getMessage());
                            return null;
                        });
            } else {
                if (pkg.isRenewable()) {
                    plugin.getRankExpiryManager().setExpiry(uuid, pkg.getRankName(), expiresMs);
                }
                Bukkit.getScheduler().runTask(plugin, () -> {
                    Player p = Bukkit.getPlayer(uuid);
                    if (p != null) notifyRankGranted(p, pkg);
                });
            }
        }

        finalizeTransaction(tx, pkg, uuid, onlinePlayer);
    }

    /** Deduct coins from the globally configured coin system. */
    private boolean deductCoins(UUID uuid, Player onlinePlayer, long amount) {
        if (amount <= 0) return true;
        String system = plugin.getConfig().getString("shop.coin-system", "vault").toLowerCase();
        plugin.debugLog("[TopupManager] deductCoins system=" + system + " uuid=" + uuid
                + " amount=" + amount + " online=" + (onlinePlayer != null));
        OfflinePlayer op = Bukkit.getOfflinePlayer(uuid);
        return switch (system) {
            case "playerpoints" -> {
                if (plugin.getPlayerPointsHook().isAvailable())
                    yield plugin.getPlayerPointsHook().take(uuid, (int) amount);
                yield false;
            }
            case "coinsengine" -> {
                if (plugin.getCoinsEngineHook().isAvailable())
                    yield plugin.getCoinsEngineHook().removeCoins(uuid, onlinePlayer, amount);
                yield false;
            }
            case "excellenteconomy" -> {
                if (plugin.getExcellentEconomyHook() != null && plugin.getExcellentEconomyHook().isAvailable())
                    yield plugin.getExcellentEconomyHook().withdraw(uuid, onlinePlayer, amount);
                yield false;
            }
            default -> { // "vault"
                if (plugin.getVaultHook().isAvailable())
                    yield plugin.getVaultHook().withdraw(op, amount);
                yield false;
            }
        };
    }

    /** Public access for auto-renewal and other internal systems. */
    public boolean deductCoinsPublic(UUID uuid, Player onlinePlayer, long amount) {
        return deductCoins(uuid, onlinePlayer, amount);
    }

    /** Public access for admin/manual grants using configured coin system. */
    public boolean addCoinsPublic(UUID uuid, Player onlinePlayer, long amount) {
        return addCoins(uuid, onlinePlayer, amount);
    }

    // ------------------------------------------------------------------
    // Legacy package flow (coin packages, fly packages)
    // ------------------------------------------------------------------

    private void processLegacyPackage(Transaction tx, TopupPackage pkg, UUID uuid,
                                      OfflinePlayer offlinePlayer, Player onlinePlayer) {
        // Deduct in-game coins if paid with coins (e.g. fly packages)
        if ("coin".equalsIgnoreCase(tx.getPaymentMethod())) {
            if (!deductCoins(uuid, onlinePlayer, pkg.getCoinPrice())) {
                failTransaction(tx, uuid, onlinePlayer, buildCoinFailureReason("coin deduction failed", uuid, onlinePlayer));
                return;
            }
        }

        int promoBonus   = plugin.getPromoManager().getActiveBonusPercent();
        long vaultTotal  = pkg.computeVaultTotal(promoBonus);
        int  ppTotal     = pkg.computePlayerPointsTotal(promoBonus);
        double ceTotal   = pkg.computeCoinsEngineTotal(promoBonus);

        long coinsTotal = vaultTotal > 0 ? vaultTotal : ppTotal > 0 ? ppTotal : (long) ceTotal;
        long baseCoins  = pkg.getVaultAmount() > 0 ? pkg.getVaultAmount()
                        : pkg.getPlayerPointsAmount() > 0 ? pkg.getPlayerPointsAmount()
                        : (long) pkg.getCoinsEngineAmount();
        long bonusCoins = coinsTotal - baseCoins;

        tx.setAmount(baseCoins);
        tx.setBonusAmount(Math.max(0, bonusCoins));
        tx.setTotalAmount(coinsTotal);
        tx.setPaymentAmount(pkg.getPrice());

        boolean isCoinPackage = plugin.getCoinManager().getCoinPackage(pkg.getId()) != null;
        if (isCoinPackage) {
            if (coinsTotal > 0 && !addCoins(uuid, onlinePlayer, coinsTotal)) {
                failTransaction(tx, uuid, onlinePlayer, buildCoinFailureReason("coin reward failed", uuid, onlinePlayer));
                return;
            }
        } else {
            // Vault
            if (vaultTotal > 0 && plugin.getVaultHook().isAvailable()) {
                boolean ok = plugin.getVaultHook().deposit(offlinePlayer, vaultTotal);
                if (!ok) plugin.getLogger().warning("[ZiTopup] Vault deposit failed for " + tx.getPlayerName());
            }
            // PlayerPoints
            if (ppTotal > 0 && plugin.getPlayerPointsHook().isAvailable())
                plugin.getPlayerPointsHook().give(uuid, ppTotal);
            // CoinsEngine (online only)
            if (ceTotal > 0 && plugin.getCoinsEngineHook().isAvailable() && onlinePlayer != null)
                plugin.getCoinsEngineHook().addCoins(onlinePlayer, ceTotal);
        }

        runCommands(pkg.getCommands(), tx, pkg);

        // Legacy LP group (for fly/coin packages that still use luckperms-group)
        String group = pkg.getLuckpermsGroup();
        if (group != null && !group.isBlank() && plugin.getLuckPermsHook().isAvailable()) {
            plugin.getLuckPermsHook()
                    .addGroupWithDuplicateHandling(uuid, group, pkg.getGroupDuration(), pkg.getGroupDuplicateAction())
                    .thenAccept(result -> plugin.getLogger().info("[ZiTopup] LegacyRank '" + group
                            + "' -> " + tx.getPlayerName() + ": " + result));
        }

        // Fly time — check if this is a gift purchase
        if (pkg.getFlyMinutes() > 0 && plugin.getFlyTimeManager() != null) {
            UUID flyTarget = giftFlyRecipients.remove(tx.getId());
            if (flyTarget == null) flyTarget = uuid;
            boolean stack = plugin.getShopManager().isFlyStackOnRepurchase();
            plugin.getFlyTimeManager().addFlyMinutes(flyTarget, pkg.getFlyMinutes(), stack);
            // Notify gift recipient if different from buyer
            if (!flyTarget.equals(uuid)) {
                Player targetPlayer = Bukkit.getPlayer(flyTarget);
                if (targetPlayer != null) {
                    targetPlayer.sendMessage(color(getMessage("fly-gift-received")
                            .replace("{player}", tx.getPlayerName())
                            .replace("{package}", stripColor(pkg.getDisplayName()))
                            .replace("{minutes}", String.valueOf(pkg.getFlyMinutes()))));
                }
            }
        }

        finalizeTransaction(tx, pkg, uuid, onlinePlayer);
    }

    // ------------------------------------------------------------------
    // Shared finalization
    // ------------------------------------------------------------------

    private void finalizeTransaction(Transaction tx, TopupPackage pkg, UUID uuid, Player onlinePlayer) {
        PlayerTopupData data = plugin.getDatabaseManager()
                .getOrCreatePlayerData(uuid, tx.getPlayerName());
        data.setPlayerName(tx.getPlayerName());
        // Only count toward topup milestones when paid with real money (bank/card),
        // not when paid with in-game coins.
        boolean paidWithCoins = tx.getPaymentMethod() != null
                && tx.getPaymentMethod().toLowerCase().startsWith("coin");
        if (!paidWithCoins) {
            data.addTopup((long) tx.getPaymentAmount());
        }
        checkAndAwardMilestones(data, onlinePlayer);
        plugin.getDatabaseManager().savePlayerData(data);

        tx.setStatus(Transaction.STATUS_COMPLETED);
        tx.setCompletedAt(System.currentTimeMillis());
        plugin.getDatabaseManager().saveTransaction(tx);

        plugin.getQrMapManager().revokeTransactionMap(tx.getId());

        // Hide BossBar countdown for this transaction
        if (plugin.getPendingTransactionBossBar() != null) {
            plugin.getPendingTransactionBossBar().hideTransactionBossBar(uuid, tx.getId());
        }

        plugin.getDiscordWebhookManager().sendTopupNotification(tx, pkg);
        broadcastTopup(tx, pkg);

        if (onlinePlayer != null) sendPlayerSuccess(onlinePlayer, tx, pkg);

        // Check server-wide monthly milestones
        if (plugin.getServerMilestoneManager() != null) {
            plugin.getServerMilestoneManager().checkServerMilestones(tx.getPlayerName());
        }

        inflightTxIds.remove(tx.getId());
    }

    // ------------------------------------------------------------------
    // Commands
    // ------------------------------------------------------------------

    private void runCommands(java.util.List<String> cmds, Transaction tx, TopupPackage pkg) {
        // Always derive {player} from the canonical name on the server (or UUID
        // string if unknown) — never trust the attacker-supplied tx.playerName.
        // Without this, a webhook payload with playerName="x parent add admin"
        // would inject extra console-command tokens.
        String safePlayer = safePlayerToken(tx);
        for (String cmd : cmds) {
            String resolved = cmd
                    .replace("{player}",  safePlayer)
                    .replace("{uuid}",    tx.getPlayerUUID().toString())
                    .replace("{package}", pkg.getId())
                    .replace("{rank}",    pkg.getRankName())
                    .replace("{days}",    String.valueOf(pkg.getRankDurationDays()))
                    .replace("{coins}",   String.valueOf(tx.getTotalAmount()))
                    .replace("{amount}",  String.valueOf((long) tx.getPaymentAmount()))
                    .replace("{minutes}", String.valueOf(pkg.getFlyMinutes()));
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), resolved);
        }
    }

    /** Returns a safe `{player}` token: canonical name from UUID if available
     *  and matches Mojang charset; otherwise the UUID string. */
    private String safePlayerToken(Transaction tx) {
        return safePlayerToken(tx.getPlayerUUID(), tx.getPlayerName());
    }

    private String safePlayerToken(UUID uuid, String fallback) {
        if (uuid == null) return "";
        String name = Bukkit.getOfflinePlayer(uuid).getName();
        if (name != null && isValidMojangName(name)) return name;
        if (fallback != null && isValidMojangName(fallback)) return fallback;
        return uuid.toString();
    }

    private static boolean isValidMojangName(String s) {
        if (s == null) return false;
        int len = s.length();
        if (len < 3 || len > 16) return false;
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '_';
            if (!ok) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------
    // Coin balance check (used by commands to verify before purchase)
    // ------------------------------------------------------------------

    public long getPlayerCoinBalance(UUID uuid, Player onlinePlayer) {
        String system = plugin.getConfig().getString("shop.coin-system", "vault").toLowerCase();
        return switch (system) {
            case "playerpoints" -> plugin.getPlayerPointsHook().isAvailable()
                    ? plugin.getPlayerPointsHook().getPoints(uuid) : 0;
            case "coinsengine" -> plugin.getCoinsEngineHook().isAvailable()
                ? (long) plugin.getCoinsEngineHook().getCoins(uuid, onlinePlayer) : 0;
            case "excellenteconomy" -> plugin.getExcellentEconomyHook() != null
                && plugin.getExcellentEconomyHook().isAvailable()
                ? (long) plugin.getExcellentEconomyHook().getBalance(uuid, onlinePlayer) : 0;
            default -> plugin.getVaultHook().isAvailable()
                    ? (long) plugin.getVaultHook().getBalance(Bukkit.getOfflinePlayer(uuid)) : 0;
        };
    }

        private boolean addCoins(UUID uuid, Player onlinePlayer, long amount) {
        if (amount <= 0) return true;
        String system = plugin.getConfig().getString("shop.coin-system", "vault").toLowerCase();
        plugin.debugLog("[TopupManager] addCoins system=" + system + " uuid=" + uuid
                + " amount=" + amount + " online=" + (onlinePlayer != null));
        OfflinePlayer op = Bukkit.getOfflinePlayer(uuid);
        return switch (system) {
            case "playerpoints" -> plugin.getPlayerPointsHook().isAvailable()
                && plugin.getPlayerPointsHook().give(uuid, (int) amount);
            case "coinsengine" -> plugin.getCoinsEngineHook().isAvailable()
                && plugin.getCoinsEngineHook().addCoins(uuid, onlinePlayer, amount);
            case "excellenteconomy" -> plugin.getExcellentEconomyHook() != null
                && plugin.getExcellentEconomyHook().isAvailable()
                && plugin.getExcellentEconomyHook().deposit(uuid, onlinePlayer, amount);
            default -> plugin.getVaultHook().isAvailable()
                && plugin.getVaultHook().deposit(op, amount);
        };
        }

        private void failTransaction(Transaction tx, UUID uuid, Player onlinePlayer, String reason) {
        tx.setStatus(Transaction.STATUS_FAILED);
        tx.setCompletedAt(System.currentTimeMillis());
        plugin.getDatabaseManager().saveTransaction(tx);
        plugin.getQrMapManager().revokeTransactionMap(tx.getId());
        giftFlyRecipients.remove(tx.getId());
        inflightTxIds.remove(tx.getId());
        if (plugin.getPendingTransactionBossBar() != null) {
            plugin.getPendingTransactionBossBar().hideTransactionBossBar(uuid, tx.getId());
        }
        if (onlinePlayer != null) {
            onlinePlayer.sendMessage(color(getMessage("topup-failed")
                    .replace("{player}", tx.getPlayerName())));
        }
        plugin.getLogger().warning("[ZiTopup] Transaction " + tx.getId() + " failed: " + reason);
        }

        private String buildCoinFailureReason(String baseReason, UUID uuid, Player onlinePlayer) {
        String system = plugin.getConfig().getString("shop.coin-system", "vault").toLowerCase();
        long balance = getPlayerCoinBalance(uuid, onlinePlayer);

        return switch (system) {
            case "playerpoints" -> baseReason
                + " | system=playerpoints"
                + " | hookAvailable=" + plugin.getPlayerPointsHook().isAvailable()
                + " | balance=" + balance;
            case "coinsengine" -> baseReason
                + " | system=coinsengine"
                + " | hookAvailable=" + plugin.getCoinsEngineHook().isAvailable()
                + " | online=" + (onlinePlayer != null)
                + " | balance=" + balance;
            case "excellenteconomy" -> baseReason
                + " | system=excellenteconomy"
                + " | hookAvailable=" + (plugin.getExcellentEconomyHook() != null && plugin.getExcellentEconomyHook().isAvailable())
                + " | currency=" + (plugin.getExcellentEconomyHook() != null ? plugin.getExcellentEconomyHook().getCurrencyId() : "unknown")
                + " | canOperateCheck=see EE logs"
                + " | balance=" + balance;
            default -> baseReason
                + " | system=vault"
                + " | hookAvailable=" + plugin.getVaultHook().isAvailable()
                + " | balance=" + balance;
        };
        }

    // ------------------------------------------------------------------
    // Milestone checking
    // ------------------------------------------------------------------

    private void checkAndAwardMilestones(PlayerTopupData data, Player onlinePlayer) {
        List<Milestone> allMilestones = plugin.getRewardManager().getAllMilestones();
        for (Milestone m : allMilestones) {
            String claimKey = m.getId();
            if (data.hasClaimed(claimKey)) continue;

            long progress = switch (m.getType()) {
                case "weekly"  -> data.getWeeklyTopup();
                case "monthly" -> data.getMonthlyTopup();
                default        -> data.getTotalTopup();
            };

            if (progress >= m.getThreshold()) {
                String safePlayer = safePlayerToken(data.getPlayerUUID(), data.getPlayerName());
                for (String cmd : m.getCommands()) {
                    String resolved = cmd
                            .replace("{player}",    safePlayer)
                            .replace("{uuid}",      data.getPlayerUUID().toString())
                            .replace("{milestone}", m.getId())
                            .replace("{threshold}", String.valueOf(m.getThreshold()));
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), resolved);
                }
                // Always track claim; repeatable milestones get cleared on period reset
                data.addMilestoneClaimed(claimKey);
                if (onlinePlayer != null) {
                    onlinePlayer.sendMessage(color(getMessage("milestone-claimed")
                            .replace("{name}", stripColor(m.getDisplayName()))));
                }
                plugin.getLogger().info("[ZiTopup] Milestone '" + m.getId() + "' awarded to " + data.getPlayerName());
            }
        }
    }

    // ------------------------------------------------------------------
    // Broadcast & messages
    // ------------------------------------------------------------------

    private void broadcastTopup(Transaction t, TopupPackage pkg) {
        String notifyPerm = plugin.getConfig().getString("notify-permission", "zitopup.notify");
        String msg = color(getMessage("topup-success-short")
                .replace("{player}",  t.getPlayerName())
                .replace("{package}", stripColor(pkg.getDisplayName()))
                .replace("{coins}",   numFmt.format(t.getTotalAmount())));

        plugin.getServer().getOnlinePlayers().stream()
                .filter(p -> p.hasPermission(notifyPerm))
                .forEach(p -> p.sendMessage(msg));
        plugin.getLogger().info("[ZiTopup] " + stripColor(msg));
    }

    private void sendPlayerSuccess(Player player, Transaction t, TopupPackage pkg) {
        String raw = getMessage("topup-success")
                .replace("{player}",         t.getPlayerName())
                .replace("{package}",        stripColor(pkg.getDisplayName()))
                .replace("{amount}",         numFmt.format(t.getPaymentAmount()))
                .replace("{coins}",          numFmt.format(t.getAmount()))
                .replace("{bonus}",          numFmt.format(t.getBonusAmount()))
                .replace("{transaction_id}", t.getId());
        for (String line : raw.split("\n")) {
            player.sendMessage(color(line));
        }
    }

    private void notifyRankGranted(Player player, TopupPackage pkg) {
        String durationStr = pkg.getRankDurationDays() <= 0
                ? getMessage("rank-permanent-label")
                : pkg.getRankDurationDays() + " " + getMessage("rank-days-unit");
        String msg = getMessage("rank-granted")
                .replace("{group}",    pkg.getRankName())
                .replace("{duration}", durationStr);
        player.sendMessage(color(msg));
    }

    private void notifyRankRenewed(Player player, TopupPackage pkg) {
        int days = pkg.getEffectiveRenewalDays();
        String durationStr = days <= 0
                ? getMessage("rank-permanent-label")
                : days + " " + getMessage("rank-days-unit");
        String msg = getMessage("renewal-success")
                .replace("{group}",    pkg.getRankName())
                .replace("{duration}", durationStr)
                .replace("{package}",  pkg.getDisplayName());
        player.sendMessage(color(msg));
    }

    private String getMessage(String key) {
        return plugin.getMessageUtil().get(key);
    }

    private String color(String s) {
        return com.zitopup.utils.MessageUtil.color(s);
    }

    private String stripColor(String s) {
        if (s == null) return "";
        return s.replaceAll("&[0-9a-fk-orA-FK-OR]", "").replaceAll("§[0-9a-fk-orA-FK-OR]", "");
    }
}
