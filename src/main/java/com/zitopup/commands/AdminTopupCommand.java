package com.zitopup.commands;

import com.zitopup.ZiTopup;
import com.zitopup.models.PromoSchedule;
import com.zitopup.models.TopupPackage;
import com.zitopup.models.Transaction;
import com.zitopup.utils.TaskHelper;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * /aex  –  admin command
 *
 * Sub-commands:
 *   reload                          – reload all configs
 *   give <player> <package>         – manually trigger a topup package
 *   addcoins <player> <amount>      – add coins using configured coin system
 *   pending                         – list pending transactions
 *   process <transactionId>         – manually process a pending transaction
 *   history <player>                – view player's topup history
 *   top [daily|weekly|monthly]      – show leaderboard
 *   resetdaily/resetweekly/resetmonthly
 *   promo list                      – list all promos
 *   promo enable/disable <id>       – toggle a promo
 *   milestone check <player>        – see player milestone status
 *   createqr <player> <content>     – create a QR map for player
 *   packages                        – list all packages
 */
public class AdminTopupCommand implements CommandExecutor, TabCompleter {

    private final ZiTopup plugin;
    private final DecimalFormat numFmt;
    private final SimpleDateFormat dateFmt;
    private final Map<UUID, PendingConfirmAction> pendingConfirms = new HashMap<>();

