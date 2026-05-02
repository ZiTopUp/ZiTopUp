package com.zitopup.commands;

import com.zitopup.ZiTopup;
import com.zitopup.models.Milestone;
import com.zitopup.models.PlayerTopupData;
import com.zitopup.models.TopupPackage;
import com.zitopup.models.Transaction;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;

import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * /topup  –  player-facing command
 *
 * Sub-commands:
 *   /topup [page]          – list packages
 *   /topup info <id>       – show package details
 *   /topup buy <id>        – buy package directly by Vault balance
 *   /topup history [page]  – show personal history
 *   /topup top [daily|weekly|monthly|alltime] – leaderboard
 *   /topup milestone       – show milestone progress
 *   /topup help            – this help
 */
public class TopupCommand implements CommandExecutor, TabCompleter, Listener {

    private static final int PAGE_SIZE = 5;
    private static final int HISTORY_PAGE_SIZE = 10;

    private final ZiTopup plugin;
    private final DecimalFormat numFmt;
    private final DecimalFormat priceFmt;
    private final SimpleDateFormat dateFmt;

    public TopupCommand(ZiTopup plugin) {
        this.plugin   = plugin;
        this.numFmt   = new DecimalFormat(plugin.getConfig().getString("format.number-format", "#,###"));
        this.priceFmt = numFmt;
        this.dateFmt  = new SimpleDateFormat(plugin.getConfig().getString("format.date-format", "dd/MM/yyyy HH:mm"));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission("zitopup.use")) {
            sender.sendMessage(c(msg("no-permission")));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(c(msg("player-only")));
            return true;
        }

        String root = "/ex";

