package com.zitopup.managers;

import com.zitopup.ZiTopup;
import com.zitopup.managers.RankExpiryManager.RankExpiry;
import com.zitopup.models.PlayerTopupData;
import com.zitopup.models.TopupPackage;
import com.zitopup.utils.MessageUtil;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.text.DecimalFormat;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages all GUI menus for the /ex command system.
 *
 * <p>Menu hierarchy:
 * <ul>
 *   <li>Main Menu → Rank / Fly / Bank / Card sub-menus</li>
 *   <li>Card sub-menu → Telco sub-menu → Chat input for serial + code</li>
 * </ul>
 *
 * <p>All menus use 4 rows (36 slots). Bottom-left corner shows a player head
 * with current top position, coin balance, and remaining fly time.
 */
public class TopupMenuManager implements Listener {

    private final ZiTopup plugin;
    private final DecimalFormat numFmt;

    // ── Slot layout (4 rows = 36 slots) ────────────────────────────────
    private static final int SIZE = 36;

    // Main menu feature slots (row 1)
    private static final int SLOT_MAIN_RANK = 10;
    private static final int SLOT_MAIN_FLY  = 12;
    private static final int SLOT_MAIN_BANK = 14;
    private static final int SLOT_MAIN_CARD = 16;
    private static final int SLOT_MAIN_MILESTONE = 18;

    // Sub-menu content slots (rows 0-1, center 7 each = 14 total)
    private static final int[] CONTENT_SLOTS = {1, 2, 3, 4, 5, 6, 7, 10, 11, 12, 13, 14, 15, 16};

    // Bottom row navigation
    private static final int SLOT_HEAD       = 27; // bottom-left: player head
    private static final int SLOT_BACK       = 28; // back arrow
    private static final int SLOT_AUTORENEW  = 29; // auto-renew toggle (shown in RANK and MAIN)
    private static final int SLOT_CLOSE      = 31; // close button
    private static final int SLOT_PREV_PAGE  = 34;
    private static final int SLOT_NEXT_PAGE  = 35;

    private static final int MILESTONE_SIZE = 27;
    private static final int MILESTONE_SLOT_BACK = 22;
    private static final int MILESTONE_SLOT_CLOSE = 26;

    // ── Payment select menu (3 rows = 27 slots) — PE/mobile friendly ────
    private static final int PAY_SIZE       = 27;
    private static final int PAY_SLOT_PKG   =  4; // package info (top center)
    private static final int PAY_SLOT_BANK  = 11; // bank payment button
    private static final int PAY_SLOT_COIN  = 15; // coin payment button
    private static final int PAY_SLOT_HEAD  = 18; // player head
    private static final int PAY_SLOT_BACK  = 19; // back arrow
    private static final int PAY_SLOT_CLOSE = 22; // close button

    // ── Card chat input state ──────────────────────────────────────────
    private final Map<UUID, CardInputState> pendingCardInput = new ConcurrentHashMap<>();

    public TopupMenuManager(ZiTopup plugin) {
        this.plugin = plugin;
        this.numFmt = new DecimalFormat(plugin.getConfig().getString("format.number-format", "#,###"));
    }

    // ==================================================================
    //  Open menus
    // ==================================================================

    public void openMainMenu(Player player) {
        MenuHolder holder = new MenuHolder(MenuType.MAIN, 1, 1);
        Inventory inv = Bukkit.createInventory(holder, SIZE, c("&6&lZiTopup"));
        holder.inventory = inv;

        // ── Filler glass panes ────
        ItemStack filler = createFiller();
        for (int i = 0; i < SIZE; i++) inv.setItem(i, filler);

        // ── Feature buttons ────
        inv.setItem(SLOT_MAIN_RANK, createMenuItem(Material.EMERALD_BLOCK,
                "&a&lMua Rank",
                "&7Xem và mua các gói rank.",
                "&7Thanh toán bằng &fngân hàng &7hoặc &fcoin&7."));

        inv.setItem(SLOT_MAIN_FLY, createMenuItem(Material.FEATHER,
                "&b&lMua Fly",
                "&7Xem và mua gói bay.",
                "&7Thanh toán bằng &fngân hàng &7hoặc &fcoin&7."));

        inv.setItem(SLOT_MAIN_BANK, createMenuItem(Material.GOLD_INGOT,
                "&e&lNạp Coin (Bank)",
                "&7Nạp xu qua chuyển khoản ngân hàng.",
                "&7Hỗ trợ QR code tự động."));

        inv.setItem(SLOT_MAIN_CARD, createMenuItem(Material.NAME_TAG,
                "&d&lNạp Coin (Thẻ cào)",
                "&7Nạp xu bằng thẻ cào điện thoại.",
                "&7Hỗ trợ Viettel, Mobi, Vina..."));

        // Thêm nút mốc nạp
        inv.setItem(SLOT_MAIN_MILESTONE, createMenuItem(Material.BEACON,
            "&6&lMốc Nạp",
            "&7Xem các mốc nạp và phần thưởng."));

        // ── Player head ────
        inv.setItem(SLOT_HEAD, createPlayerHead(player));

        // ── Auto-renew toggle ────
        inv.setItem(SLOT_AUTORENEW, createAutoRenewToggle(player));

        // ── Close button ────
        inv.setItem(SLOT_CLOSE, createNavItem(Material.BARRIER, "&c&lĐóng"));

        player.openInventory(inv);
    }

