package com.zitopup;

import com.zitopup.api.WebhookHandler;
import com.zitopup.commands.AdminTopupCommand;
import com.zitopup.commands.TopupCommand;
import com.zitopup.hooks.*;
import com.zitopup.listeners.*;
import com.zitopup.managers.*;
import com.zitopup.placeholders.TopupPlaceholders;
import com.zitopup.utils.MessageUtil;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class ZiTopup extends JavaPlugin {

    private static ZiTopup instance;

    // ── Managers ───────────────────────────────────────────────────────
    private DatabaseManager  databaseManager;
    private PackageManager   packageManager;
    private ShopManager      shopManager;
    private CoinManager      coinManager;
    private RewardManager    rewardManager;
    private PromoManager     promoManager;
    private BossBarManager   bossBarManager;
    private DiscordWebhookManager discordWebhookManager;
    private QRMapManager     qrMapManager;
    private BankPaymentManager bankPaymentManager;
    private CardPaymentManager cardPaymentManager;
    private PendingTransactionBossBar pendingTransactionBossBar;
    private TopupManager     topupManager;
    private FlyTimeManager   flyTimeManager;
    private RankExpiryManager rankExpiryManager;
    private ServerMilestoneManager serverMilestoneManager;
    private TopupMenuManager topupMenuManager;
    private MessageUtil      messageUtil;
    private FileConfiguration bankConfig;

    // ── Hooks ──────────────────────────────────────────────────────────
    private VaultHook        vaultHook;
    private PlayerPointsHook playerPointsHook;
    private CoinsEngineHook  coinsEngineHook;
    private ExcellentEconomyHook excellentEconomyHook;
    private LuckPermsHook    luckPermsHook;

    // ── API ────────────────────────────────────────────────────────────
    private WebhookHandler   webhookHandler;

    // ── Reset task IDs (so we can cancel on disable) ───────────────────
    private int dailyTaskId       = -1;
    private int weeklyTaskId      = -1;
    private int monthlyTaskId     = -1;
    private int rankExpiryTaskId  = -1;

    // ──────────────────────────────────────────────────────────────────
    @Override
    public void onEnable() {
        instance = this;

        // ── Default resource files ─────────────────────────────────────
        saveDefaultConfig();
        syncMainConfigDefaults();
        syncYamlResource("messages.yml");
        syncYamlResource("milestones.yml");
        syncYamlResource("promos.yml");
        migrateLegacyConfigs();
        syncYamlResource("shop/bank.yml");
        syncYamlResource("shop/packages.yml");
        syncYamlResource("shop/fly_sell.yml");
        syncYamlResource("shop/coin.yml");
        syncYamlResource("server-milestones.yml");

        loadBankConfig();

        // ── MessageUtil (must come immediately so other managers can use it) ──
        messageUtil = createMessageUtil();

        // ── Database ───────────────────────────────────────────────────
        databaseManager = new DatabaseManager(this);
        databaseManager.initialize();

        // ── Content managers ───────────────────────────────────────────
        packageManager = new PackageManager(this);
        packageManager.loadPackages();

        shopManager = new ShopManager(this);
        shopManager.loadShop();

        coinManager = new CoinManager(this);
        coinManager.loadCoinConfiguration();

        rewardManager = new RewardManager(this);
        rewardManager.loadMilestones();

        promoManager = new PromoManager(this);
        promoManager.loadPromos();
        promoManager.startScheduler();

        discordWebhookManager = new DiscordWebhookManager(this);
        bossBarManager        = new BossBarManager(this);
        qrMapManager          = new QRMapManager(this);
        bankPaymentManager    = new BankPaymentManager(this);
        cardPaymentManager    = new CardPaymentManager(this);
        pendingTransactionBossBar = new PendingTransactionBossBar(this);
        pendingTransactionBossBar.startScheduler();

        // ── Fly time manager ───────────────────────────────────────────
        flyTimeManager = new FlyTimeManager(this);
        flyTimeManager.load();
        flyTimeManager.startScheduler();

        // ── Economy / permission hooks ─────────────────────────────────
        vaultHook = new VaultHook(this);
        vaultHook.setup();

        playerPointsHook = new PlayerPointsHook(this);
        playerPointsHook.setup();

        coinsEngineHook = new CoinsEngineHook(this);
        coinsEngineHook.setup();

        excellentEconomyHook = new ExcellentEconomyHook(this);
        excellentEconomyHook.setup();

        luckPermsHook = new LuckPermsHook(this);
        luckPermsHook.setup();
        // Đăng ký listener giám sát thay đổi group thủ công
        new LuckPermsGroupMonitor(this).register();

        // ── Rank expiry manager ──────────────────────────────────────────
        rankExpiryManager = new RankExpiryManager(this);
        rankExpiryManager.load();

        // ── Server milestone manager ─────────────────────────────────────
        serverMilestoneManager = new ServerMilestoneManager(this);
        serverMilestoneManager.load();

        // ── Core topup engine ──────────────────────────────────────────
        topupManager = new TopupManager(this);

        // ── Menu manager ───────────────────────────────────────────────
        topupMenuManager = new TopupMenuManager(this);
        getServer().getPluginManager().registerEvents(topupMenuManager, this);

        // ── Commands ───────────────────────────────────────────────────
        TopupCommand      topupCmd   = new TopupCommand(this);
        AdminTopupCommand adminCmd   = new AdminTopupCommand(this);
        PluginCommand exCommand = getCommand("ex");
        PluginCommand adminCommand = getCommand("aex");
        if (exCommand == null || adminCommand == null) {
            getLogger().severe("Command registration failed. Check plugin.yml.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        exCommand.setExecutor(topupCmd);
        exCommand.setTabCompleter(topupCmd);
        adminCommand.setExecutor(adminCmd);
        adminCommand.setTabCompleter(adminCmd);

        // Register command listener hooks (GUI clicks, etc.) if provided.
        if (topupCmd instanceof Listener listener) {
            getServer().getPluginManager().registerEvents(listener, this);
        }

        // ── Event listeners ────────────────────────────────────────────
        getServer().getPluginManager().registerEvents(new PlayerListener(this), this);

        // ── Webhook HTTP server (optional) ────────────────────────────
        if (getConfig().getBoolean("webhook.enabled", false)) {
            webhookHandler = new WebhookHandler(this);
            webhookHandler.start();
        }

        // ── PlaceholderAPI ─────────────────────────────────────────────
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            TopupPlaceholders expansion = new TopupPlaceholders(this);
            if (expansion.register()) {
                getLogger().info("PlaceholderAPI expansion 'zitopup' registered successfully.");
            } else {
                getLogger().warning("PlaceholderAPI expansion 'zitopup' failed to register!");
            }
        } else {
            getLogger().info("PlaceholderAPI not found, skipping placeholder registration.");
        }

        // ── Scheduled resets ───────────────────────────────────────────
        scheduleResets();
        scheduleRankExpiryCheck();

        // ── Banner ────────────────────────────────────────────────────
        printBanner();
    }

    private void printBanner() {
        String version = getPluginMeta().getVersion();
        String minecraftVersion = getServer().getBukkitVersion();
        getLogger().info("  ");
        getLogger().info("  ╔════════════════════════════════════════════════════════════════════════════════╗");
        getLogger().info("  ║ ███████╗██╗    ██████╗  █████╗ ██╗   ██╗███╗   ███╗███████╗███╗   ██╗████████╗ ║");
        getLogger().info("  ║ ╚══███╔╝╚═╝    ██╔══██╗██╔══██╗╚██╗ ██╔╝████╗ ████║██╔════╝████╗  ██║╚══██╔══╝ ║");
        getLogger().info("  ║   ███╔╝ ██║    ██████╔╝███████║ ╚████╔╝ ██╔████╔██║█████╗  ██╔██╗ ██║   ██║    ║");
        getLogger().info("  ║  ███╔╝  ██║    ██╔═══╝ ██╔══██║  ╚██╔╝  ██║╚██╔╝██║██╔══╝  ██║╚██╗██║   ██║    ║");
        getLogger().info("  ║ ███████╗██║    ██║     ██║  ██║   ██║   ██║ ╚═╝ ██║███████╗██║ ╚████║   ██║    ║");
        getLogger().info("  ║ ╚══════╝╚═╝    ╚═╝     ╚═╝  ╚═╝   ╚═╝   ╚═╝     ╚═╝╚══════╝╚═╝  ╚═══╝   ╚═╝    ║");
        getLogger().info("  ║ ZiTopup v" + String.format("%-28s", version) + "                                          ║");
        getLogger().info("  ║ Running on " + String.format("%-23s", minecraftVersion) + "                                             ║");
        getLogger().info("  ╚════════════════════════════════════════════════════════════════════════════════╝");
        getLogger().info("  ");
    }

    @Override
    public void onDisable() {
        // Stop webhook server
        if (webhookHandler != null) webhookHandler.stop();

        // Stop card payment cleanup scheduler
        if (cardPaymentManager != null) cardPaymentManager.shutdown();

        // Stop promo scheduler
        if (promoManager != null) promoManager.stopScheduler();

        // Clear all boss bars
        if (bossBarManager != null) bossBarManager.clearAll();

        // Stop fly time scheduler (also saves state)
        if (flyTimeManager != null) flyTimeManager.stopScheduler();

        // Stop pending transaction BossBar scheduler
        if (pendingTransactionBossBar != null) pendingTransactionBossBar.stopScheduler();

        // Cancel reset tasks
        if (dailyTaskId       != -1) Bukkit.getScheduler().cancelTask(dailyTaskId);
        if (weeklyTaskId      != -1) Bukkit.getScheduler().cancelTask(weeklyTaskId);
        if (monthlyTaskId     != -1) Bukkit.getScheduler().cancelTask(monthlyTaskId);
        if (rankExpiryTaskId  != -1) Bukkit.getScheduler().cancelTask(rankExpiryTaskId);

        // Close database
        if (databaseManager != null) databaseManager.close();

        getLogger().info("ZiTopup disabled.");
    }

    // ──────────────────────────────────────────────────────────────────
    // Reset schedulers
    // ──────────────────────────────────────────────────────────────────

    private void scheduleResets() {
        // Daily reset at configured time (use server default zone)
        String dailyTimeStr  = getConfig().getString("reset.daily-time",    "00:00");
        String weeklyDayStr  = getConfig().getString("reset.weekly-day",    "MONDAY");
        int    monthlyDay    = getConfig().getInt   ("reset.monthly-day",   1);

        scheduleDailyReset(dailyTimeStr);
        scheduleWeeklyReset(weeklyDayStr, dailyTimeStr);
        scheduleMonthlyReset(monthlyDay, dailyTimeStr);
    }

    private void scheduleRankExpiryCheck() {
        if (!getConfig().getBoolean("luckperms.daily-expiry-check", true)) return;
        String timeStr   = getConfig().getString("luckperms.daily-expiry-time", "23:59");
        long delayTicks  = millisUntilTime(timeStr, 0, 0) / 50L;
        long periodTicks = TimeUnit.DAYS.toMillis(1) / 50L;
        rankExpiryTaskId = getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            if (rankExpiryManager != null) rankExpiryManager.runDailyExpiryCheck();
        }, delayTicks, periodTicks).getTaskId();
    }

    private void scheduleDailyReset(String timeStr) {
        long delayMs  = millisUntilTime(timeStr, 0, 0);
        long periodMs = TimeUnit.DAYS.toMillis(1);
        long delayTicks  = delayMs  / 50L;
        long periodTicks = periodMs / 50L;
        dailyTaskId = getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            databaseManager.resetDailyData();
            getLogger().info("[ZiTopup] Daily topup data reset.");
        }, delayTicks, periodTicks).getTaskId();
    }

    private void scheduleWeeklyReset(String dayStr, String timeStr) {
        DayOfWeek target;
        try { target = DayOfWeek.valueOf(dayStr.toUpperCase()); }
        catch (IllegalArgumentException e) { target = DayOfWeek.MONDAY; }

        long delayMs  = millisUntilDayOfWeek(target, timeStr);
        long periodMs = TimeUnit.DAYS.toMillis(7);
        long delayTicks  = delayMs  / 50L;
        long periodTicks = periodMs / 50L;
        weeklyTaskId = getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            databaseManager.resetWeeklyData();
            List<String> weeklyIds = rewardManager.getMilestonesOfType("weekly")
                    .stream().map(com.zitopup.models.Milestone::getId).toList();
            databaseManager.clearMilestoneClaims(weeklyIds);
            getLogger().info("[ZiTopup] Weekly topup data reset.");
        }, delayTicks, periodTicks).getTaskId();
    }

    private void scheduleMonthlyReset(int day, String timeStr) {
        long delayMs  = millisUntilDayOfMonth(day, timeStr);
        long approxPeriodTicks = TimeUnit.DAYS.toMillis(28) / 50L; // re-scheduled each run is ideal; approximate is fine
        monthlyTaskId = getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            databaseManager.resetMonthlyData();
            List<String> monthlyIds = rewardManager.getMilestonesOfType("monthly")
                    .stream().map(com.zitopup.models.Milestone::getId).toList();
            databaseManager.clearMilestoneClaims(monthlyIds);
            if (serverMilestoneManager != null) serverMilestoneManager.onMonthlyReset();
            getLogger().info("[ZiTopup] Monthly topup data reset.");
        }, delayMs / 50L, approxPeriodTicks).getTaskId();
    }

    /** Returns milliseconds from now until next occurrence of HH:mm (server default timezone). */
    private long millisUntilTime(String timeStr, int offsetDays, int tolSec) {
        try {
            String[] parts = timeStr.split(":");
            LocalTime lt = LocalTime.of(Integer.parseInt(parts[0].trim()),
                                        Integer.parseInt(parts[1].trim()));
            ZonedDateTime now  = ZonedDateTime.now();
            ZonedDateTime next = now.with(lt).plusDays(offsetDays);
            if (!next.isAfter(now)) next = next.plusDays(1);
            long ms = ChronoUnit.MILLIS.between(now, next);
            return Math.max(ms, 20L * 50L); // at least 1 second
        } catch (Exception e) {
            return TimeUnit.HOURS.toMillis(1);
        }
    }

    private long millisUntilDayOfWeek(DayOfWeek dow, String timeStr) {
        try {
            String[] parts = timeStr.split(":");
            LocalTime lt = LocalTime.of(Integer.parseInt(parts[0].trim()),
                                        Integer.parseInt(parts[1].trim()));
            ZonedDateTime now  = ZonedDateTime.now();
            ZonedDateTime next = now.with(lt);
            while (next.getDayOfWeek() != dow || !next.isAfter(now)) {
                next = next.plusDays(1);
            }
            return Math.max(ChronoUnit.MILLIS.between(now, next), 20L * 50L);
        } catch (Exception e) {
            return TimeUnit.DAYS.toMillis(7);
        }
    }

    private long millisUntilDayOfMonth(int day, String timeStr) {
        try {
            String[] parts = timeStr.split(":");
            LocalTime lt = LocalTime.of(Integer.parseInt(parts[0].trim()),
                                        Integer.parseInt(parts[1].trim()));
            ZonedDateTime now  = ZonedDateTime.now();
            // Try this month
            ZonedDateTime next;
            try {
                next = now.withDayOfMonth(day).with(lt);
            } catch (DateTimeException e) {
                // Day doesn't exist this month (e.g. 31 Feb) – skip to next
                next = now.plusMonths(1).withDayOfMonth(1).with(lt);
            }
            if (!next.isAfter(now)) {
                // Try next month
                try {
                    next = now.plusMonths(1).withDayOfMonth(day).with(lt);
                } catch (DateTimeException e) {
                    next = now.plusMonths(2).withDayOfMonth(1).with(lt);
                }
            }
            return Math.max(ChronoUnit.MILLIS.between(now, next), 20L * 50L);
        } catch (Exception e) {
            return TimeUnit.DAYS.toMillis(30);
        }
    }

    // ──────────────────────────────────────────────────────────────────
    // Reload helper (called from AdminTopupCommand and /ex reload)
    // ──────────────────────────────────────────────────────────────────
    public void performReload() {
        reloadConfig();
        syncMainConfigDefaults();
        migrateLegacyConfigs();
        syncYamlResource("messages.yml");
        syncYamlResource("milestones.yml");
        syncYamlResource("promos.yml");
        syncYamlResource("shop/bank.yml");
        syncYamlResource("shop/packages.yml");
        syncYamlResource("shop/fly_sell.yml");
        syncYamlResource("shop/coin.yml");
        syncYamlResource("server-milestones.yml");
        loadBankConfig();
        packageManager.loadPackages();
        shopManager.loadShop();
        coinManager.loadCoinConfiguration();
        rewardManager.loadMilestones();
        promoManager.loadPromos();
        promoManager.startScheduler();
        bossBarManager.clearAll();
        messageUtil = createMessageUtil();
        if (flyTimeManager != null) flyTimeManager.load();
        if (rankExpiryManager != null) rankExpiryManager.load();
        if (serverMilestoneManager != null) serverMilestoneManager.load();
    }

    public void reloadMessageUtil() {
        messageUtil = createMessageUtil();
    }

    private MessageUtil createMessageUtil() {
        return new MessageUtil(
                getDataFolder(),
                getResource("messages.yml"),
                getConfig().getString("prefix", "&8[&6ZiTopup&8] &r")
        );
    }

    /**
     * Merge new keys from bundled config.yml into existing user config.yml
     * while preserving user-edited values.
     */
    private void syncMainConfigDefaults() {
        reloadConfig();
        getConfig().options().copyDefaults(true);
        saveConfig();
    }

    /**
     * Merge missing keys from bundled YAML resource into existing file.
     * Keeps user values intact and only appends new defaults from updates.
     */
    private void syncYamlResource(String resourceName) {
        File file = new File(getDataFolder(), resourceName);
        if (!file.exists()) {
            saveResource(resourceName, false);
            return;
        }

        try (InputStream in = getResource(resourceName)) {
            if (in == null) return;

            YamlConfiguration current = YamlConfiguration.loadConfiguration(file);
            YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                    new InputStreamReader(in, StandardCharsets.UTF_8)
            );

            current.setDefaults(defaults);
            current.options().copyDefaults(true);
            current.save(file);
        } catch (Exception e) {
            getLogger().warning("[ZiTopup] Failed to sync YAML defaults for "
                    + resourceName + ": " + e.getMessage());
        }
    }

    private void migrateLegacyConfigs() {
        migrateLegacyBankConfig();
        migrateLegacyPackagesConfig();
    }

    private void migrateLegacyBankConfig() {
        if (!getConfig().isConfigurationSection("bank-payment")) {
            return;
        }

        File bankFile = new File(getDataFolder(), "shop/bank.yml");
        File parent = bankFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }

        YamlConfiguration bankYaml = bankFile.exists()
                ? YamlConfiguration.loadConfiguration(bankFile)
                : new YamlConfiguration();

        if (!bankYaml.isConfigurationSection("bank-payment")) {
            bankYaml.set("bank-payment", getConfig().getConfigurationSection("bank-payment").getValues(true));
            try {
                bankYaml.save(bankFile);
                getLogger().info("[ZiTopup] Migrated legacy bank-payment config to shop/bank.yml");
            } catch (Exception e) {
                getLogger().warning("[ZiTopup] Could not migrate bank-payment config: " + e.getMessage());
            }
        }

        getConfig().set("bank-payment", null);
        saveConfig();
    }

    private void migrateLegacyPackagesConfig() {
        File legacyFile = new File(getDataFolder(), "packages.yml");
        if (!legacyFile.exists()) {
            return;
        }

        File targetFile = new File(getDataFolder(), "shop/packages.yml");
        if (!targetFile.exists()) {
            File parent = targetFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }

            YamlConfiguration legacyYaml = YamlConfiguration.loadConfiguration(legacyFile);
            try {
                legacyYaml.save(targetFile);
                getLogger().info("[ZiTopup] Migrated legacy packages.yml to shop/packages.yml");
            } catch (Exception e) {
                getLogger().warning("[ZiTopup] Could not migrate packages.yml: " + e.getMessage());
            }
        }
    }

    private void loadBankConfig() {
        File file = new File(getDataFolder(), "shop/bank.yml");
        if (!file.exists()) {
            saveResource("shop/bank.yml", false);
        }
        bankConfig = YamlConfiguration.loadConfiguration(file);
    }

    // ──────────────────────────────────────────────────────────────────
    // Getters
    // ──────────────────────────────────────────────────────────────────
    public static ZiTopup getInstance()           { return instance; }

    public DatabaseManager        getDatabaseManager()        { return databaseManager; }
    public PackageManager         getPackageManager()         { return packageManager; }
    public ShopManager            getShopManager()            { return shopManager; }
    public CoinManager            getCoinManager()            { return coinManager; }
    public RewardManager          getRewardManager()          { return rewardManager; }
    public PromoManager           getPromoManager()           { return promoManager; }
    public BossBarManager         getBossBarManager()         { return bossBarManager; }
    public DiscordWebhookManager  getDiscordWebhookManager()  { return discordWebhookManager; }
    public QRMapManager           getQrMapManager()           { return qrMapManager; }
    public BankPaymentManager     getBankPaymentManager()     { return bankPaymentManager; }
    public CardPaymentManager     getCardPaymentManager()     { return cardPaymentManager; }
    public PendingTransactionBossBar getPendingTransactionBossBar() { return pendingTransactionBossBar; }
    public TopupManager           getTopupManager()           { return topupManager; }
    public MessageUtil            getMessageUtil()            { return messageUtil; }
    public FileConfiguration      getBankConfig()             { return bankConfig; }

    public VaultHook              getVaultHook()       { return vaultHook; }
    public PlayerPointsHook       getPlayerPointsHook(){ return playerPointsHook; }
    public CoinsEngineHook        getCoinsEngineHook() { return coinsEngineHook; }
    public ExcellentEconomyHook   getExcellentEconomyHook() { return excellentEconomyHook; }
    public LuckPermsHook          getLuckPermsHook()   { return luckPermsHook; }
    public FlyTimeManager         getFlyTimeManager()  { return flyTimeManager; }
    public RankExpiryManager      getRankExpiryManager(){ return rankExpiryManager; }
    public ServerMilestoneManager  getServerMilestoneManager() { return serverMilestoneManager; }
    public TopupMenuManager       getTopupMenuManager()       { return topupMenuManager; }

    /** Print a debug message to console only when debug: true is set in config.yml. */
    public void debugLog(String message) {
        if (getConfig().getBoolean("debug", false)) {
            getLogger().info("[DEBUG] " + message);
        }
    }
}