        if (args.length == 0) {
            plugin.getTopupMenuManager().openMainMenu(player);
            return true;
        }
        if (args[0].equalsIgnoreCase("help")) {
            sendHelp(player, root);
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "reload" -> {
                if (!player.hasPermission("zitopup.admin")) {
                    player.sendMessage(c(msg("no-permission")));
                } else {
                    try {
                        plugin.performReload();
                        player.sendMessage(c(msg("reload-success")));
                    } catch (Exception e) {
                        player.sendMessage(c(msg("reload-failed")));
                        plugin.getLogger().severe("[ZiTopup] Reload error: " + e.getMessage());
                    }
                }
            }
            case "info"      -> handleInfo(player, args, root);
            case "rank"      -> handleRank(player, args, root);
            case "fly"       -> handleFly(player, args, root);
            case "bank"      -> handleBank(player, args, root);
            case "card"      -> handleCard(player, args, root);
            case "cancel", "huy" -> handleCancel(player);
            case "history"   -> handleHistory(player, args);
            case "top"       -> handleTop(player, args);
            case "milestone", "ms" -> handleMilestone(player);
            case "list", "danhsach" -> {
                int page = args.length >= 2 ? safeParsePage(args[1]) : 1;
                handleList(player, page, root);
            }
            case "xemgoi", "menu" -> {
                plugin.getTopupMenuManager().openMainMenu(player);
            }
            case "lichsu" -> handleHistory(player, args);
            case "mocnap" -> handleMilestone(player);
            case "denbu"  -> handleDenbu(player, args);
            case "admin"  -> handleAdmin(player, args, root);
            default -> sendHelp(player, root);
        }
        return true;
    }

    private void handleDenbu(Player player, String[] args) {
        if (!player.hasPermission("zitopup.admin")) {
            player.sendMessage(c(msg("no-permission")));
            return;
        }
        if (args.length < 2) {
            player.sendMessage(c("&cCách dùng: /ex denbu <số_ngày>"));
            return;
        }
        int days;
        try { days = Integer.parseInt(args[1]); }
        catch (NumberFormatException e) {
            player.sendMessage(c("&cSố ngày phải là số nguyên dương."));
            return;
        }
        if (days <= 0) {
            player.sendMessage(c("&cSố ngày phải lớn hơn 0."));
            return;
        }
        final int finalDays = days;
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            com.zitopup.managers.RankExpiryManager rem = plugin.getRankExpiryManager();
            if (rem == null) {
                player.sendMessage(c("&cRank expiry manager chưa được khởi tạo."));
                return;
            }
            int count = rem.compensateDays(finalDays);
            player.sendMessage(c("&aĐã đền bù &e" + finalDays + " ngày &acho &e" + count + " &angười chơi có rank."));
        });
    }

    // ------------------------------------------------------------------
    // Fly package purchase
    // ------------------------------------------------------------------
    private void handleFly(Player player, String[] args, String root) {
        if (args.length < 2) {
            showFlyList(player, root);
            return;
        }

        TopupPackage pkg = plugin.getShopManager().getFlyPackage(args[1]);
        if (pkg == null) {
            player.sendMessage(c(msg("package-not-found").replace("{id}", args[1])));
            return;
        }
        if (!pkg.isEnabled()) {
            player.sendMessage(c(msg("package-disabled").replace("{id}", pkg.getId())));
            return;
        }
        String requiredPerm = pkg.getPermission();
        if (requiredPerm != null && !requiredPerm.isBlank()
                && !player.hasPermission(requiredPerm)
                && !player.hasPermission("zitopup.bypass")) {
            player.sendMessage(c(msg("no-permission")));
            return;
        }

        // Parse optional coin flag and target player:
        //   /ex fly <id>                    → self, bank
        //   /ex fly <id> coin               → self, coin
        //   /ex fly <id> <player>           → gift, bank
        //   /ex fly <id> coin <player>      → gift, coin
        //   /ex fly <id> <player> coin      → gift, coin
        boolean useCoin = false;
        String targetName = null;

        for (int i = 2; i < args.length; i++) {
            if ("coin".equalsIgnoreCase(args[i])) {
                useCoin = true;
            } else if (targetName == null) {
                targetName = args[i];
            }
        }

        Player target = null;
        if (targetName != null) {
            target = Bukkit.getPlayerExact(targetName);
            if (target == null) {
                player.sendMessage(c("&cNgười chơi &e" + targetName + " &ckhông online."));
                return;
            }
        }

        if (useCoin) {
            handleFlyCoinPurchase(player, pkg, target);
        } else {
            handleFlyBankPurchase(player, pkg, target);
        }
    }

    private void showFlyList(Player player, String root) {
        List<TopupPackage> flyPkgs = plugin.getShopManager().getEnabledFlyPackages();
        if (flyPkgs.isEmpty()) {
            player.sendMessage(c("&cKhông có gói fly nào khả dụng."));
            return;
        }
        player.sendMessage(c("&6&l══════ Gói Fly ══════"));
        for (TopupPackage pkg : flyPkgs) {
            String bankStr = pkg.getBankPrice() > 0 ? priceFmt.format(pkg.getBankPrice()) + "₫" : "&cN/A";
            String coinStr = pkg.getCoinPrice() > 0 ? numFmt.format(pkg.getCoinPrice()) + " coin" : "&cN/A";
            player.sendMessage(c("  &e" + pkg.getId() + " &7- &f" + pkg.getDisplayName()
                    + " &7(&a" + pkg.getFlyMinutes() + " phút&7)"));
            player.sendMessage(c("    &7Bank: &f" + bankStr + " &7| Coin: &f" + coinStr));
        }
        player.sendMessage(c("&7Dùng: &e" + root + " fly <id> &7(ngân hàng) hoặc &e" + root + " fly <id> coin"));
        player.sendMessage(c("&7Tặng fly: &e" + root + " fly <id> <tên_player> &7hoặc &e" + root + " fly <id> coin <tên_player>"));
        player.sendMessage(c("&6&l═══════════════════"));
    }

    private void handleFlyCoinPurchase(Player player, TopupPackage pkg, Player target) {
        long coinPrice = pkg.getCoinPrice();
        if (coinPrice <= 0) {
            player.sendMessage(c("&cGói &e" + pkg.getId() + " &ckhông hỗ trợ mua bằng coin."));
            return;
        }

        long balance = plugin.getTopupManager().getPlayerCoinBalance(player.getUniqueId(), player);
        if (balance < coinPrice) {
            player.sendMessage(c("&cBạn không đủ coin. Cần &e" + numFmt.format(coinPrice)
                    + " &ccoin, hiện có &e" + numFmt.format(balance) + "&c."));
            return;
        }

        Transaction tx = new Transaction();
        tx.setId("coin-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        tx.setPlayerUUID(player.getUniqueId());
        tx.setPlayerName(player.getName());
        tx.setPackageId(pkg.getId());
        tx.setPaymentAmount(coinPrice);
        tx.setPaymentMethod("coin");
        tx.setCreatedAt(System.currentTimeMillis());

        // Register gift recipient before processTopup
        if (target != null && !target.getUniqueId().equals(player.getUniqueId())) {
            plugin.getTopupManager().setGiftFlyRecipient(tx.getId(), target.getUniqueId());
        }

        plugin.getTopupManager().processTopup(tx);

        if (target != null && !target.getUniqueId().equals(player.getUniqueId())) {
            player.sendMessage(c("&aMua gói fly &e" + pkg.getDisplayName() + " &acho &e"
                    + target.getName() + " &athành công! Trừ &e" + numFmt.format(coinPrice) + " &acoin."));
        } else {
            player.sendMessage(c("&aMua gói fly &e" + pkg.getDisplayName() + " &athành công! Trừ &e"
                    + numFmt.format(coinPrice) + " &acoin."));
        }
    }

    private void handleFlyBankPurchase(Player player, TopupPackage pkg, Player target) {
        double bankPrice = pkg.getBankPrice();
        if (bankPrice <= 0) {
            player.sendMessage(c("&cGói &e" + pkg.getId() + " &ckhông hỗ trợ thanh toán ngân hàng."));
            return;
        }

        // Duplicate transaction check
        List<Transaction> pendingTxns = plugin.getDatabaseManager()
                .getTransactionsByPlayer(player.getUniqueId(), 100).stream()
                .filter(t -> Transaction.STATUS_PENDING.equals(t.getStatus()))
                .toList();
        if (!pendingTxns.isEmpty()) {
            Transaction pending = pendingTxns.get(0);
            player.sendMessage(c(msg("buy-has-pending")
                    .replace("{transaction}", pending.getId())
                    .replace("{package}", plugin.getShopManager().getAnyPackage(pending.getPackageId())
                            != null ? plugin.getShopManager().getAnyPackage(pending.getPackageId()).getDisplayName()
                            : pending.getPackageId())));
            player.sendMessage(c(msg("buy-cancel-order").replace("{command}", "/ex huy")));
            return;
        }

        if (!plugin.getBankConfig().getBoolean("bank-payment.enabled", true)) {
            player.sendMessage(c("&cServer chưa bật luồng nạp ngân hàng."));
            return;
        }

        boolean isGift = target != null && !target.getUniqueId().equals(player.getUniqueId());

        Transaction tx = new Transaction();
        tx.setId("bank-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        tx.setPlayerUUID(player.getUniqueId());
        tx.setPlayerName(player.getName());
        tx.setPackageId(pkg.getId());
        tx.setPaymentAmount(bankPrice);
        String provider = plugin.getBankConfig().getString("bank-payment.provider", "sepay").toLowerCase();
        tx.setPaymentMethod("bank-" + provider);
        tx.setStatus(Transaction.STATUS_PENDING);
        tx.setCreatedAt(System.currentTimeMillis());

        // Register gift recipient before saving
        if (isGift) {
            plugin.getTopupManager().setGiftFlyRecipient(tx.getId(), target.getUniqueId());
        }

        var transferInfo = plugin.getBankPaymentManager().getTransferInfo(
                plugin.getBankPaymentManager().generateTransferContent(),
                bankPrice
        );
        String bank = transferInfo.bankName();
        String account = transferInfo.accountNumber();
        String accountName = transferInfo.accountName();
        String note = transferInfo.content();
        tx.setPaymentContent(note);

        plugin.getDatabaseManager().saveTransaction(tx);

        long timeoutMinutes = plugin.getBankConfig().getLong("bank-payment.pending-timeout-minutes", 15);
        if (timeoutMinutes > 0 && plugin.getPendingTransactionBossBar() != null) {
            plugin.getPendingTransactionBossBar().showTransactionBossBar(
                    player.getUniqueId(), tx.getId(), pkg.getDisplayName(), timeoutMinutes * 60L);
        }

        player.sendMessage(c(msg("buy-request-created")));
        if (isGift) {
            player.sendMessage(c("&eMua fly tặng cho: &a" + target.getName()));
        }
        player.sendMessage(c(msg("buy-request-line-1")));
        player.sendMessage(c(msg("buy-request-line-2")
                .replace("{package}", pkg.getDisplayName())
                .replace("{price}", priceFmt.format(bankPrice))));
        player.sendMessage(c(msg("buy-request-line-3").replace("{transaction}", tx.getId())));
        player.sendMessage(c(msg("buy-request-line-4").replace("{bank}", bank)));
        player.sendMessage(c(msg("buy-request-line-5")
                .replace("{account}", account).replace("{name}", accountName)));
        player.sendMessage(c(msg("buy-request-line-6").replace("{note}", note)));
        player.sendMessage(c(msg("buy-request-line-7")));

        if (plugin.getBankConfig().getBoolean("bank-payment.give-qr-map", true)) {
            String qrContent = transferInfo.qrPayload();
            if (qrContent == null || qrContent.isBlank()) {
                player.sendMessage(c(msg("buy-request-qr-failed").replace("{error}", "Khong lay duoc ma QR tu VietQR API")));
            } else {
                int mapId = plugin.getQrMapManager().createQRMap(player, qrContent);
                if (mapId >= 0) {
                    player.sendMessage(c(msg("buy-request-qr")
                            .replace("{transaction}", tx.getId()).replace("{mapid}", String.valueOf(mapId))));
                    plugin.getQrMapManager().trackMap(player.getUniqueId(), tx.getId(), mapId);
                } else {
                    player.sendMessage(c(msg("buy-request-qr-failed").replace("{error}", "Xem console")));
                }
            }
        }

        if (timeoutMinutes > 0) {
            final UUID playerId = player.getUniqueId();
            final String txId = tx.getId();
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                Transaction current = plugin.getDatabaseManager().getTransaction(txId);
                if (current == null || !Transaction.STATUS_PENDING.equals(current.getStatus())) return;
                plugin.getDatabaseManager().updateTransactionStatus(txId, Transaction.STATUS_FAILED);
                plugin.getQrMapManager().revokeTransactionMap(txId);
                Player online = plugin.getServer().getPlayer(playerId);
                if (online != null) {
                    online.sendMessage(c(msg("buy-request-expired").replace("{transaction}", txId)));
                }
            }, timeoutMinutes * 60L * 20L);
        }
    }

    // ------------------------------------------------------------------
    // Package list
    // ------------------------------------------------------------------
    private void handleList(Player player, int page, String root) {
        List<TopupPackage> pkgs = plugin.getPackageManager().getEnabledPackages();
        int pages   = Math.max(1, (int) Math.ceil((double) pkgs.size() / PAGE_SIZE));
        int current = Math.max(1, Math.min(page, pages));
        int from    = (current - 1) * PAGE_SIZE;
        int to      = Math.min(from + PAGE_SIZE, pkgs.size());

        int promoBonus = plugin.getPromoManager().getActiveBonusPercent();
        String header = msg("package-header");
        if (promoBonus > 0) header += " &6★ +" + promoBonus + "% PROMO!";

        player.sendMessage(c(header));
        for (int i = from; i < to; i++) {
            TopupPackage p = pkgs.get(i);
            long total = p.computeVaultTotal(promoBonus);
            if (total == 0) total = p.computePlayerPointsTotal(promoBonus);
            player.sendMessage(c("&6-----------------------------"));
            player.sendMessage(c(msg("package-entry")
                    .replace("{id}",    p.getId())
                    .replace("{name}",  p.getDisplayName())
                    .replace("{price}", priceFmt.format(p.getPrice()))
                    .replace("{coins}", numFmt.format(total))
                    .replace("{bonus}", String.valueOf(p.getBonusPercent() + promoBonus))));
            // Show note if present
            if (p.getNote() != null && !p.getNote().isEmpty()) {
                for (String line : p.getNote()) {
                    player.sendMessage(c("  &7- &f" + line));
                }
            }
            // Hide bonus if zero
            if (p.getBonusPercent() + promoBonus > 0) {
                player.sendMessage(c("  &7Bonus: &6+" + (p.getBonusPercent() + promoBonus) + "%"));
            }
        }
        player.sendMessage(c(msg("package-footer")));
        if (pages > 1) {
            player.sendMessage(c(" &7Trang &e" + current + "/" + pages
                    + " &7| Dùng &e" + root + " <trang>&7 để xem tiếp"));
        }
    }

    // ------------------------------------------------------------------
    // Package info
    // ------------------------------------------------------------------
    private void handleInfo(Player player, String[] args, String root) {
        if (args.length < 2) {
            player.sendMessage(c("&cEX info: " + root + " info <ten-goi>"));
            return;
        }
        TopupPackage p = resolvePackageInput(args[1]);
        if (p == null) {
            player.sendMessage(c(msg("package-not-found").replace("{id}", args[1])));
            return;
        }
        int promo = plugin.getPromoManager().getActiveBonusPercent();
        player.sendMessage(c(msg("package-info.header").replace("{name}", p.getDisplayName())));
        player.sendMessage(c(msg("package-info.price").replace("{price}", priceFmt.format(p.getPrice()))));
        if (p.getVaultAmount() > 0)
            player.sendMessage(c(msg("package-info.vault")
                    .replace("{vault}", numFmt.format(p.computeVaultTotal(promo)))));
        if (p.getPlayerPointsAmount() > 0)
            player.sendMessage(c(msg("package-info.playerpoints")
                    .replace("{pp}", numFmt.format(p.computePlayerPointsTotal(promo)))));
        if (p.getCoinsEngineAmount() > 0)
            player.sendMessage(c(msg("package-info.coinsengine")
                    .replace("{ce}", numFmt.format((long) p.computeCoinsEngineTotal(promo)))
                    .replace("{currency}", p.getCoinsEngineCurrency())));
        player.sendMessage(c(msg("package-info.bonus")
                .replace("{bonus}", String.valueOf(p.getBonusPercent() + promo))));
        if (!p.getCommands().isEmpty())
            player.sendMessage(c(msg("package-info.commands")
                    .replace("{count}", String.valueOf(p.getCommands().size()))));
        if (p.getLuckpermsGroup() != null && !p.getLuckpermsGroup().isBlank())
            player.sendMessage(c(msg("package-info.group")
                    .replace("{group}", p.getLuckpermsGroup())
                    .replace("{days}", p.getGroupDuration() > 0
                            ? String.valueOf(p.getGroupDuration()) : "Vĩnh viễn")));
        player.sendMessage(c(msg("package-info.status")
                .replace("{status}", p.isEnabled() ? "&aBật" : "&cTắt")));
    }

    // ------------------------------------------------------------------
    // Buy rank package via bank transfer (/ex rank <id>)
    // ------------------------------------------------------------------
    private void handleRank(Player player, String[] args, String root) {
        if (args.length < 2) {
            showRankList(player, root);
            return;
        }

        // ---- Duplicate transaction check ----
        List<Transaction> pendingTxns = plugin.getDatabaseManager()
            .getTransactionsByPlayer(player.getUniqueId(), 100).stream()
            .filter(t -> Transaction.STATUS_PENDING.equals(t.getStatus()))
            .toList();
        if (!pendingTxns.isEmpty()) {
            Transaction pending = pendingTxns.get(0);
            player.sendMessage(c(msg("buy-has-pending")
                .replace("{transaction}", pending.getId())
                .replace("{package}", plugin.getShopManager().getAnyPackage(pending.getPackageId())
                    != null ? plugin.getShopManager().getAnyPackage(pending.getPackageId()).getDisplayName()
                    : pending.getPackageId())));
            player.sendMessage(c(msg("buy-cancel-order").replace("{command}", "/ex huy")));
            return;
        }

        // Only resolve from rank packages (PackageManager)
        TopupPackage pkg = plugin.getPackageManager().getPackage(args[1]);
        if (pkg == null) {
            // Try by display name substring
            String lowerInput = args[1].toLowerCase();
            for (TopupPackage p : plugin.getPackageManager().getEnabledPackages()) {
                if (p.getDisplayName() != null && p.getDisplayName().toLowerCase().contains(lowerInput)) {
                    pkg = p;
                    break;
                }
            }
        }
        if (pkg == null) {
            player.sendMessage(c(msg("package-not-found").replace("{id}", args[1])));
            return;
        }
        if (!pkg.isEnabled()) {
            player.sendMessage(c(msg("package-disabled").replace("{id}", pkg.getId())));
            return;
        }
        String requiredPerm = pkg.getPermission();
        if (requiredPerm != null && !requiredPerm.isBlank()
                && !player.hasPermission(requiredPerm)
                && !player.hasPermission("zitopup.bypass")) {
            player.sendMessage(c(msg("no-permission")));
            return;
        }

        // ---- Rank sequence & duplicate validation ----
        String trackName = plugin.getConfig().getString("luckperms.track", "rank");
        String rankValidation = validateRankPurchase(player, pkg, trackName);
        if (rankValidation != null) {
            player.sendMessage(c(rankValidation));
            return;
        }

        // ---- Detect renewal (player already owns this rank) ----
        boolean isRenewal = false;
        String currentRank = plugin.getLuckPermsHook().getCurrentRankInTrack(
                player.getUniqueId(), trackName);
        if (currentRank != null && pkg.getRankName() != null
                && currentRank.equalsIgnoreCase(pkg.getRankName())) {
            isRenewal = true;
        }

        // Nếu renewable=false và player đang có rank này → từ chối
        if (!pkg.isRenewable() && isRenewal) {
            player.sendMessage(c("&cGói &e" + pkg.getDisplayName()
                    + " &ckhông hỗ trợ mua lại. Bạn đang sở hữu rank này vĩnh viễn."));
            return;
        }

        // Check if player wants to pay with coin
        boolean useCoin = args.length >= 3 && "coin".equalsIgnoreCase(args[2]);
        if (useCoin) {
            handleRankCoinPurchase(player, pkg, isRenewal);
            return;
        }

        if (!plugin.getBankConfig().getBoolean("bank-payment.enabled", true)) {
            player.sendMessage(c("&cServer chưa bật luồng nạp ngân hàng."));
            return;
        }

        double price = isRenewal
                ? pkg.getEffectiveRenewalBankPrice()
                : (pkg.getBankPrice() > 0 ? pkg.getBankPrice() : pkg.getPrice());
        Transaction tx = new Transaction();
        tx.setId("bank-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        tx.setPlayerUUID(player.getUniqueId());
        tx.setPlayerName(player.getName());
        tx.setPackageId(pkg.getId());
        tx.setPaymentAmount(price);
        String provider = plugin.getBankConfig().getString("bank-payment.provider", "sepay").toLowerCase();
        tx.setPaymentMethod(isRenewal ? "bank-" + provider + "-renewal" : "bank-" + provider);
        tx.setStatus(Transaction.STATUS_PENDING);
        tx.setCreatedAt(System.currentTimeMillis());

        var transferInfo = plugin.getBankPaymentManager().getTransferInfo(
            plugin.getBankPaymentManager().generateTransferContent(),
            price
        );
        String bank = transferInfo.bankName();
        String account = transferInfo.accountNumber();
        String accountName = transferInfo.accountName();
        String note = transferInfo.content();
        tx.setPaymentContent(note);

        plugin.getDatabaseManager().saveTransaction(tx);

        long timeoutMinutes = plugin.getBankConfig().getLong("bank-payment.pending-timeout-minutes", 15);

        if (timeoutMinutes > 0 && plugin.getPendingTransactionBossBar() != null) {
            plugin.getPendingTransactionBossBar().showTransactionBossBar(
                player.getUniqueId(), tx.getId(), pkg.getDisplayName(), timeoutMinutes * 60L);
        }

        player.sendMessage(c(msg("buy-request-created")));
        player.sendMessage(c(msg("buy-request-line-1")));
        player.sendMessage(c(msg("buy-request-line-2")
            .replace("{package}", pkg.getDisplayName())
            .replace("{price}", priceFmt.format(price))));
        player.sendMessage(c(msg("buy-request-line-3").replace("{transaction}", tx.getId())));
        player.sendMessage(c(msg("buy-request-line-4").replace("{bank}", bank)));
        player.sendMessage(c(msg("buy-request-line-5")
            .replace("{account}", account).replace("{name}", accountName)));
        player.sendMessage(c(msg("buy-request-line-6").replace("{note}", note)));
        player.sendMessage(c(msg("buy-request-line-7")));

        if (plugin.getBankConfig().getBoolean("bank-payment.give-qr-map", true)) {
            String qrContent = transferInfo.qrPayload();
            if (qrContent == null || qrContent.isBlank()) {
                player.sendMessage(c(msg("buy-request-qr-failed").replace("{error}", "Khong lay duoc ma QR tu VietQR API")));
            } else {
                int mapId = plugin.getQrMapManager().createQRMap(player, qrContent);
                if (mapId >= 0) {
                    player.sendMessage(c(msg("buy-request-qr")
                        .replace("{transaction}", tx.getId()).replace("{mapid}", String.valueOf(mapId))));
                    plugin.getQrMapManager().trackMap(player.getUniqueId(), tx.getId(), mapId);
                } else {
                    player.sendMessage(c(msg("buy-request-qr-failed").replace("{error}", "Xem console")));
                }
            }
        }

        if (timeoutMinutes > 0) {
            final UUID playerId = player.getUniqueId();
            final String txId = tx.getId();
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                Transaction current = plugin.getDatabaseManager().getTransaction(txId);
                if (current == null || !Transaction.STATUS_PENDING.equals(current.getStatus())) return;
                plugin.getDatabaseManager().updateTransactionStatus(txId, Transaction.STATUS_FAILED);
                plugin.getQrMapManager().revokeTransactionMap(txId);
                Player online = plugin.getServer().getPlayer(playerId);
                if (online != null) {
                    online.sendMessage(c(msg("buy-request-expired").replace("{transaction}", txId)));
                }
            }, timeoutMinutes * 60L * 20L);
        }
    }

    private void showRankList(Player player, String root) {
        List<TopupPackage> rankPkgs = plugin.getPackageManager().getEnabledPackages();
        if (rankPkgs.isEmpty()) {
            player.sendMessage(c("&cKhông có gói rank nào khả dụng."));
            return;
        }
        player.sendMessage(c("&6&l══════ Gói Rank ══════"));
        for (TopupPackage pkg : rankPkgs) {
            player.sendMessage(c("&6-----------------------------"));
            String bankStr = pkg.getBankPrice() > 0 ? priceFmt.format(pkg.getBankPrice()) + "₫" : "&cN/A";
            String coinStr = pkg.getCoinPrice() > 0 ? numFmt.format(pkg.getCoinPrice()) + " coin" : "&c/N/A";
            player.sendMessage(c("  &e" + pkg.getId() + " &7- &f" + pkg.getDisplayName()));
            player.sendMessage(c("    &7Bank: &f" + bankStr + " &7| Coin: &f" + coinStr));
            // Show note if present
            if (pkg.getNote() != null && !pkg.getNote().isEmpty()) {
                for (String line : pkg.getNote()) {
                    player.sendMessage(c("    &7- &f" + line));
                }
            }
            // Show fly-minutes if > 0
            if (pkg.getFlyMinutes() > 0) {
                player.sendMessage(c("    &7+ Fly: &b" + pkg.getFlyMinutes() + " phút"));
            }
            // Show bonus if > 0
            if (pkg.getBonusPercent() > 0) {
                player.sendMessage(c("    &7Bonus: &6+" + pkg.getBonusPercent() + "%"));
            }
        }
        player.sendMessage(c("&7Dùng: &e" + root + " rank <id> &7(ngân hàng) hoặc &e" + root + " rank <id> coin"));
        player.sendMessage(c("&6&l═══════════════════"));
    }

    /**
     * Validates that the player is allowed to purchase the given rank package.
     * Returns an error message string if blocked, or null if the purchase is allowed.
     * Rules:
     *  1. Player can buy their current rank (treated as renewal).
     *  2. Player must buy ranks sequentially (the target must be the next rank on the track).
     *  3. Player cannot buy a rank they have already passed.
     */
    private String validateRankPurchase(Player player, TopupPackage pkg, String trackName) {
        if (!plugin.getLuckPermsHook().isAvailable()) return null;

        String targetRank = pkg.getRankName();
        if (targetRank == null || targetRank.isBlank()) return null;

        List<String> trackGroups = plugin.getLuckPermsHook().getTrackGroups(trackName);
        if (trackGroups.isEmpty()) return null;

        String currentRank = plugin.getLuckPermsHook().getCurrentRankInTrack(
                player.getUniqueId(), trackName);

        int targetIdx = -1;
        for (int i = 0; i < trackGroups.size(); i++) {
            if (trackGroups.get(i).equalsIgnoreCase(targetRank)) {
                targetIdx = i;
                break;
            }
        }
        // Target rank not on track — skip validation
        if (targetIdx < 0) return null;

        // --- Same rank = renewal (allowed) ---
        if (currentRank != null && currentRank.equalsIgnoreCase(targetRank)) {
            return null; // allowed — will be handled as renewal
        }

        // --- Sequence check ---
        int currentIdx = -1;
        if (currentRank != null) {
            for (int i = 0; i < trackGroups.size(); i++) {
                if (trackGroups.get(i).equalsIgnoreCase(currentRank)) {
                    currentIdx = i;
                    break;
                }
            }
        }
        // Player has no rank on track → must buy the first rank (index 0)
        // Player has a rank → must buy the next one (currentIdx + 1)
        int expectedIdx = currentIdx + 1;
        if (targetIdx != expectedIdx) {
            // Find the expected rank's display name for the message
            String expectedGroup = (expectedIdx >= 0 && expectedIdx < trackGroups.size())
                    ? trackGroups.get(expectedIdx) : null;
            String expectedDisplay = expectedGroup;
            if (expectedGroup != null) {
                for (TopupPackage p : plugin.getPackageManager().getEnabledPackages()) {
                    if (p.getRankName() != null && p.getRankName().equalsIgnoreCase(expectedGroup)) {
                        expectedDisplay = p.getDisplayName();
                        break;
                    }
                }
            }
            if (targetIdx < expectedIdx) {
                // Trying to buy a lower / already-passed rank
                return msg("rank-already-passed")
                        .replace("{rank}", pkg.getDisplayName());
            }
            // Trying to skip ahead
            return msg("rank-must-buy-previous")
                    .replace("{required}", expectedDisplay != null ? expectedDisplay : "???")
                    .replace("{target}", pkg.getDisplayName());
        }

        return null; // OK
    }

    private void handleRankCoinPurchase(Player player, TopupPackage pkg, boolean isRenewal) {
        long coinPrice = isRenewal
                ? pkg.getEffectiveRenewalCoinPrice()
                : pkg.getCoinPrice();
        if (coinPrice <= 0) {
            player.sendMessage(c("&cGói &e" + pkg.getId() + " &ckhông hỗ trợ mua bằng coin."));
            return;
        }
        long balance = plugin.getTopupManager().getPlayerCoinBalance(player.getUniqueId(), player);
        if (balance < coinPrice) {
            player.sendMessage(c("&cBạn không đủ coin. Cần &e" + numFmt.format(coinPrice)
                    + " &ccoin, hiện có &e" + numFmt.format(balance) + "&c."));
            return;
        }
        Transaction tx = new Transaction();
        tx.setId("coin-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        tx.setPlayerUUID(player.getUniqueId());
        tx.setPlayerName(player.getName());
        tx.setPackageId(pkg.getId());
        tx.setPaymentAmount(coinPrice);
        tx.setPaymentMethod(isRenewal ? "coin-renewal" : "coin");
        tx.setCreatedAt(System.currentTimeMillis());
        plugin.getTopupManager().processTopup(tx);
        String msgKey = isRenewal ? "renewal-coin-success" : "rank-coin-purchase-success";
        String message = msg(msgKey)
                .replace("{package}", pkg.getDisplayName())
                .replace("{coins}", numFmt.format(coinPrice));
        player.sendMessage(c(message));
    }

    // ------------------------------------------------------------------
    // Buy coin package via bank transfer (/ex bank <package-id>)
    // ------------------------------------------------------------------
    private void handleBank(Player player, String[] args, String root) {
        if (args.length < 2) {
            showBankList(player, root);
            return;
        }

        // ---- Duplicate transaction check ----
        List<Transaction> pendingTxns = plugin.getDatabaseManager()
                .getTransactionsByPlayer(player.getUniqueId(), 100).stream()
                .filter(t -> Transaction.STATUS_PENDING.equals(t.getStatus()))
                .toList();
        if (!pendingTxns.isEmpty()) {
            Transaction pending = pendingTxns.get(0);
            player.sendMessage(c(msg("buy-has-pending")
                    .replace("{transaction}", pending.getId())
                    .replace("{package}", pending.getPackageId())));
            player.sendMessage(c(msg("buy-cancel-order").replace("{command}", "/ex huy")));
            return;
        }

        TopupPackage pkg = plugin.getCoinManager().getBankPackage(args[1]);
        if (pkg == null) {
            // Try by price
            String normalized = args[1].replace(".", "").replace(",", "").trim();
            if (normalized.matches("\\d+")) {
                try {
                    pkg = plugin.getCoinManager().getBankPackageByPrice(Long.parseLong(normalized));
                } catch (NumberFormatException ignored) {}
            }
        }
        if (pkg == null) {
            player.sendMessage(c("&cKhông tìm thấy gói bank &e" + args[1] + "&c. Dùng &e" + root + " bank &cđể xem danh sách."));
            return;
        }
        if (!pkg.isEnabled()) {
            player.sendMessage(c(msg("package-disabled").replace("{id}", pkg.getId())));
            return;
        }

        if (!plugin.getBankConfig().getBoolean("bank-payment.enabled", true)) {
            player.sendMessage(c("&cServer chưa bật luồng nạp ngân hàng."));
            return;
        }

        double price = pkg.getPrice();
        Transaction tx = new Transaction();
        tx.setId("bank-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        tx.setPlayerUUID(player.getUniqueId());
        tx.setPlayerName(player.getName());
        tx.setPackageId(pkg.getId());
        tx.setPaymentAmount(price);
        String provider = plugin.getBankConfig().getString("bank-payment.provider", "sepay").toLowerCase();
        tx.setPaymentMethod("bank-" + provider);
        tx.setStatus(Transaction.STATUS_PENDING);
        tx.setCreatedAt(System.currentTimeMillis());

        var transferInfo = plugin.getBankPaymentManager().getTransferInfo(
                plugin.getBankPaymentManager().generateTransferContent(), price);
        tx.setPaymentContent(transferInfo.content());

        plugin.getDatabaseManager().saveTransaction(tx);

        long timeoutMinutes = plugin.getBankConfig().getLong("bank-payment.pending-timeout-minutes", 15);
        if (timeoutMinutes > 0 && plugin.getPendingTransactionBossBar() != null) {
            plugin.getPendingTransactionBossBar().showTransactionBossBar(
                    player.getUniqueId(), tx.getId(), pkg.getDisplayName(), timeoutMinutes * 60L);
        }

        player.sendMessage(c(msg("buy-request-created")));
        player.sendMessage(c(msg("buy-request-line-1")));
        player.sendMessage(c(msg("buy-request-line-2")
                .replace("{package}", pkg.getDisplayName())
                .replace("{price}", priceFmt.format(price))));
        player.sendMessage(c(msg("buy-request-line-3").replace("{transaction}", tx.getId())));
        player.sendMessage(c(msg("buy-request-line-4").replace("{bank}", transferInfo.bankName())));
        player.sendMessage(c(msg("buy-request-line-5")
                .replace("{account}", transferInfo.accountNumber())
                .replace("{name}", transferInfo.accountName())));
        player.sendMessage(c(msg("buy-request-line-6").replace("{note}", transferInfo.content())));
        player.sendMessage(c(msg("buy-request-line-7")));

        if (plugin.getBankConfig().getBoolean("bank-payment.give-qr-map", true)) {
            String qrContent = transferInfo.qrPayload();
            if (qrContent == null || qrContent.isBlank()) {
                player.sendMessage(c(msg("buy-request-qr-failed").replace("{error}", "Khong lay duoc ma QR tu VietQR API")));
            } else {
                int mapId = plugin.getQrMapManager().createQRMap(player, qrContent);
                if (mapId >= 0) {
                    player.sendMessage(c(msg("buy-request-qr")
                            .replace("{transaction}", tx.getId()).replace("{mapid}", String.valueOf(mapId))));
                    plugin.getQrMapManager().trackMap(player.getUniqueId(), tx.getId(), mapId);
                } else {
                    player.sendMessage(c(msg("buy-request-qr-failed").replace("{error}", "Xem console")));
                }
            }
        }

        if (timeoutMinutes > 0) {
            final UUID playerId = player.getUniqueId();
            final String txId = tx.getId();
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                Transaction current = plugin.getDatabaseManager().getTransaction(txId);
                if (current == null || !Transaction.STATUS_PENDING.equals(current.getStatus())) return;
                plugin.getDatabaseManager().updateTransactionStatus(txId, Transaction.STATUS_FAILED);
                plugin.getQrMapManager().revokeTransactionMap(txId);
                Player online = plugin.getServer().getPlayer(playerId);
                if (online != null) {
                    online.sendMessage(c(msg("buy-request-expired").replace("{transaction}", txId)));
                }
            }, timeoutMinutes * 60L * 20L);
        }
    }

    private void showBankList(Player player, String root) {
        List<TopupPackage> pkgs = plugin.getCoinManager().getEnabledBankPackages();
        if (pkgs.isEmpty()) {
            player.sendMessage(c("&cKhông có gói nạp coin (bank) nào khả dụng."));
            return;
        }
        player.sendMessage(c("&6&l══════ Nạp Coin (Ngân hàng) ══════"));
        for (TopupPackage pkg : pkgs) {
            long coins = pkg.computeVaultTotal(plugin.getPromoManager().getActiveBonusPercent());
            player.sendMessage(c("  &e" + pkg.getId() + " &7- &f" + pkg.getDisplayName()
                    + " &7(&a" + numFmt.format(coins) + " xu&7)"));
        }
        player.sendMessage(c("&7Dùng: &e" + root + " bank <id>"));
        player.sendMessage(c("&6&l═══════════════════════════════"));
    }

    // ------------------------------------------------------------------
    // Buy coin package via phone card (/ex card <denomination>)
    // ------------------------------------------------------------------
    private void handleCard(Player player, String[] args, String root) {
        var cardManager = plugin.getCardPaymentManager();
        if (cardManager == null || !cardManager.isEnabled()) {
            player.sendMessage(c("&cNạp thẻ cào chưa được bật. Liên hệ admin."));
            return;
        }

        if (args.length < 2) {
            showCardList(player, root);
            return;
        }

        // Parse denomination
        String denomStr = args[1].replace(".", "").replace(",", "").trim();
        long denomination;
        try {
            denomination = Long.parseLong(denomStr);
        } catch (NumberFormatException e) {
            player.sendMessage(c("&cMệnh giá không hợp lệ: &e" + args[1]));
            return;
        }

        TopupPackage pkg = plugin.getCoinManager().getCardPackageByPrice(denomination);
        if (pkg == null) {
            player.sendMessage(c("&cKhông tìm thấy gói thẻ cào mệnh giá &e" + numFmt.format(denomination) + "₫"));
            showCardList(player, root);
            return;
        }

        // Check if player already has a pending card
        if (cardManager.hasPending(player.getUniqueId())) {
            player.sendMessage(c("&cBạn đang có thẻ cào đang chờ xử lý. Vui lòng đợi kết quả."));
            return;
        }

        // Need: telco, serial, code → args[2]=telco, args[3]=serial, args[4]=code
        if (args.length < 5) {
            player.sendMessage(c("&6Cách dùng: &e" + root + " card <mệnh_giá> <nhà_mạng> <serial> <mã_thẻ>"));
            player.sendMessage(c("&7Nhà mạng: &e" + String.join(", ", cardManager.getEnabledTelcos())));
            player.sendMessage(c("&7Ví dụ: &e" + root + " card " + denomination + " VIETTEL 10001234567890 123456789012345"));
            return;
        }

        String telco = args[2].toUpperCase(java.util.Locale.ROOT);
        String serial = args[3];
        String code = args[4];

        // Validate telco
        if (!cardManager.getEnabledTelcos().contains(telco)) {
            player.sendMessage(c("&cNhà mạng &e" + telco + " &ckhông được hỗ trợ."));
            player.sendMessage(c("&7Nhà mạng khả dụng: &e" + String.join(", ", cardManager.getEnabledTelcos())));
            return;
        }

        // Submit card asynchronously
        player.sendMessage(c("&eĐang gửi thẻ cào... Vui lòng đợi."));
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            var result = cardManager.submitCard(
                    player.getUniqueId(), player.getName(),
                    telco, code, serial, denomination, pkg.getId());

            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (result.success()) {
                    player.sendMessage(c("&aThẻ đã được gửi! Mã đơn: &e" + result.requestId()));
                    player.sendMessage(c("&7Kết quả sẽ được thông báo khi xử lý xong (có thể mất vài phút)."));
                } else {
                    player.sendMessage(c("&cGửi thẻ thất bại: &e" + result.message()));
                }
            });
        });
    }

    private void showCardList(Player player, String root) {
        var cardManager = plugin.getCardPaymentManager();
        List<TopupPackage> pkgs = plugin.getCoinManager().getEnabledCardPackages();
        if (pkgs.isEmpty()) {
            player.sendMessage(c("&cKhông có gói nạp thẻ cào nào khả dụng."));
            return;
        }
        player.sendMessage(c("&6&l══════ Nạp Coin (Thẻ cào) ══════"));
        for (TopupPackage pkg : pkgs) {
            long coins = pkg.computeVaultTotal(plugin.getPromoManager().getActiveBonusPercent());
            player.sendMessage(c("  &e" + numFmt.format((long) pkg.getPrice()) + "₫ &7→ &a"
                    + numFmt.format(coins) + " xu &7- &f" + pkg.getDisplayName()));
        }
        player.sendMessage(c("&7Nhà mạng: &e" + String.join(", ", cardManager.getEnabledTelcos())));
        player.sendMessage(c("&7Dùng: &e" + root + " card <mệnh_giá> <nhà_mạng> <serial> <mã_thẻ>"));
        player.sendMessage(c("&6&l══════════════════════════════"));
    }

    // ------------------------------------------------------------------
    // Cancel transaction
    // ------------------------------------------------------------------

    private void handleCancel(Player player) {
        UUID playerId = player.getUniqueId();

        // Query for pending transaction
        Transaction current = plugin.getDatabaseManager()
                .getTransactionsByPlayer(playerId, 100)
                .stream()
                .filter(t -> Transaction.STATUS_PENDING.equals(t.getStatus()))
                .findFirst()
                .orElse(null);

        if (current == null) {
            player.sendMessage(c(msg("cancel-not-found")));
            return;
        }

        String txId = current.getId();

        // Revoke QR map
        plugin.getQrMapManager().revokeTransactionMap(txId);

        // Hide BossBar
        if (plugin.getPendingTransactionBossBar() != null) {
            plugin.getPendingTransactionBossBar().hideTransactionBossBar(playerId, txId);
        }

        // Update transaction status to CANCELLED
        plugin.getDatabaseManager().updateTransactionStatus(txId, "CANCELLED");

        // Send success message
        player.sendMessage(c(msg("cancel-success").replace("{transaction}", txId)));
    }

    // ------------------------------------------------------------------
    // Transaction history
    // ------------------------------------------------------------------
    private void handleHistory(Player player, String[] args) {
        String statusFilter = "all";
        String typeFilter = null;
        String monthFilter = null;
        int page = 1;

        for (int i = 1; i < args.length; i++) {
            String token = args[i].toLowerCase();
            if (token.matches("\\d{4}-\\d{2}")) {
                monthFilter = token;
                continue;
            }
            if (token.matches("\\d+")) {
                page = safeParsePage(token);
                continue;
            }
            if (token.equals("rank") || token.equals("coin") || token.equals("fly")) {
                typeFilter = token;
                continue;
            }
            if (token.equals("all") || token.equals("pending") || token.equals("completed") || token.equals("failed")) {
                statusFilter = token;
            }
        }

        int maxFetch = Math.max(plugin.getConfig().getInt("history-limit", 10), 200);
        List<Transaction> history = plugin.getDatabaseManager().getTransactionsByPlayer(player.getUniqueId(), maxFetch);
        final String finalStatusFilter = statusFilter;
        if (!"all".equals(statusFilter)) {
            history = history.stream()
                .filter(t -> finalStatusFilter.equalsIgnoreCase(t.getStatus()))
                    .collect(Collectors.toList());
        }
        if (monthFilter != null) {
            history = filterHistoryByMonth(history, monthFilter);
        }
        if (typeFilter != null) {
            final String ft = typeFilter;
            history = history.stream()
                    .filter(t -> ft.equalsIgnoreCase(resolveTransactionType(t.getPackageId())))
                    .collect(Collectors.toList());
        }

        int pages = com.zitopup.utils.PaginationHelper.totalPages(history.size(), HISTORY_PAGE_SIZE);
        int current = com.zitopup.utils.PaginationHelper.clampPage(page, pages);
        List<Transaction> pageItems = com.zitopup.utils.PaginationHelper.pageSlice(history, current, HISTORY_PAGE_SIZE);

        player.sendMessage(c(msg("history-header").replace("{player}", player.getName())));
        player.sendMessage(c(" &7Bộ lọc: &e" + statusFilter
                + (typeFilter != null ? " &7| Loại: &e" + typeFilter : "")
                + (monthFilter != null ? " &7| Tháng: &e" + monthFilter : "")));
        if (pageItems.isEmpty()) {
            player.sendMessage(c(msg("history-empty")));
        } else {
            player.sendMessage(c(msg("history-columns")));
            for (Transaction t : pageItems) {
                String date   = dateFmt.format(new Date(t.getCreatedAt()));
                String status = statusColor(t.getStatus()) + t.getStatus();
                String txType = resolveTransactionType(t.getPackageId());
                String method = resolvePaymentMethod(t.getPaymentMethod());
                String price  = numFmt.format((long) t.getPaymentAmount());
                player.sendMessage(c(msg("history-entry")
                        .replace("{date}",    date)
                        .replace("{player}",  t.getPlayerName() != null ? t.getPlayerName() : "?")
                        .replace("{type}",    txType)
                        .replace("{price}",   price)
                        .replace("{method}",  method)
                        .replace("{package}", t.getPackageId() != null ? t.getPackageId() : "?")
                        .replace("{coins}",   numFmt.format(t.getTotalAmount()))
                        .replace("{status}",  status)));
            }
        }
        player.sendMessage(c(" &7Trang: &e" + current + "/" + pages + " &7| EX: &e/ex lichsu [status] [rank|coin|fly] [yyyy-MM] [page]"));
        player.sendMessage(c(msg("history-footer")));
    }

    private List<Transaction> filterHistoryByMonth(List<Transaction> input, String month) {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM");
        return input.stream()
                .filter(t -> {
                    LocalDate d = Instant.ofEpochMilli(t.getCreatedAt())
                            .atZone(ZoneId.systemDefault())
                            .toLocalDate();
                    return month.equals(d.format(fmt));
                })
                .collect(Collectors.toList());
    }

    // ------------------------------------------------------------------
    // Leaderboard
    // ------------------------------------------------------------------
    private void handleTop(Player player, String[] args) {
        String period = args.length >= 2 ? args[1].toLowerCase() : "alltime";
        period = switch (period) {
            case "day", "daily"    -> "daily";
            case "week", "weekly"  -> "weekly";
            case "month", "monthly"-> "monthly";
            default                -> "alltime";
        };
        int limit = plugin.getConfig().getInt("top-limit", 10);
        List<PlayerTopupData> top = plugin.getDatabaseManager().getTopPlayers(period, limit);

        String periodName = switch (period) {
            case "daily"   -> msg("top-period-daily");
            case "weekly"  -> msg("top-period-weekly");
            case "monthly" -> msg("top-period-monthly");
            default        -> msg("top-period-alltime");
        };
        player.sendMessage(c(msg("top-header").replace("{period}", periodName)));
        if (top.isEmpty()) {
            player.sendMessage(c(msg("top-empty")));
        } else {
            for (int i = 0; i < top.size(); i++) {
                PlayerTopupData entry = top.get(i);
                long amount = switch (period) {
                    case "daily"   -> entry.getDailyTopup();
                    case "weekly"  -> entry.getWeeklyTopup();
                    case "monthly" -> entry.getMonthlyTopup();
                    default        -> entry.getTotalTopup();
                };
                player.sendMessage(c(msg("top-entry")
                        .replace("{rank}",   String.valueOf(i + 1))
                        .replace("{player}", entry.getPlayerName())
                        .replace("{amount}", numFmt.format(amount) + "₫")));
            }
        }
        player.sendMessage(c(msg("top-footer")));
    }

    // ------------------------------------------------------------------
    // Admin manual topup: /ex admin <player> <rank|coin|fly> <package_id>
    // ------------------------------------------------------------------
    private void handleAdmin(Player player, String[] args, String root) {
        if (!player.hasPermission("zitopup.admin")) {
            player.sendMessage(c(msg("no-permission")));
            return;
        }
        if (args.length < 4) {
            player.sendMessage(c("&cCách dùng: &e" + root + " admin <player> <rank|coin|fly> <package_id>"));
            return;
        }
        String targetName = args[1];
        String type = args[2].toLowerCase();
        String packageId = args[3];

        if (!type.equals("rank") && !type.equals("coin") && !type.equals("fly")) {
            player.sendMessage(c(msg("admin-manual-invalid-type")));
            return;
        }

        TopupPackage pkg = switch (type) {
            case "rank" -> plugin.getPackageManager().getPackage(packageId);
            case "fly"  -> plugin.getShopManager().getFlyPackage(packageId);
            case "coin" -> plugin.getCoinManager().getBankPackage(packageId);
            default     -> null;
        };
        if (pkg == null) {
            player.sendMessage(c(msg("package-not-found").replace("{id}", packageId)));
            return;
        }

        OfflinePlayer target = Bukkit.getOfflinePlayer(targetName);
        UUID uuid = target.getUniqueId();
        String resolvedName = target.getName() != null ? target.getName() : targetName;

        Transaction tx = new Transaction();
        tx.setId("admin-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        tx.setPlayerUUID(uuid);
        tx.setPlayerName(resolvedName);
        tx.setPackageId(packageId);
        tx.setPaymentAmount(pkg.getBankPrice() > 0 ? pkg.getBankPrice() : pkg.getPrice());
        tx.setPaymentMethod("admin");
        tx.setStatus(Transaction.STATUS_PENDING);
        tx.setCreatedAt(System.currentTimeMillis());

        com.zitopup.utils.TaskHelper.runAsync(plugin, () -> plugin.getTopupManager().processTopup(tx));

        player.sendMessage(c(msg("admin-manual-success")
                .replace("{package}", pkg.getDisplayName() != null ? pkg.getDisplayName() : packageId)
                .replace("{type}", type)
                .replace("{player}", resolvedName)));
    }

    // ------------------------------------------------------------------
    // Milestone progress
    // ------------------------------------------------------------------
    private void handleMilestone(Player player) {
        PlayerTopupData data = plugin.getDatabaseManager()
                .getOrCreatePlayerData(player.getUniqueId(), player.getName());
        List<Milestone> all = plugin.getRewardManager().getAllMilestones();

        // Group milestones by type
        List<Milestone> weekly  = all.stream().filter(m -> "weekly".equals(m.getType())).toList();
        List<Milestone> monthly = all.stream().filter(m -> "monthly".equals(m.getType())).toList();
        List<Milestone> total   = all.stream().filter(m -> !"weekly".equals(m.getType()) && !"monthly".equals(m.getType())).toList();

        player.sendMessage(c(msg("milestone-header").replace("{player}", player.getName())));

        boolean hasPrevSection = false;
        if (!weekly.isEmpty()) {
            sendMilestoneSection(player, data, weekly, "Tuần", data.getWeeklyTopup());
            hasPrevSection = true;
        }
        if (!monthly.isEmpty()) {
            if (hasPrevSection) player.sendMessage(c(msg("milestone-separator")));
            sendMilestoneSection(player, data, monthly, "Tháng", data.getMonthlyTopup());
            hasPrevSection = true;
        }
        if (!total.isEmpty()) {
            if (hasPrevSection) player.sendMessage(c(msg("milestone-separator")));
            sendMilestoneSection(player, data, total, "Tổng", data.getTotalTopup());
        }

        player.sendMessage(c(msg("milestone-footer")));
    }

    private void sendMilestoneSection(Player player, PlayerTopupData data,
                                      List<Milestone> milestones, String sectionName, long currentAmount) {
        player.sendMessage(c(msg("milestone-section")
                .replace("{section}", sectionName)
                .replace("{current}", numFmt.format(currentAmount))));
        for (Milestone m : milestones) {
            boolean claimed = data.hasClaimed(m.getId());
            long progress = currentAmount;
            String progressStr = numFmt.format(progress);
            String thresholdStr = numFmt.format(m.getThreshold());
            String noteStr = null;
            if (m.getNote() != null && !m.getNote().isEmpty()) {
                noteStr = String.join("\n", m.getNote());
            }
            if (claimed || progress >= m.getThreshold()) {
                player.sendMessage(c(msg("milestone-entry-done")
                        .replace("{type}",      sectionName)
                        .replace("{name}",      m.getDisplayName())
                        .replace("{progress}",  progressStr)
                        .replace("{threshold}", thresholdStr)
                        .replace("{remaining}", numFmt.format(Math.max(0, m.getThreshold() - progress)))));
            } else {
                player.sendMessage(c(msg("milestone-entry-progress")
                        .replace("{type}",      sectionName)
                        .replace("{name}",      m.getDisplayName())
                        .replace("{progress}",  progressStr)
                        .replace("{threshold}", thresholdStr)
                        .replace("{remaining}", numFmt.format(m.getThreshold() - progress))));
            }
            // Hiển thị note (mô tả quà tặng) nếu có
            if (noteStr != null && !noteStr.isEmpty()) {
                for (String noteLine : m.getNote()) {
                    player.sendMessage(c("   &7- &f" + noteLine));
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Help
    // ------------------------------------------------------------------
    private void sendHelp(Player player, String root) {
        String prefix = plugin.getConfig().getString("prefix", "&8[&6ZiTopup&8] &r");
        player.sendMessage(c(prefix + "&6&lZiTopup - EX Commands"));
        player.sendMessage(c("  &eMenu: &f" + root + " &7(Mở menu gói nạp)"));
        player.sendMessage(c("  &eRank: &f" + root + " rank <id> [coin] &7(Mua rank)"));
        player.sendMessage(c("  &eFly:  &f" + root + " fly <id> [coin] [player] &7(Mua/tặng fly)"));
        player.sendMessage(c("  &eBank: &f" + root + " bank <id> &7(Nạp coin qua ngân hàng)"));
        player.sendMessage(c("  &eCard: &f" + root + " card <mệnh_giá> <nhà_mạng> <serial> <mã_thẻ> &7(Nạp coin bằng thẻ cào)"));
        player.sendMessage(c("  &eInfo: &f" + root + " info <id> &7(Chi tiết gói)"));
        player.sendMessage(c("  &eList: &f" + root + " list [trang] &7(Danh sách rank dạng text)"));
        player.sendMessage(c("  &eLịch sử: &f" + root + " lichsu [all|pending|completed|failed] [yyyy-MM] [page]"));
        player.sendMessage(c("  &eTop: &f" + root + " top [daily|weekly|monthly|alltime]"));
        player.sendMessage(c("  &eMốc nạp: &f" + root + " mocnap"));
        player.sendMessage(c("  &eHủy: &f" + root + " huy &7(Hủy giao dịch đang chờ)"));
        player.sendMessage(c("  &eHelp: &f" + root + " help"));
        if (player.hasPermission("zitopup.admin")) {
            player.sendMessage(c("  &cAdmin: &f" + root + " admin <player> <rank|coin|fly> <package_id>"));
        }
    }

    private TopupPackage resolvePackageInput(String input) {
        // 1) Try rank packages by ID
        TopupPackage byId = plugin.getPackageManager().getPackage(input);
        if (byId != null) return byId;

        // 2) Try fly packages by ID
        TopupPackage flyPkg = plugin.getShopManager().getFlyPackage(input);
        if (flyPkg != null) return flyPkg;

        String normalizedNumber = input.replace(".", "").replace(",", "").trim();
        if (normalizedNumber.matches("\\d+")) {
            try {
                long amount = Long.parseLong(normalizedNumber);
                for (TopupPackage pkg : plugin.getPackageManager().getEnabledPackages()) {
                    if (Math.round(pkg.getPrice()) == amount) {
                        return pkg;
                    }
                }
            } catch (NumberFormatException ignored) {
                // fallback below
            }
        }

        String lowerInput = input.toLowerCase();
        for (TopupPackage pkg : plugin.getPackageManager().getEnabledPackages()) {
            if (pkg.getDisplayName() != null && pkg.getDisplayName().toLowerCase().contains(lowerInput)) {
                return pkg;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Tab completion
    // ------------------------------------------------------------------
    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] args) {
        List<String> completions = new ArrayList<>();
        if (args.length == 1) {
            completions.addAll(List.of("rank", "fly", "bank", "card", "info", "history", "lichsu",
                    "top", "milestone", "mocnap", "list", "danhsach", "xemgoi", "menu", "huy", "help", "denbu"));
            if (sender.hasPermission("zitopup.admin")) completions.add("admin");
        } else if (args.length == 2) {
            switch (args[0].toLowerCase()) {
                case "rank" -> plugin.getPackageManager().getEnabledPackages()
                        .stream().map(TopupPackage::getId).forEach(completions::add);
                case "fly" -> plugin.getShopManager().getEnabledFlyPackages()
                        .stream().map(TopupPackage::getId).forEach(completions::add);
                case "bank" -> plugin.getCoinManager().getEnabledBankPackages()
                        .stream().map(TopupPackage::getId).forEach(completions::add);
                case "card" -> {
                    if (plugin.getCardPaymentManager() != null) {
                        plugin.getCardPaymentManager().getDenominations()
                                .stream().map(String::valueOf).forEach(completions::add);
                    }
                }
                case "info" -> {
                    plugin.getPackageManager().getEnabledPackages()
                            .stream().map(TopupPackage::getId).forEach(completions::add);
                    plugin.getShopManager().getEnabledFlyPackages()
                            .stream().map(TopupPackage::getId).forEach(completions::add);
                }
                case "history", "lichsu" -> completions.addAll(List.of("all", "pending", "completed", "failed", "rank", "coin", "fly"));
                case "top"  -> completions.addAll(List.of("daily", "weekly", "monthly", "alltime"));
                case "admin" -> {
                    if (sender.hasPermission("zitopup.admin")) {
                        Bukkit.getOnlinePlayers().stream()
                                .map(Player::getName).forEach(completions::add);
                    }
                }
            }
        } else if (args.length == 3) {
            switch (args[0].toLowerCase()) {
                case "rank" -> completions.addAll(List.of("coin"));
                case "fly" -> {
                    completions.add("coin");
                    // Suggest online player names for fly gift
                    Bukkit.getOnlinePlayers().stream()
                            .map(Player::getName).forEach(completions::add);
                }
                case "card" -> {
                    if (plugin.getCardPaymentManager() != null) {
                        completions.addAll(plugin.getCardPaymentManager().getEnabledTelcos());
                    }
                }
                case "history", "lichsu" -> {
                    completions.addAll(List.of("rank", "coin", "fly"));
                    LocalDate now = LocalDate.now();
                    completions.add(now.format(DateTimeFormatter.ofPattern("yyyy-MM")));
                    completions.add(now.minusMonths(1).format(DateTimeFormatter.ofPattern("yyyy-MM")));
                    completions.add(now.minusMonths(2).format(DateTimeFormatter.ofPattern("yyyy-MM")));
                }
                case "admin" -> {
                    if (sender.hasPermission("zitopup.admin"))
                        completions.addAll(List.of("rank", "coin", "fly"));
                }
            }
        } else if (args.length == 4) {
            // /ex fly <id> coin <player> — suggest online players after "coin"
            if ("fly".equalsIgnoreCase(args[0])) {
                Bukkit.getOnlinePlayers().stream()
                        .map(Player::getName).forEach(completions::add);
            }
            // /ex admin <player> <type> <package_id>
            if ("admin".equalsIgnoreCase(args[0]) && sender.hasPermission("zitopup.admin")) {
                switch (args[2].toLowerCase()) {
                    case "rank" -> plugin.getPackageManager().getEnabledPackages()
                            .stream().map(TopupPackage::getId).forEach(completions::add);
                    case "fly"  -> plugin.getShopManager().getEnabledFlyPackages()
                            .stream().map(TopupPackage::getId).forEach(completions::add);
                    case "coin" -> plugin.getCoinManager().getEnabledBankPackages()
                            .stream().map(TopupPackage::getId).forEach(completions::add);
                }
            }
        }
        String prefix = args[args.length - 1].toLowerCase();
        return completions.stream().filter(s -> s.startsWith(prefix)).toList();
    }

    // ------------------------------------------------------------------
    // Transaction type / payment method resolvers
    // ------------------------------------------------------------------

    private String resolveTransactionType(String packageId) {
        if (packageId == null) return "?";
        if (plugin.getPackageManager().getPackage(packageId) != null) return "Rank";
        if (plugin.getShopManager().getFlyPackage(packageId) != null) return "Fly";
        if (plugin.getCoinManager().getBankPackage(packageId) != null
                || plugin.getCoinManager().getCardPackage(packageId) != null) return "Coin";
        return "?";
    }

    private String resolvePaymentMethod(String method) {
        if (method == null) return "?";
        if (method.startsWith("bank")) return "Bank";
        if (method.startsWith("card")) return "Thẻ";
        if ("coin".equalsIgnoreCase(method)) return "Coin";
        if ("admin".equalsIgnoreCase(method)) return "Admin";
        return method;
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------
    private String msg(String key) {
        return plugin.getMessageUtil().get(key);
    }

    private String c(String s) {
        return com.zitopup.utils.MessageUtil.color(s);
    }

    private String statusColor(String status) {
        return switch (status) {
            case "completed" -> "&a";
            case "failed"    -> "&c";
            default          -> "&e";
        };
    }

    private String periodLabel(String type) {
        return switch (type) {
            case "weekly"  -> "Tuần";
            case "monthly" -> "Tháng";
            default        -> "Tổng";
        };
    }

    private int safeParsePage(String value) {
        try {
            return Math.max(1, Integer.parseInt(value));
        } catch (Exception ignored) {
            return 1;
        }
    }
}