    public void openRankMenu(Player player) {
        List<TopupPackage> pkgs = plugin.getPackageManager().getEnabledPackages();
        openSubMenu(player, MenuType.RANK, pkgs, "&6&lGói Rank", 1);
    }

    public void openFlyMenu(Player player) {
        List<TopupPackage> pkgs = plugin.getShopManager().getEnabledFlyPackages();
        openSubMenu(player, MenuType.FLY, pkgs, "&b&lGói Fly", 1);
    }

    public void openBankMenu(Player player) {
        List<TopupPackage> pkgs = plugin.getCoinManager().getEnabledBankPackages();
        openSubMenu(player, MenuType.BANK, pkgs, "&e&lNạp Coin (Bank)", 1);
    }

    public void openCardPriceMenu(Player player) {
        CardPaymentManager cardMgr = plugin.getCardPaymentManager();
        if (cardMgr == null || !cardMgr.isEnabled()) {
            player.sendMessage(c("&cNạp thẻ cào chưa được bật. Liên hệ admin."));
            return;
        }
        List<TopupPackage> pkgs = plugin.getCoinManager().getEnabledCardPackages();
        openSubMenu(player, MenuType.CARD_PRICE, pkgs, "&d&lNạp Coin (Thẻ cào)", 1);
    }

    public void openCardTelcoMenu(Player player, long denomination, String pkgId) {
        CardPaymentManager cardMgr = plugin.getCardPaymentManager();
        if (cardMgr == null) return;

        List<String> telcos = cardMgr.getEnabledTelcos();
        if (telcos.isEmpty()) {
            player.sendMessage(c("&cKhông có nhà mạng nào được bật."));
            return;
        }

        MenuHolder holder = new MenuHolder(MenuType.CARD_TELCO, 1, 1);
        holder.extraData = denomination + ":" + pkgId;
        Inventory inv = Bukkit.createInventory(holder, SIZE,
                c("&d&lChọn nhà mạng - " + numFmt.format(denomination) + "₫"));
        holder.inventory = inv;

        ItemStack filler = createFiller();
        for (int i = 0; i < SIZE; i++) inv.setItem(i, filler);

        // Place telcos in row 1 center
        int[] telcoSlots = {10, 11, 12, 13, 14, 15, 16};
        for (int i = 0; i < telcos.size() && i < telcoSlots.length; i++) {
            String telco = telcos.get(i);
            inv.setItem(telcoSlots[i], createTelcoItem(telco));
            holder.slotData.put(telcoSlots[i], telco);
        }

        inv.setItem(SLOT_HEAD, createPlayerHead(player));
        inv.setItem(SLOT_BACK, createNavItem(Material.ARROW, "&e&l◄ Quay lại"));
        inv.setItem(SLOT_CLOSE, createNavItem(Material.BARRIER, "&c&lĐóng"));

        player.openInventory(inv);
    }

    // ==================================================================
    //  Sub-menu builder
    // ==================================================================

    private void openSubMenu(Player player, MenuType type, List<TopupPackage> pkgs, String title, int requestedPage) {
        if (pkgs.isEmpty()) {
            player.sendMessage(c("&cKhông có gói nào khả dụng."));
            return;
        }

        int pages = Math.max(1, (int) Math.ceil((double) pkgs.size() / CONTENT_SLOTS.length));
        int page = Math.max(1, Math.min(requestedPage, pages));
        int from = (page - 1) * CONTENT_SLOTS.length;
        int to = Math.min(from + CONTENT_SLOTS.length, pkgs.size());

        String pageInfo = pages > 1 ? " &7(" + page + "/" + pages + ")" : "";
        MenuHolder holder = new MenuHolder(type, page, pages);
        Inventory inv = Bukkit.createInventory(holder, SIZE, c(title + pageInfo));
        holder.inventory = inv;

        ItemStack filler = createFiller();
        for (int i = 0; i < SIZE; i++) inv.setItem(i, filler);

        int promoBonus = plugin.getPromoManager().getActiveBonusPercent();
        for (int i = from; i < to; i++) {
            TopupPackage pkg = pkgs.get(i);
            int slot = CONTENT_SLOTS[i - from];
            inv.setItem(slot, createPackageItem(type, pkg, promoBonus, player));
            holder.slotData.put(slot, pkg.getId());
        }

        inv.setItem(SLOT_HEAD, createPlayerHead(player));
        inv.setItem(SLOT_BACK, createNavItem(Material.ARROW, "&e&l◄ Quay lại"));
        inv.setItem(SLOT_CLOSE, createNavItem(Material.BARRIER, "&c&lĐóng"));

        // Show auto-renew toggle in RANK menu
        if (type == MenuType.RANK) {
            inv.setItem(SLOT_AUTORENEW, createAutoRenewToggle(player));
        }

        if (pages > 1 && page > 1) {
            inv.setItem(SLOT_PREV_PAGE, createNavItem(Material.ARROW, "&a&l◀ Trang trước"));
        }
        if (pages > 1 && page < pages) {
            inv.setItem(SLOT_NEXT_PAGE, createNavItem(Material.ARROW, "&a&lTrang sau ▶"));
        }

        player.openInventory(inv);
    }