    public AdminTopupCommand(ZiTopup plugin) {
        this.plugin  = plugin;
        this.numFmt  = new DecimalFormat(plugin.getConfig().getString("format.number-format", "#,###"));
        this.dateFmt = new SimpleDateFormat(plugin.getConfig().getString("format.date-format", "dd/MM/yyyy HH:mm"));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission("zitopup.admin")) {
            sender.sendMessage(c(msg("no-permission")));
            return true;
        }
        if (args.length == 0) {
            sendHelp(sender, label);
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "reload"       -> handleReload(sender);
            case "give"         -> handleGive(sender, args);
            case "manual"       -> handleManual(sender, args);
            case "addcoins"     -> handleAddCoins(sender, args);
            case "pending"      -> handlePending(sender);
            case "process"      -> handleProcess(sender, args);
            case "history"      -> handleHistory(sender, args);
            case "transaction"  -> handleTransaction(sender, args);
            case "top"          -> handleTop(sender, args);
            case "resetdaily"   -> { plugin.getDatabaseManager().resetDailyData();
                                     sender.sendMessage(c(msg("admin-reset-daily"))); }
            case "resetweekly"  -> { plugin.getDatabaseManager().resetWeeklyData();
                                     sender.sendMessage(c(msg("admin-reset-weekly"))); }
            case "resetmonthly" -> { plugin.getDatabaseManager().resetMonthlyData();
                                     sender.sendMessage(c(msg("admin-reset-monthly"))); }
            case "cleardata"    -> handleClearData(sender, args);
            case "confirm"      -> handleConfirm(sender, args);
            case "promo"        -> handlePromo(sender, args);
            case "milestone"    -> handleMilestone(sender, args);
            case "createqr"     -> handleCreateQR(sender, args);
            case "packages"     -> handlePackages(sender);
            case "denbu"        -> handleDenbu(sender, args);
            case "removefly"    -> handleRemoveFly(sender, args);
            case "check"        -> handleCheck(sender, args);
            case "removerank"   -> handleRemoveRank(sender, args);
            case "addtime"      -> handleAddTime(sender, args);
            default             -> sendHelp(sender, label);
        }
        return true;
    }

    // ------------------------------------------------------------------
    // check <player> — view rank + fly time remaining
    // ------------------------------------------------------------------
    private void handleCheck(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(c("&cCách dùng: /aex check <player>"));
            return;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
        UUID uuid = target.getUniqueId();
        String name = target.getName() != null ? target.getName() : args[1];

        sender.sendMessage(c("&8&m---&r &6Thông tin người chơi: &e" + name + " &8&m---"));

        // Rank
        com.zitopup.managers.RankExpiryManager.RankExpiry expiry =
                plugin.getRankExpiryManager() != null ? plugin.getRankExpiryManager().getExpiry(uuid) : null;
        if (expiry == null) {
            sender.sendMessage(c(" &7Rank: &cKhông có rank trong hệ thống"));
        } else if (expiry.isPermanent()) {
            sender.sendMessage(c(" &7Rank: &a" + expiry.rankName() + " &8(&bVĩnh viễn&8)"));
        } else if (expiry.isExpired()) {
            sender.sendMessage(c(" &7Rank: &c" + expiry.rankName() + " &8(&cĐã hết hạn&8)"));
        } else {
            long remainMs = expiry.remainingMs();
            long days = remainMs / 86_400_000L;
            long hours = (remainMs % 86_400_000L) / 3_600_000L;
            long mins  = (remainMs % 3_600_000L) / 60_000L;
            String timeStr = days > 0 ? days + " ngày " + hours + " giờ" : hours + " giờ " + mins + " phút";
            sender.sendMessage(c(" &7Rank: &a" + expiry.rankName() + " &8| &7Còn lại: &e" + timeStr));
        }

        // Fly
        long flySecs = plugin.getFlyTimeManager() != null
                ? plugin.getFlyTimeManager().getRemainingSeconds(uuid) : 0L;
        if (flySecs <= 0) {
            sender.sendMessage(c(" &7Fly: &cKhông có"));
        } else {
            sender.sendMessage(c(" &7Fly: &a" + com.zitopup.managers.FlyTimeManager.formatTime(flySecs)));
        }
    }

    // ------------------------------------------------------------------
    // removerank <player> — remove rank from LP + clear expiry ledger
    // ------------------------------------------------------------------
    private void handleRemoveRank(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(c("&cCách dùng: /aex removerank <player>"));
            return;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
        UUID uuid = target.getUniqueId();
        String name = target.getName() != null ? target.getName() : args[1];

        com.zitopup.managers.RankExpiryManager rem = plugin.getRankExpiryManager();
        com.zitopup.managers.RankExpiryManager.RankExpiry expiry =
                rem != null ? rem.getExpiry(uuid) : null;

        if (expiry == null) {
            sender.sendMessage(c("&e" + name + " &7không có rank nào trong hệ thống ZiTopup."));
            return;
        }

        String rankName  = expiry.rankName();
        String trackName = plugin.getConfig().getString("luckperms.track", "rank");

        // 1. Clear ledger entry
        rem.removeExpiry(uuid);
        sender.sendMessage(c("&aĐã xóa rank &e" + rankName + " &acủa &e" + name + " &akhi ledger."));

        // 2. Remove from LP (async)
        if (plugin.getLuckPermsHook().isAvailable()) {
            plugin.getLuckPermsHook().removeGroup(uuid, rankName)
                    .thenRun(() -> {
                        plugin.getLogger().info("[ZiTopup] Admin removed rank '" + rankName
                                + "' (LP) for " + uuid);
                        org.bukkit.entity.Player online = Bukkit.getPlayer(uuid);
                        if (online != null) {
                            online.sendMessage(com.zitopup.utils.MessageUtil.color(
                                    "&8[&6ZiTopup&8] &cRank &e" + rankName
                                            + " &ccủa bạn đã bị admin xóa."));
                        }
                    });
            sender.sendMessage(c("&7Đang xóa rank trong LuckPerms (async)..."));
        } else {
            sender.sendMessage(c("&eLuckPerms không khả dụng — chỉ xóa ledger."));
        }
    }

    // ------------------------------------------------------------------
    // addtime <player> <days> — add N days to the player's current rank expiry
    // ------------------------------------------------------------------
    private void handleAddTime(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(c("&cCách dùng: /aex addtime <player> <days>"));
            return;
        }
        int days;
        try { days = Integer.parseInt(args[2]); }
        catch (NumberFormatException e) {
            sender.sendMessage(c("&cSố ngày phải là số nguyên (có thể âm để trừ ngày)."));
            return;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
        UUID uuid = target.getUniqueId();
        String name = target.getName() != null ? target.getName() : args[1];

        com.zitopup.managers.RankExpiryManager rem = plugin.getRankExpiryManager();
        if (rem == null) {
            sender.sendMessage(c("&cRank expiry manager chưa được khởi tạo."));
            return;
        }
        com.zitopup.managers.RankExpiryManager.RankExpiry expiry = rem.getExpiry(uuid);
        if (expiry == null) {
            sender.sendMessage(c("&e" + name + " &7không có rank trong hệ thống ZiTopup."));
            return;
        }
        if (expiry.isPermanent()) {
            sender.sendMessage(c("&e" + name + " &7có rank &avĩnh viễn&7, không thể thay đổi thời gian."));
            return;
        }
        rem.extendExpiry(uuid, days);
        com.zitopup.managers.RankExpiryManager.RankExpiry newExpiry = rem.getExpiry(uuid);
        long remaining = newExpiry != null ? newExpiry.remainingMs() : 0L;
        long remDays   = remaining / 86_400_000L;
        long remHours  = (remaining % 86_400_000L) / 3_600_000L;
        String action = days >= 0 ? "&a+" + days + " ngày" : "&c" + days + " ngày";
        sender.sendMessage(c("&7Đã cập nhật thời gian rank &e" + expiry.rankName()
                + " &7của &e" + name + "&7: " + action
                + " &8| &7Còn lại: &e" + remDays + "d " + remHours + "h"));
    }

    // ------------------------------------------------------------------
    // removefly <player> — remove all fly time from a player
    // ------------------------------------------------------------------
    private void handleRemoveFly(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(c("&cCách dùng: /aex removefly <player>"));
            return;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
        UUID uuid = target.getUniqueId();
        if (plugin.getFlyTimeManager() == null) {
            sender.sendMessage(c("&cFly manager chưa được khởi tạo."));
            return;
        }
        boolean removed = plugin.getFlyTimeManager().removeFly(uuid);
        if (removed) {
            sender.sendMessage(c("&aĐã xóa toàn bộ fly time của &e" + args[1]));
        } else {
            sender.sendMessage(c("&e" + args[1] + " &7không có fly time nào đang hoạt động."));
        }
    }

    // ------------------------------------------------------------------
    // denbu <days> — compensate server downtime for rank holders
    // ------------------------------------------------------------------
    private void handleDenbu(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(c("&cCách dùng: /aex denbu <số_ngày>"));
            return;
        }
        int days;
        try { days = Integer.parseInt(args[1]); }
        catch (NumberFormatException e) {
            sender.sendMessage(c("&cSố ngày phải là số nguyên dương."));
            return;
        }
        if (days <= 0) {
            sender.sendMessage(c("&cSố ngày phải lớn hơn 0."));
            return;
        }
        final int finalDays = days;
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            com.zitopup.managers.RankExpiryManager rem = plugin.getRankExpiryManager();
            if (rem == null) {
                sender.sendMessage(c("&cRank expiry manager chưa được khởi tạo."));
                return;
            }
            int count = rem.compensateDays(finalDays);
            sender.sendMessage(c("&aĐã đền bù &e" + finalDays + " ngày &acho &e" + count + " &angười chơi có rank."));
        });
    }

    // ------------------------------------------------------------------
    // reload
    // ------------------------------------------------------------------
    private void handleReload(CommandSender sender) {
        try {
            plugin.performReload();
            sender.sendMessage(c(msg("reload-success")));
        } catch (Exception e) {
            sender.sendMessage(c(msg("reload-failed")));
            plugin.getLogger().severe("[ZiTopup] Reload error: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // give <player> <package>
    // ------------------------------------------------------------------
    private void handleGive(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(c("&cCách dùng: /aex give <player> <package>"));
            return;
        }
        String targetName = args[1];
        String packageId  = args[2];

        TopupPackage pkg = plugin.getPackageManager().getPackage(packageId);
        if (pkg == null) {
            sender.sendMessage(c(msg("package-not-found").replace("{id}", packageId)));
            return;
        }

        OfflinePlayer target = Bukkit.getOfflinePlayer(targetName);
        UUID uuid = target.getUniqueId();
        // hasPlayedBefore check relies on cache; best-effort
        String resolvedName = target.getName() != null ? target.getName() : targetName;

        // Build and process a transaction
        Transaction tx = new Transaction();
        tx.setId("admin-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        tx.setPlayerUUID(uuid);
        tx.setPlayerName(resolvedName);
        tx.setPackageId(packageId);
        tx.setPaymentAmount(pkg.getPrice());
        tx.setPaymentMethod("admin");
        tx.setStatus(Transaction.STATUS_PENDING);
        tx.setCreatedAt(System.currentTimeMillis());

        TaskHelper.runAsync(plugin, () -> plugin.getTopupManager().processTopup(tx));

        sender.sendMessage(c(msg("admin-give-success")
                .replace("{player}", resolvedName)
                .replace("{package}", pkg.getDisplayName())));
    }

    // ------------------------------------------------------------------
    // addcoins <player> <amount>
    // ------------------------------------------------------------------
    private void handleAddCoins(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(c("&cCách dùng: /aex addcoins <player> <amount>"));
            return;
        }
        double amount;
        try { amount = Double.parseDouble(args[2]); } catch (NumberFormatException e) {
            sender.sendMessage(c(msg("invalid-usage")));
            return;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
        boolean ok = plugin.getTopupManager().addCoinsPublic(
                target.getUniqueId(),
                target.getPlayer(),
                Math.round(amount)
        );
        if (ok) {
            String system = plugin.getConfig().getString("shop.coin-system", "vault");
            sender.sendMessage(c(msg("admin-addcoins-success")
                    .replace("{player}", args[1])
                    .replace("{coins}", numFmt.format(amount))
                    + " &7(system: &e" + system + "&7)"));
        } else {
            sender.sendMessage(c("&cKhông thể cộng coin. Kiểm tra shop.coin-system và hook tương ứng trong config.yml."));
        }
    }

    private void handleManual(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(c("&cCách dùng: /aex manual <player> <package>"));
            return;
        }
        handleGive(sender, new String[]{"give", args[1], args[2]});
    }

    // ------------------------------------------------------------------
    // pending
    // ------------------------------------------------------------------
    private void handlePending(CommandSender sender) {
        List<Transaction> pending = plugin.getDatabaseManager().getPendingTransactions();
        sender.sendMessage(c(msg("admin-pending-header")));
        if (pending.isEmpty()) {
            sender.sendMessage(c(msg("admin-pending-empty")));
        } else {
            for (Transaction t : pending) {
                String date = dateFmt.format(new Date(t.getCreatedAt()));
                sender.sendMessage(c(msg("admin-pending-entry")
                        .replace("{id}",     t.getId())
                        .replace("{player}", t.getPlayerName())
                        .replace("{date}",   date)));
            }
        }
    }

    // ------------------------------------------------------------------
    // process <id>
    // ------------------------------------------------------------------
    private void handleProcess(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(c("&cCách dùng: /aex process <transactionId>"));
            return;
        }
        String id = args[1];
        Transaction tx = plugin.getDatabaseManager().getTransaction(id);
        if (tx == null) {
            sender.sendMessage(c("&cKhông tìm thấy giao dịch &e" + id));
            return;
        }
        if (Transaction.STATUS_COMPLETED.equals(tx.getStatus())) {
            sender.sendMessage(c(msg("topup-already-processed").replace("{transaction_id}", id)));
            return;
        }
        TaskHelper.runAsync(plugin, () -> plugin.getTopupManager().processTopup(tx));
        sender.sendMessage(c(msg("admin-process-success").replace("{id}", id)));
    }

    // ------------------------------------------------------------------
    // history <player>
    // ------------------------------------------------------------------
    private void handleHistory(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(c("&cCách dùng: /aex history <player> [all|pending|completed|failed] [yyyy-MM] [page]"));
            return;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
        String statusFilter = "all";
        String monthFilter = null;
        int page = 1;
        for (int i = 2; i < args.length; i++) {
            String token = args[i].toLowerCase();
            if (token.matches("\\d{4}-\\d{2}")) {
                monthFilter = token;
                continue;
            }
            if (token.matches("\\d+")) {
                page = Math.max(1, Integer.parseInt(token));
                continue;
            }
            if (token.equals("all") || token.equals("pending") || token.equals("completed") || token.equals("failed")) {
                statusFilter = token;
            }
        }

        List<Transaction> history = plugin.getDatabaseManager().getTransactionsByPlayer(target.getUniqueId(), 300);
        final String finalStatusFilter = statusFilter;
        if (!"all".equals(statusFilter)) {
            history = history.stream().filter(t -> finalStatusFilter.equalsIgnoreCase(t.getStatus())).collect(Collectors.toList());
        }
        if (monthFilter != null) {
            final String month = monthFilter;
            history = history.stream().filter(t -> {
                LocalDate d = Instant.ofEpochMilli(t.getCreatedAt()).atZone(ZoneId.systemDefault()).toLocalDate();
                return month.equals(d.format(DateTimeFormatter.ofPattern("yyyy-MM")));
            }).collect(Collectors.toList());
        }

        int pageSize = 10;
        int pages = Math.max(1, (int) Math.ceil((double) history.size() / pageSize));
        int current = Math.max(1, Math.min(page, pages));
        int from = (current - 1) * pageSize;
        int to = Math.min(from + pageSize, history.size());
        List<Transaction> pageItems = history.subList(from, to);

        sender.sendMessage(c("&8&m---&r &6Lịch sử: &e" + args[1] + " &8&m---"));
        sender.sendMessage(c(" &7Bộ lọc: &e" + statusFilter + (monthFilter != null ? " &7| Tháng: &e" + monthFilter : "")));
        if (pageItems.isEmpty()) {
            sender.sendMessage(c(msg("history-empty")));
        } else {
            for (Transaction t : pageItems) {
                String date = dateFmt.format(new Date(t.getCreatedAt()));
                sender.sendMessage(c("&7" + date + " &8| &e" + t.getPackageId()
                        + " &8| &a+" + numFmt.format(t.getTotalAmount()) + " xu"
                        + " &8| &f" + t.getStatus()));
            }
        }
        sender.sendMessage(c(" &7Trang: &e" + current + "/" + pages));
    }

    private void handleTransaction(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(c("&cCách dùng: /aex transaction <id>"));
            return;
        }
        Transaction tx = plugin.getDatabaseManager().getTransaction(args[1]);
        if (tx == null) {
            sender.sendMessage(c("&cKhông tìm thấy giao dịch &e" + args[1]));
            return;
        }
        sender.sendMessage(c("&8&m---&r &6Chi tiết giao dịch &e" + tx.getId() + " &8&m---"));
        sender.sendMessage(c(" &7Player: &f" + tx.getPlayerName()));
        sender.sendMessage(c(" &7Package: &f" + tx.getPackageId()));
        sender.sendMessage(c(" &7Status: &f" + tx.getStatus()));
        sender.sendMessage(c(" &7Amount: &f" + numFmt.format(tx.getPaymentAmount()) + "₫"));
        sender.sendMessage(c(" &7Method: &f" + tx.getPaymentMethod()));
        sender.sendMessage(c(" &7Payment Content: &f" + (tx.getPaymentContent() == null ? "-" : tx.getPaymentContent())));
        sender.sendMessage(c(" &7Gateway Txn: &f" + (tx.getExternalId() == null ? "-" : tx.getExternalId())));
        sender.sendMessage(c(" &7Created: &f" + dateFmt.format(new Date(tx.getCreatedAt()))));
        if (tx.getCompletedAt() > 0) {
            sender.sendMessage(c(" &7Completed: &f" + dateFmt.format(new Date(tx.getCompletedAt()))));
        }
    }

    private void handleClearData(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(c("&cCách dùng: /aex cleardata <player|all>"));
            return;
        }
        if (!(sender instanceof org.bukkit.entity.Player p)) {
            sender.sendMessage(c("&cLệnh này chỉ dùng trong game để bảo mật xác nhận."));
            return;
        }

        String target = args[1];
        String token = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        PendingConfirmAction action = "all".equalsIgnoreCase(target)
                ? PendingConfirmAction.clearAll(token)
                : PendingConfirmAction.clearPlayer(token, target);
        pendingConfirms.put(p.getUniqueId(), action);

        sender.sendMessage(c("&eXác nhận xoá dữ liệu bằng lệnh: &f/aex confirm " + token));
        sender.sendMessage(c("&7Lưu ý: token hết hạn sau 60 giây."));
    }

    private void handleConfirm(CommandSender sender, String[] args) {
        if (!(sender instanceof org.bukkit.entity.Player p)) {
            sender.sendMessage(c("&cLệnh này chỉ dùng trong game."));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(c("&cCách dùng: /aex confirm <token>"));
            return;
        }
        PendingConfirmAction action = pendingConfirms.remove(p.getUniqueId());
        if (action == null || action.isExpired()) {
            sender.sendMessage(c("&cKhông có tác vụ xác nhận hợp lệ hoặc token đã hết hạn."));
            return;
        }
        if (!action.token.equalsIgnoreCase(args[1])) {
            sender.sendMessage(c("&cToken không đúng."));
            return;
        }

        if (action.all) {
            plugin.getDatabaseManager().deleteAllData();
            sender.sendMessage(c("&aĐã xoá toàn bộ dữ liệu topup."));
            return;
        }

        OfflinePlayer target = Bukkit.getOfflinePlayer(action.playerName);
        plugin.getDatabaseManager().deletePlayerData(target.getUniqueId());
        sender.sendMessage(c("&aĐã xoá dữ liệu topup của &e" + action.playerName));
    }

    // ------------------------------------------------------------------
    // top
    // ------------------------------------------------------------------
    private void handleTop(CommandSender sender, String[] args) {
        String period = args.length >= 2 ? args[1].toLowerCase() : "alltime";
        int limit = plugin.getConfig().getInt("top-limit", 10);
        var top = plugin.getDatabaseManager().getTopPlayers(period, limit);
        sender.sendMessage(c("&8&m---&r &6Top Nạp &e" + period + " &8&m---"));
        for (int i = 0; i < top.size(); i++) {
            var e = top.get(i);
            long amt = switch (period) {
                case "daily"   -> e.getDailyTopup();
                case "weekly"  -> e.getWeeklyTopup();
                case "monthly" -> e.getMonthlyTopup();
                default        -> e.getTotalTopup();
            };
            sender.sendMessage(c(" &e#" + (i+1) + " &f" + e.getPlayerName()
                    + " &7- &a" + numFmt.format(amt) + "₫"));
        }
    }

    // ------------------------------------------------------------------
    // promo
    // ------------------------------------------------------------------
    private void handlePromo(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(c("&cCách dùng: /aex promo <list|enable|disable> [id]"));
            return;
        }
        switch (args[1].toLowerCase()) {
            case "list" -> {
                sender.sendMessage(c("&8&m---&r &6Promos &8&m---"));
                for (PromoSchedule p : plugin.getPromoManager().getAllPromos()) {
                    sender.sendMessage(c(" &e" + p.getId() + " &8- &f" + p.getDisplayName()
                            + " &7(+" + p.getBonusPercent() + "%) "
                            + (p.isEnabled() ? "&aBật" : "&cTắt")
                            + (p.isActiveNow() ? " &6★ ĐANG CHẠY" : "")));
                }
            }
            case "enable" -> {
                if (args.length < 3) { sender.sendMessage(c("&cThiếu id promo!")); return; }
                plugin.getPromoManager().setPromoEnabled(args[2], true);
                sender.sendMessage(c(msg("admin-promo-enabled").replace("{id}", args[2])));
            }
            case "disable" -> {
                if (args.length < 3) { sender.sendMessage(c("&cThiếu id promo!")); return; }
                plugin.getPromoManager().setPromoEnabled(args[2], false);
                sender.sendMessage(c(msg("admin-promo-disabled").replace("{id}", args[2])));
            }
            default -> sender.sendMessage(c("&cCách dùng: /aex promo <list|enable|disable> [id]"));
        }
    }

    // ------------------------------------------------------------------
    // milestone check <player>
    // ------------------------------------------------------------------
    private void handleMilestone(CommandSender sender, String[] args) {
        if (args.length < 3 || !args[1].equalsIgnoreCase("check")) {
            sender.sendMessage(c("&cCách dùng: /aex milestone check <player>"));
            return;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[2]);
        var data = plugin.getDatabaseManager().getOrCreatePlayerData(target.getUniqueId(), args[2]);
        sender.sendMessage(c("&8&m---&r &6Milestones: &e" + args[2] + " &8&m---"));
        sender.sendMessage(c(" &7Tổng: &e" + numFmt.format(data.getTotalTopup()) + "₫"
                + "  Tuần: &e" + numFmt.format(data.getWeeklyTopup()) + "₫"
                + "  Tháng: &e" + numFmt.format(data.getMonthlyTopup()) + "₫"));
        for (var m : plugin.getRewardManager().getAllMilestones()) {
            boolean done = data.hasClaimed(m.getId());
            sender.sendMessage(c(" " + (done ? "&a✔" : "&e○")
                    + " [" + m.getType() + "] &f" + m.getDisplayName()
                    + " &7(" + numFmt.format(m.getThreshold()) + "₫)"));
        }
    }

    // ------------------------------------------------------------------
    // createqr <player> <content…>
    // ------------------------------------------------------------------
    private void handleCreateQR(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(c("&cCách dùng: /aex createqr <player> <content>"));
            return;
        }
        var target = Bukkit.getPlayer(args[1]);
        if (target == null) {
            sender.sendMessage(c(msg("player-not-found").replace("{player}", args[1])));
            return;
        }
        String content = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
        int mapId = plugin.getQrMapManager().createQRMap(target, content);
        if (mapId >= 0) {
            sender.sendMessage(c(msg("qr-given").replace("{player}", target.getName())));
            target.sendMessage(c(msg("qr-created")
                    .replace("{url}",   content)
                    .replace("{mapid}", String.valueOf(mapId))));
        } else {
            sender.sendMessage(c(msg("qr-error").replace("{error}", "Xem console để biết chi tiết")));
        }
    }

    // ------------------------------------------------------------------
    // packages
    // ------------------------------------------------------------------
    private void handlePackages(CommandSender sender) {
        sender.sendMessage(c("&8&m---&r &6Tất cả gói nạp &8&m---"));
        for (TopupPackage p : plugin.getPackageManager().getAllPackages()) {
            sender.sendMessage(c(" &e" + p.getId() + " &8| &f" + p.getDisplayName()
                    + " &7| &e" + numFmt.format(p.getPrice()) + "₫"
                    + " &7| " + (p.isEnabled() ? "&aBật" : "&cTắt")));
        }
    }

    // ------------------------------------------------------------------
    // Help
    // ------------------------------------------------------------------
    private void sendHelp(CommandSender sender, String label) {
        sender.sendMessage(c("&8&m===&r &6&lZiTopup Admin &8&m==="));
        sender.sendMessage(c("  &e/" + label + " reload"));
        sender.sendMessage(c("  &e/" + label + " give <player> <package>"));
        sender.sendMessage(c("  &e/" + label + " manual <player> <package>"));
        sender.sendMessage(c("  &e/" + label + " addcoins <player> <amount>"));
        sender.sendMessage(c("  &e/" + label + " pending"));
        sender.sendMessage(c("  &e/" + label + " process <id>"));
        sender.sendMessage(c("  &e/" + label + " history <player> [status] [yyyy-MM] [page]"));
        sender.sendMessage(c("  &e/" + label + " transaction <id>"));
        sender.sendMessage(c("  &e/" + label + " top [daily|weekly|monthly|alltime]"));
        sender.sendMessage(c("  &e/" + label + " resetdaily / resetweekly / resetmonthly"));
        sender.sendMessage(c("  &e/" + label + " cleardata <player|all>"));
        sender.sendMessage(c("  &e/" + label + " confirm <token>"));
        sender.sendMessage(c("  &e/" + label + " promo list|enable|disable [id]"));
        sender.sendMessage(c("  &e/" + label + " milestone check <player>"));
        sender.sendMessage(c("  &e/" + label + " createqr <player> <content>"));
        sender.sendMessage(c("  &e/" + label + " packages"));
        sender.sendMessage(c("  &e/" + label + " removefly <player>"));
        sender.sendMessage(c("  &e/" + label + " removerank <player>"));
        sender.sendMessage(c("  &e/" + label + " addtime <player> <days>"));
        sender.sendMessage(c("  &e/" + label + " check <player>"));
    }

    // ------------------------------------------------------------------
    // Tab completion
    // ------------------------------------------------------------------
    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission("zitopup.admin")) return List.of();
        List<String> result = new ArrayList<>();
        if (args.length == 1) {
            result.addAll(List.of("reload","give","manual","addcoins","pending","process",
                    "history","transaction","top","resetdaily","resetweekly","resetmonthly","cleardata","confirm",
                    "promo","milestone","createqr","packages","denbu","removefly","removerank","addtime","check"));
        } else if (args.length == 2) {
            switch (args[0].toLowerCase()) {
                case "give", "manual", "addcoins", "history", "cleardata",
                     "createqr", "milestone", "removefly", "removerank", "addtime", "check" ->
                        Bukkit.getOnlinePlayers().stream()
                                .map(p -> p.getName()).forEach(result::add);
                case "process", "transaction" ->
                        plugin.getDatabaseManager().getPendingTransactions()
                                .stream().map(Transaction::getId).forEach(result::add);
                case "top" ->
                        result.addAll(List.of("daily","weekly","monthly","alltime"));
                case "promo" ->
                        result.addAll(List.of("list","enable","disable"));
                case "confirm" -> {
                    if (sender instanceof org.bukkit.entity.Player p) {
                        PendingConfirmAction action = pendingConfirms.get(p.getUniqueId());
                        if (action != null && !action.isExpired()) result.add(action.token);
                    }
                }
            }
        } else if (args.length == 3) {
            switch (args[0].toLowerCase()) {
                case "give", "manual" ->
                        plugin.getPackageManager().getAllPackages()
                                .stream().map(TopupPackage::getId).forEach(result::add);
                case "promo" ->
                        plugin.getPromoManager().getAllPromos()
                                .stream().map(PromoSchedule::getId).forEach(result::add);
                case "history" -> result.addAll(List.of("all", "pending", "completed", "failed"));
            }
        } else if (args.length == 4 && args[0].equalsIgnoreCase("history")) {
            LocalDate now = LocalDate.now();
            result.add(now.format(DateTimeFormatter.ofPattern("yyyy-MM")));
            result.add(now.minusMonths(1).format(DateTimeFormatter.ofPattern("yyyy-MM")));
        }
        String prefix = args[args.length - 1].toLowerCase();
        return result.stream().filter(s -> s.toLowerCase().startsWith(prefix)).toList();
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------
    private String msg(String key) { return plugin.getMessageUtil().get(key); }
    private String c(String s)     { return com.zitopup.utils.MessageUtil.color(s); }

    private static final class PendingConfirmAction {
        private final boolean all;
        private final String playerName;
        private final String token;
        private final long createdAt;

        private PendingConfirmAction(boolean all, String playerName, String token) {
            this.all = all;
            this.playerName = playerName;
            this.token = token;
            this.createdAt = System.currentTimeMillis();
        }

        private static PendingConfirmAction clearAll(String token) {
            return new PendingConfirmAction(true, null, token);
        }

        private static PendingConfirmAction clearPlayer(String token, String playerName) {
            return new PendingConfirmAction(false, playerName, token);
        }

        private boolean isExpired() {
            return System.currentTimeMillis() - createdAt > 60_000L;
        }
    }
}