    // ==================================================================
    //  Click handler
    // ==================================================================

    @EventHandler(ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Inventory topInventory = event.getView().getTopInventory();
        if (!(topInventory.getHolder() instanceof MenuHolder holder)) return;

        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= topInventory.getSize()) return;

        // ── Auto-renew toggle ────
        if (slot == SLOT_AUTORENEW && (holder.type == MenuType.MAIN || holder.type == MenuType.RANK)) {
            boolean newState = plugin.getRankExpiryManager().toggleAutoRenew(player.getUniqueId());
            player.sendMessage(c(newState
                    ? plugin.getMessageUtil().get("auto-renew-enabled")
                    : plugin.getMessageUtil().get("auto-renew-disabled")));
            // Refresh the current menu
            if (holder.type == MenuType.MAIN) openMainMenu(player);
            else openRankMenu(player);
            return;
        }

        // ── PAY_SELECT: chọn hình thức thanh toán (PE/mobile friendly) ────
        if (holder.type == MenuType.PAY_SELECT) {
            if (slot == PAY_SLOT_CLOSE) { player.closeInventory(); return; }
            String extra = holder.extraData; // "RANK:pkgId" or "FLY:pkgId"
            if (extra == null) return;
            String[] pts = extra.split(":", 2);
            MenuType parent = MenuType.valueOf(pts[0]);
            String pkgId = pts[1];
            if (slot == PAY_SLOT_BACK) {
                switch (parent) {
                    case RANK:
                        openRankMenu(player);
                        break;
                    case FLY:
                        openFlyMenu(player);
                        break;
                    default:
                        openMainMenu(player);
                        break;
                }
                return;
            }
            if (slot == PAY_SLOT_BANK) {
                player.closeInventory();
                switch (parent) {
                    case RANK:
                        player.performCommand("ex rank " + pkgId);
                        break;
                    case FLY:
                        player.performCommand("ex fly " + pkgId);
                        break;
                    default:
                        break;
                }
            } else if (slot == PAY_SLOT_COIN) {
                player.closeInventory();
                switch (parent) {
                    case RANK:
                        player.performCommand("ex rank " + pkgId + " coin");
                        break;
                    case FLY:
                        player.performCommand("ex fly " + pkgId + " coin");
                        break;
                    default:
                        break;
                }
            }
            return;
        }

        // ── Main menu clicks ────
        if (holder.type == MenuType.MAIN) {
            if (slot == SLOT_CLOSE) {
                player.closeInventory();
                return;
            }
            switch (slot) {
                case SLOT_MAIN_RANK:
                    openRankMenu(player);
                    break;
                case SLOT_MAIN_FLY:
                    openFlyMenu(player);
                    break;
                case SLOT_MAIN_BANK:
                    openBankMenu(player);
                    break;
                case SLOT_MAIN_CARD:
                    openCardPriceMenu(player);
                    break;
                case SLOT_MAIN_MILESTONE:
                    openMilestoneMenu(player);
                    break;
                default:
                    break;
            }
            return;
        }

        // ── Rank/Fly/Bank/Card list menus ────
        if (holder.type == MenuType.RANK || holder.type == MenuType.FLY
                || holder.type == MenuType.BANK || holder.type == MenuType.CARD_PRICE) {
            if (slot == SLOT_CLOSE) {
                player.closeInventory();
                return;
            }
            if (slot == SLOT_BACK) {
                openMainMenu(player);
                return;
            }
            if (slot == SLOT_PREV_PAGE && holder.page > 1) {
                reopenSubMenuPage(player, holder.type, holder.page - 1);
                return;
            }
            if (slot == SLOT_NEXT_PAGE && holder.page < holder.pages) {
                reopenSubMenuPage(player, holder.type, holder.page + 1);
                return;
            }

            String pkgId = holder.slotData.get(slot);
            if (pkgId == null) return;

            switch (holder.type) {
                case RANK:
                case FLY:
                    openPaymentSelectMenu(player, holder.type, pkgId);
                    return;
                case BANK:
                    player.closeInventory();
                    player.performCommand("ex bank " + pkgId);
                    return;
                case CARD_PRICE: {
                    TopupPackage pkg = plugin.getCoinManager().getCardPackage(pkgId);
                    if (pkg == null) {
                        player.sendMessage(c("&cKhông tìm thấy gói thẻ cào."));
                        return;
                    }
                    openCardTelcoMenu(player, (long) pkg.getPrice(), pkgId);
                    return;
                }
                default:
                    return;
            }
        }

        // ── Card telco menu ────
        if (holder.type == MenuType.CARD_TELCO) {
            if (slot == SLOT_CLOSE) {
                player.closeInventory();
                return;
            }
            if (slot == SLOT_BACK) {
                openCardPriceMenu(player);
                return;
            }

            String telco = holder.slotData.get(slot);
            String extra = holder.extraData;
            if (telco == null || extra == null || !extra.contains(":")) return;

            String[] parts = extra.split(":", 2);
            long denomination;
            try {
                denomination = Long.parseLong(parts[0]);
            } catch (NumberFormatException ignored) {
                player.sendMessage(c("&cDữ liệu gói không hợp lệ. Vui lòng thử lại."));
                return;
            }

            player.closeInventory();
            startCardChatInput(player, denomination, telco, parts[1]);
            return;
        }

        // ── Milestone menu ────
        if (holder.type == MenuType.MILESTONE) {
            if (slot == MILESTONE_SLOT_CLOSE) {
                player.closeInventory();
                return;
            }
            if (slot == MILESTONE_SLOT_BACK) {
                openMainMenu(player);
            }
        }

    }

    private void reopenSubMenuPage(Player player, MenuType type, int page) {
        switch (type) {
            case RANK -> openSubMenu(player, MenuType.RANK, plugin.getPackageManager().getEnabledPackages(), "&6&lGói Rank", page);
            case FLY -> openSubMenu(player, MenuType.FLY, plugin.getShopManager().getEnabledFlyPackages(), "&b&lGói Fly", page);
            case BANK -> openSubMenu(player, MenuType.BANK, plugin.getCoinManager().getEnabledBankPackages(), "&e&lNạp Coin (Bank)", page);
            case CARD_PRICE -> openSubMenu(player, MenuType.CARD_PRICE, plugin.getCoinManager().getEnabledCardPackages(), "&d&lNạp Coin (Thẻ cào)", page);
            default -> {
            }
        }
    }
    // ==================================================================
    //  Milestone menu
    // ==================================================================

    public void openMilestoneMenu(Player player) {
        List<com.zitopup.models.Milestone> milestones = plugin.getRewardManager().getAllMilestones();
        if (milestones.isEmpty()) {
            player.sendMessage(c("&cKhông có mốc nạp nào khả dụng."));
            return;
        }
        MenuHolder holder = new MenuHolder(MenuType.MILESTONE, 1, 1);
        Inventory inv = Bukkit.createInventory(holder, MILESTONE_SIZE, c("&6&lMốc Nạp &7- Phần thưởng"));
        holder.inventory = inv;
        ItemStack filler = createFiller();
        for (int i = 0; i < MILESTONE_SIZE; i++) inv.setItem(i, filler);

        int slot = 10;
        for (com.zitopup.models.Milestone m : milestones) {
            ItemStack item = new ItemStack(Material.CHEST);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(c("&e" + m.getDisplayName() + " &7- &6" + numFmt.format(m.getThreshold()) + "₫"));
                List<String> lore = new ArrayList<>();
                if (m.getNote() != null && !m.getNote().isEmpty()) {
                    lore.add(c("&7Phần thưởng:"));
                    for (String note : m.getNote()) {
                        lore.add(c("  &f- " + note));
                    }
                }
                meta.setLore(lore);
                item.setItemMeta(meta);
            }
            if (slot < MILESTONE_SIZE) inv.setItem(slot++, item);
        }
        inv.setItem(MILESTONE_SLOT_BACK, createNavItem(Material.ARROW, "&e&l◄ Quay lại"));
        inv.setItem(MILESTONE_SLOT_CLOSE, createNavItem(Material.BARRIER, "&c&lĐóng"));
        player.openInventory(inv);
    }


    // ==================================================================
    //  Payment select menu (PE/mobile friendly)
    // ==================================================================

    public void openPaymentSelectMenu(Player player, MenuType parentType, String packageId) {
        TopupPackage pkg = switch (parentType) {
            case RANK -> plugin.getPackageManager().getPackage(packageId);
            case FLY  -> plugin.getShopManager().getFlyPackage(packageId);
            default   -> null;
        };
        if (pkg == null) return;

        // Detect renewal (player already owns this exact rank via LP)
        String trackName = plugin.getConfig().getString("luckperms.track", "rank");
        boolean isRenewal = parentType == MenuType.RANK && pkg.getRankName() != null
                && pkg.getRankName().equalsIgnoreCase(
                    plugin.getLuckPermsHook().getCurrentRankInTrack(player.getUniqueId(), trackName));

        // Nếu renewable=false và player đang có rank này → không cho mua lại
        if (parentType == MenuType.RANK && !pkg.isRenewable() && isRenewal) {
            player.closeInventory();
            player.sendMessage(c("&cGói &e" + pkg.getDisplayName()
                    + " &ckhông hỗ trợ mua lại. Bạn đang sở hữu rank này vĩnh viễn."));
            return;
        }

        double bankPrice = isRenewal ? pkg.getEffectiveRenewalBankPrice() : pkg.getBankPrice();
        long   coinPrice = isRenewal ? pkg.getEffectiveRenewalCoinPrice() : pkg.getCoinPrice();

        MenuHolder holder = new MenuHolder(MenuType.PAY_SELECT, 1, 1);
        holder.extraData = parentType.name() + ":" + packageId;
        Inventory inv = Bukkit.createInventory(holder, PAY_SIZE,
                c("&e&l" + pkg.getDisplayName() + " &7— Chọn thanh toán"));
        holder.inventory = inv;

        ItemStack filler = createFiller();
        for (int i = 0; i < PAY_SIZE; i++) inv.setItem(i, filler);

        // Package info at top center
        int promoBonus = plugin.getPromoManager().getActiveBonusPercent();
        inv.setItem(PAY_SLOT_PKG, createPackageItem(parentType, pkg, promoBonus, player));

        // ── Bank button ────
        ItemStack bankBtn;
        if (bankPrice > 0) {
            bankBtn = new ItemStack(Material.GOLD_INGOT);
            ItemMeta m = bankBtn.getItemMeta();
            if (m != null) {
                m.setDisplayName(c("&6&l🏦 Ngân hàng / QR"));
                m.setLore(List.of(
                    c("&7Giá: &a" + numFmt.format((long) bankPrice) + "₫"),
                    c("&7Quét QR hoặc chuyển khoản."),
                    c(""),
                    c("&e▶ Click để thanh toán")
                ));
                bankBtn.setItemMeta(m);
            }
        } else {
            bankBtn = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
            ItemMeta m = bankBtn.getItemMeta();
            if (m != null) {
                m.setDisplayName(c("&8Ngân hàng"));
                m.setLore(List.of(c("&cKhông hỗ trợ thanh toán này")));
                bankBtn.setItemMeta(m);
            }
        }

        // ── Coin button ────
        ItemStack coinBtn;
        if (coinPrice > 0) {
            long balance = plugin.getTopupManager().getPlayerCoinBalance(player.getUniqueId(), player);
            boolean canAfford = balance >= coinPrice;
            coinBtn = new ItemStack(Material.SUNFLOWER);
            ItemMeta m = coinBtn.getItemMeta();
            if (m != null) {
                m.setDisplayName(c("&e&l🪙 Xu in-game"));
                m.setLore(List.of(
                    c("&7Giá: &a" + numFmt.format(coinPrice) + " xu"),
                    c("&7Số dư: " + (canAfford ? "&a" : "&c") + numFmt.format(balance) + " xu"),
                    c(""),
                    c(canAfford ? "&e▶ Click để thanh toán" : "&c✗ Không đủ xu")
                ));
                coinBtn.setItemMeta(m);
            }
        } else {
            coinBtn = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
            ItemMeta m = coinBtn.getItemMeta();
            if (m != null) {
                m.setDisplayName(c("&8Xu in-game"));
                m.setLore(List.of(c("&cKhông hỗ trợ thanh toán này")));
                coinBtn.setItemMeta(m);
            }
        }

        inv.setItem(PAY_SLOT_BANK, bankBtn);
        inv.setItem(PAY_SLOT_COIN, coinBtn);
        inv.setItem(PAY_SLOT_HEAD, createPlayerHead(player));
        inv.setItem(PAY_SLOT_BACK,  createNavItem(Material.ARROW,   "&e&l◄ Quay lại"));
        inv.setItem(PAY_SLOT_CLOSE, createNavItem(Material.BARRIER,  "&c&lĐóng"));

        player.openInventory(inv);
    }

    // ==================================================================
    //  Card chat input
    // ==================================================================

    private void startCardChatInput(Player player, long denomination, String telco, String pkgId) {
        pendingCardInput.put(player.getUniqueId(),
                new CardInputState(denomination, telco, pkgId, System.currentTimeMillis()));

        player.sendMessage(c(""));
        player.sendMessage(c("&6&l══════ Nhập thông tin thẻ cào ══════"));
        player.sendMessage(c("&7Nhà mạng: &e" + telco + " &7| Mệnh giá: &e" + numFmt.format(denomination) + "₫"));
        player.sendMessage(c(""));
        player.sendMessage(c("&eNhập &fserial &evà &fmã thẻ &ecách nhau bằng dấu cách:"));
        player.sendMessage(c("&f  <serial> <mã thẻ>"));
        player.sendMessage(c(""));
        player.sendMessage(c("&7Ví dụ: &f10001234567890 123456789012345"));
        player.sendMessage(c("&7Gõ &chuy &7để hủy."));
        player.sendMessage(c("&6&l════════════════════════════════"));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        CardInputState state = pendingCardInput.get(player.getUniqueId());
        if (state == null) return;

        event.setCancelled(true);

        String message = PlainTextComponentSerializer.plainText()
                .serialize(event.originalMessage()).trim();

        // Timeout check (5 minutes)
        if (System.currentTimeMillis() - state.startedAt > 300_000L) {
            pendingCardInput.remove(player.getUniqueId());
            Bukkit.getScheduler().runTask(plugin, () ->
                    player.sendMessage(c("&cĐã hết thời gian nhập thẻ. Vui lòng thử lại.")));
            return;
        }

        // Cancel
        if (message.equalsIgnoreCase("huy") || message.equalsIgnoreCase("cancel")) {
            pendingCardInput.remove(player.getUniqueId());
            Bukkit.getScheduler().runTask(plugin, () ->
                    player.sendMessage(c("&cĐã hủy nhập thẻ cào.")));
            return;
        }

        // Parse: <serial> <code>
        String[] parts = message.split("\\s+", 2);
        if (parts.length < 2) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                player.sendMessage(c("&cVui lòng nhập đúng định dạng: &f<serial> <mã thẻ>"));
                player.sendMessage(c("&7Gõ &chuy &7để hủy."));
            });
            return;
        }

        String serial = parts[0].trim();
        String code = parts[1].trim();

        // Basic validation
        if (serial.length() < 8 || code.length() < 8) {
            Bukkit.getScheduler().runTask(plugin, () ->
                    player.sendMessage(c("&cSerial hoặc mã thẻ quá ngắn. Vui lòng kiểm tra lại.")));
            return;
        }

        pendingCardInput.remove(player.getUniqueId());

        // Execute on main thread via command
        Bukkit.getScheduler().runTask(plugin, () ->
                player.performCommand("ex card " + state.denomination + " " + state.telco
                        + " " + serial + " " + code));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pendingCardInput.remove(event.getPlayer().getUniqueId());
    }

    /** Returns true if the player is currently in card chat-input mode. */
    public boolean isInCardInput(UUID uuid) {
        return pendingCardInput.containsKey(uuid);
    }

    // ==================================================================
    //  Item builders
    // ==================================================================

    private ItemStack createPlayerHead(Player player) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) head.getItemMeta();
        if (meta == null) return head;

        meta.setOwningPlayer(player);
        meta.setDisplayName(c("&a&l" + player.getName()));

        List<String> lore = new ArrayList<>();

        // Coin balance
        long coins = plugin.getTopupManager().getPlayerCoinBalance(player.getUniqueId(), player);
        lore.add(c("&7Xu: &e" + numFmt.format(coins)));

        // Fly time
        long flySeconds = plugin.getFlyTimeManager().getRemainingSeconds(player.getUniqueId());
        if (flySeconds > 0) {
            long h = flySeconds / 3600;
            long m = (flySeconds % 3600) / 60;
            long s = flySeconds % 60;
            lore.add(c("&7Fly: &b" + (h > 0 ? h + "h " : "") + m + "m " + s + "s"));
        } else {
            lore.add(c("&7Fly: &8Không có"));
        }

        // Top ranking
        PlayerTopupData data = plugin.getDatabaseManager()
                .getOrCreatePlayerData(player.getUniqueId(), player.getName());
        long totalTopup = data.getTotalTopup();
        lore.add(c("&7Tổng nạp: &6" + numFmt.format(totalTopup) + "₫"));

        // Find rank position
        List<PlayerTopupData> top = plugin.getDatabaseManager().getTopPlayers("alltime", 100);
        int rank = 0;
        for (int i = 0; i < top.size(); i++) {
            if (top.get(i).getPlayerUUID().equals(player.getUniqueId())) {
                rank = i + 1;
                break;
            }
        }
        lore.add(c("&7Xếp hạng: " + (rank > 0 ? "&e#" + rank : "&8Chưa xếp hạng")));

        // Rank expiry info
        String trackName = plugin.getConfig().getString("luckperms.track", "rank");
        String currentRank = plugin.getLuckPermsHook().getCurrentRankInTrack(
                player.getUniqueId(), trackName);
        if (currentRank != null) {
            lore.add(c(""));
            lore.add(c("&7Rank: &f" + currentRank));
            var expiry = plugin.getRankExpiryManager().getExpiry(player.getUniqueId());
            if (expiry != null && expiry.expiresMs() > 0) {
                long remaining = expiry.expiresMs() - System.currentTimeMillis();
                if (remaining > 0) {
                    long days = remaining / 86_400_000L;
                    lore.add(c("&7Còn lại: &a" + days + " ngày"));
                } else {
                    lore.add(c("&7Trạng thái: &cĐã hết hạn"));
                }
            } else if (expiry != null) {
                lore.add(c("&7Thời hạn: &aVĩnh viễn"));
            }
            boolean autoRenew = plugin.getRankExpiryManager().isAutoRenewEnabled(player.getUniqueId());
            lore.add(c("&7Tự gia hạn: " + (autoRenew ? "&aBật" : "&cTắt")));
        }

        meta.setLore(lore);
        head.setItemMeta(meta);
        return head;
    }

    private ItemStack createPackageItem(MenuType type, TopupPackage pkg, int promoBonus, Player player) {
        Material mat = pkg.getIconMaterial() != null ? pkg.getIconMaterial() : Material.PAPER;
        // item/meta là biến có thể được gán lại trong nhánh RANK (renewable=false + đang sở hữu)
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        meta.setDisplayName(c("&e&l" + pkg.getDisplayName()));

        List<String> lore = new ArrayList<>();

        switch (type) {
            case RANK -> {
                // Detect if this is a renewal (player already owns this rank)
                String trackName = plugin.getConfig().getString("luckperms.track", "rank");
                String currentRank = plugin.getLuckPermsHook().getCurrentRankInTrack(
                        player.getUniqueId(), trackName);
                boolean isOwned = currentRank != null && pkg.getRankName() != null
                        && currentRank.equalsIgnoreCase(pkg.getRankName());

                if (pkg.getRankName() != null && !pkg.getRankName().isBlank())
                    lore.add(c("&7Rank: &f" + pkg.getRankName()));

                if (!pkg.isRenewable()) {
                    lore.add(c("&7Thời hạn: &fVĩnh viễn &8(không gia hạn)"));
                } else if (pkg.getRankDurationDays() > 0) {
                    lore.add(c("&7Thời hạn: &f" + pkg.getRankDurationDays() + " ngày"));
                } else {
                    lore.add(c("&7Thời hạn: &fVĩnh viễn"));
                }

                // Note quyền lợi
                if (pkg.getNote() != null && !pkg.getNote().isEmpty()) {
                    lore.add(c(""));
                    for (String line : pkg.getNote()) {
                        lore.add(c("&f" + line));
                    }
                }

                if (isOwned && !pkg.isRenewable()) {
                    // renewable=false + đang sở hữu → khóa, không cho mua lại
                    lore.add(c(""));
                    lore.add(c("&a&l✓ Bạn đang sở hữu rank này"));
                    lore.add(c("&7Rank vĩnh viễn, không thể mua lại."));
                    lore.add(c("&8✗ Không khả dụng"));
                    // Đổi material thành item màu xám để biểu thị khóa
                    item = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
                    meta = item.getItemMeta();
                    if (meta == null) break;
                    meta.setDisplayName(c("&7&l" + pkg.getDisplayName() + " &8[Đã sở hữu]"));
                } else if (isOwned) {
                    // Đang sở hữu, renewable=true → hiện giá gia hạn
                    lore.add(c(""));
                    lore.add(c("&a&l✓ Bạn đang sở hữu rank này"));
                    RankExpiry expiry = plugin.getRankExpiryManager().getExpiry(player.getUniqueId());
                    if (expiry != null && expiry.expiresMs() > 0) {
                        long remaining = expiry.expiresMs() - System.currentTimeMillis();
                        if (remaining > 0) {
                            long days = remaining / 86_400_000L;
                            lore.add(c("&7Còn lại: &a" + days + " ngày"));
                        } else {
                            lore.add(c("&c⚠ Đã hết hạn!"));
                        }
                    }
                    lore.add(c(""));
                    lore.add(c("&6&lGia hạn:"));
                    String renewBankStr = pkg.getEffectiveRenewalBankPrice() > 0
                            ? numFmt.format((long) pkg.getEffectiveRenewalBankPrice()) + "₫" : "&cN/A";
                    String renewCoinStr = pkg.getEffectiveRenewalCoinPrice() > 0
                            ? numFmt.format(pkg.getEffectiveRenewalCoinPrice()) + " xu" : "&cN/A";
                    lore.add(c("&7Giá bank: &a" + renewBankStr));
                    lore.add(c("&7Giá coin: &a" + renewCoinStr));
                    if (pkg.getRenewalFlyMinutes() > 0)
                        lore.add(c("&7+ Fly: &b" + pkg.getRenewalFlyMinutes() + " phút"));
                    lore.add(c(""));
                    lore.add(c("&e▶ Click để chọn gia hạn"));
                } else {
                    // Chưa sở hữu → hiện giá mua mới
                    String bankStr = pkg.getBankPrice() > 0
                            ? numFmt.format((long) pkg.getBankPrice()) + "₫" : "&cN/A";
                    String coinStr = pkg.getCoinPrice() > 0
                            ? numFmt.format(pkg.getCoinPrice()) + " xu" : "&cN/A";
                    lore.add(c(""));
                    lore.add(c("&7Giá bank: &a" + bankStr));
                    lore.add(c("&7Giá coin: &a" + coinStr));
                    if (pkg.getFlyMinutes() > 0)
                        lore.add(c("&7+ Fly: &b" + pkg.getFlyMinutes() + " phút"));
                    lore.add(c(""));
                    lore.add(c("&e▶ Click để chọn thanh toán"));
                }
            }
                case FLY -> {
                String bankStr = pkg.getBankPrice() > 0
                    ? numFmt.format((long) pkg.getBankPrice()) + "₫" : "&cN/A";
                String coinStr = pkg.getCoinPrice() > 0
                    ? numFmt.format(pkg.getCoinPrice()) + " xu" : "&cN/A";
                if (pkg.getFlyMinutes() > 0)
                    lore.add(c("&7Thời gian bay: &b" + pkg.getFlyMinutes() + " phút"));
                lore.add(c(""));
                lore.add(c("&7Giá bank: &a" + bankStr));
                lore.add(c("&7Giá coin: &a" + coinStr));
                lore.add(c(""));
                lore.add(c("&e▶ Click để chọn thanh toán"));
            }
            case BANK -> {
                long coins = pkg.computeVaultTotal(promoBonus);
                lore.add(c("&7Giá: &a" + numFmt.format((long) pkg.getPrice()) + "₫"));
                lore.add(c("&7Nhận: &e" + numFmt.format(coins) + " xu"));
                if (pkg.getBonusPercent() + promoBonus > 0)
                    lore.add(c("&7Bonus: &6+" + (pkg.getBonusPercent() + promoBonus) + "%"));
                lore.add(c(""));
                lore.add(c("&e▶ Click để mua"));
            }
            case CARD_PRICE -> {
                long coins = pkg.computeVaultTotal(promoBonus);
                lore.add(c("&7Mệnh giá: &a" + numFmt.format((long) pkg.getPrice()) + "₫"));
                lore.add(c("&7Nhận: &e" + numFmt.format(coins) + " xu"));
                if (pkg.getBonusPercent() + promoBonus > 0)
                    lore.add(c("&7Bonus: &6+" + (pkg.getBonusPercent() + promoBonus) + "%"));
                lore.add(c(""));
                lore.add(c("&e▶ Click để chọn"));
            }
            default -> {}
        }

        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createTelcoItem(String telco) {
        Material mat = switch (telco) {
            case "VIETTEL"   -> Material.RED_CONCRETE;
            case "VINAPHONE" -> Material.BLUE_CONCRETE;
            case "MOBIFONE"  -> Material.GREEN_CONCRETE;
            case "VNMOBI"    -> Material.YELLOW_CONCRETE;
            case "ZING"      -> Material.ORANGE_CONCRETE;
            case "GARENA"    -> Material.PURPLE_CONCRETE;
            case "GATE"      -> Material.CYAN_CONCRETE;
            default          -> Material.WHITE_CONCRETE;
        };
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(c("&f&l" + telco));
            meta.setLore(List.of(c("&e▶ Click để chọn")));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack createMenuItem(Material mat, String name, String... loreLines) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(c(name));
            List<String> lore = new ArrayList<>();
            for (String line : loreLines) lore.add(c(line));
            lore.add(c(""));
            lore.add(c("&e▶ Click để mở"));
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack createNavItem(Material mat, String name) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(c(name));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack createFiller() {
        ItemStack item = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(c(" "));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack createAutoRenewToggle(Player player) {
        boolean enabled = plugin.getRankExpiryManager().isAutoRenewEnabled(player.getUniqueId());
        Material mat = enabled ? Material.LIME_DYE : Material.GRAY_DYE;
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(c("&6&lTự động gia hạn"));
            List<String> lore = new ArrayList<>();
            lore.add(c("&7Trạng thái: " + (enabled ? "&aBật" : "&cTắt")));
            lore.add(c(""));
            lore.add(c("&7Khi bật, rank sẽ tự động gia hạn"));
            lore.add(c("&7bằng coin khi hết hạn."));
            lore.add(c(""));
            lore.add(c("&e▶ Click để " + (enabled ? "&ctắt" : "&abật")));
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    // ==================================================================
    //  Helpers
    // ==================================================================

    private String c(String s) {
        return MessageUtil.color(s);
    }

    // ==================================================================
    //  Data classes
    // ==================================================================

    enum MenuType {
        MAIN, RANK, FLY, BANK, CARD_PRICE, CARD_TELCO, PAY_SELECT, MILESTONE
    }

    static class MenuHolder implements InventoryHolder {
        final MenuType type;
        final int page;
        final int pages;
        final Map<Integer, String> slotData = new HashMap<>();
        String extraData; // used by CARD_TELCO to store "denomination:pkgId"
        Inventory inventory;

        MenuHolder(MenuType type, int page, int pages) {
            this.type = type;
            this.page = page;
            this.pages = pages;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private record CardInputState(
            long denomination,
            String telco,
            String pkgId,
            long startedAt
    ) {}
}
