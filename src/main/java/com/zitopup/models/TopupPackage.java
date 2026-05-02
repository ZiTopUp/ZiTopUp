package com.zitopup.models;

import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;

/**
 * A purchasable top-up package loaded from shop package configuration.
 *
 * <p>Rank packages (shop/packages.yml) use: bankPrice, coinPrice, rankName, rankDurationDays.
 * <p>Coin packages (shop/coin.yml) and fly packages (shop/fly_sell.yml) use the legacy
 *    reward fields (vaultAmount, playerPointsAmount, etc.) and are unaffected by the rank redesign.
 */
public class TopupPackage {

    private String  id;
    private String  displayName;
    private double  price;             // real-money price (VND) – used by CoinManager / FlyTimeManager

    // ---- Rank package fields (shop/packages.yml) ----
    /** VND price paid via bank transfer. 0 = not purchasable via bank. */
    private double  bankPrice;
    /** In-game coin cost (deducted from global shop.coin-system). 0 = not purchasable with coins. */
    private long    coinPrice;
    /** LuckPerms group name to grant inside the configured track. Empty = no rank grant. */
    private String  rankName = "";
    /** Rank validity in days. 0 = permanent. */
    private int     rankDurationDays;
    /**
     * Cho phép gia hạn/mua lại rank này không.
     * true (mặc định) = có hạn dùng, player có thể gia hạn.
     * false = không gắn hạn, player không thể mua lại khi đang có rank này.
     */
    private boolean renewable = true;

    // ---- Rank renewal fields ----
    /** VND price for renewal via bank. 0 = use normal bankPrice. */
    private double  renewalBankPrice;
    /** Coin cost for renewal. 0 = use normal coinPrice. */
    private long    renewalCoinPrice;
    /** Duration in days when renewing. 0 = use rankDurationDays. */
    private int     renewalDurationDays;
    /** Bonus fly minutes granted on renewal. 0 = none. */
    private int     renewalFlyMinutes;

    // ---- Legacy currency rewards (used by coin / fly packages) ----
    private long    vaultAmount;
    private int     playerPointsAmount;
    private double  coinsEngineAmount;
    private String  coinsEngineCurrency;
    private int     bonusPercent;

    // ---- Commands ----
    private List<String> commands = new ArrayList<>();

    // ---- Legacy LuckPerms (kept for fly/coin package backward compat) ----
    private String  luckpermsGroup         = "";
    private int     groupDuration;
    private String  groupDuplicateAction   = "";

    // ---- Fly time ----
    private int     flyMinutes;

    // ---- Display ----
    private Material iconMaterial = Material.PAPER;
    private String   permission;
    private boolean  enabled;

    // ---- Rank benefit note ----
    private List<String> note = new ArrayList<>();
    public List<String> getNote() { return note; }
    public void setNote(List<String> note) { this.note = note != null ? note : new ArrayList<>(); }

    public TopupPackage() {}

    // ---- Getters / Setters ----

    public String   getId()                        { return id; }
    public void     setId(String id)               { this.id = id; }

    public String   getDisplayName()               { return displayName; }
    public void     setDisplayName(String n)       { this.displayName = n; }

    public double   getPrice()                     { return price; }
    public void     setPrice(double p)             { this.price = p; }

    // -- Rank package fields --

    public double   getBankPrice()                 { return bankPrice; }
    public void     setBankPrice(double p)         { this.bankPrice = p; }

    public long     getCoinPrice()                 { return coinPrice; }
    public void     setCoinPrice(long p)           { this.coinPrice = p; }

    public String   getRankName()                  { return rankName; }
    public void     setRankName(String r)          { this.rankName = r != null ? r : ""; }

    public int      getRankDurationDays()          { return rankDurationDays; }
    public void     setRankDurationDays(int d)     { this.rankDurationDays = d; }

    public boolean  isRenewable()                  { return renewable; }
    public void     setRenewable(boolean r)        { this.renewable = r; }

    /** Returns true when this is a rank package (has a rank-name configured). */
    public boolean  isRankPackage()                { return rankName != null && !rankName.isBlank(); }

    // -- Rank renewal fields --

    public double   getRenewalBankPrice()          { return renewalBankPrice; }
    public void     setRenewalBankPrice(double p)  { this.renewalBankPrice = p; }

    public long     getRenewalCoinPrice()          { return renewalCoinPrice; }
    public void     setRenewalCoinPrice(long p)    { this.renewalCoinPrice = p; }

    public int      getRenewalDurationDays()       { return renewalDurationDays; }
    public void     setRenewalDurationDays(int d)  { this.renewalDurationDays = d; }

    public int      getRenewalFlyMinutes()         { return renewalFlyMinutes; }
    public void     setRenewalFlyMinutes(int m)    { this.renewalFlyMinutes = m; }

    /** Effective bank price for renewal (falls back to bankPrice if not configured). */
    public double   getEffectiveRenewalBankPrice() { return renewalBankPrice > 0 ? renewalBankPrice : bankPrice; }
    /** Effective coin price for renewal (falls back to coinPrice if not configured). */
    public long     getEffectiveRenewalCoinPrice() { return renewalCoinPrice > 0 ? renewalCoinPrice : coinPrice; }
    /** Effective duration for renewal (falls back to rankDurationDays if not configured). */
    public int      getEffectiveRenewalDays()      { return renewalDurationDays > 0 ? renewalDurationDays : rankDurationDays; }

    // -- Legacy reward fields (coin / fly packages) --

    public long     getVaultAmount()               { return vaultAmount; }
    public void     setVaultAmount(long v)         { this.vaultAmount = v; }

    public int      getPlayerPointsAmount()        { return playerPointsAmount; }
    public void     setPlayerPointsAmount(int v)   { this.playerPointsAmount = v; }

    public double   getCoinsEngineAmount()          { return coinsEngineAmount; }
    public void     setCoinsEngineAmount(double v)   { this.coinsEngineAmount = v; }

    public String   getCoinsEngineCurrency()         { return coinsEngineCurrency; }
    public void     setCoinsEngineCurrency(String c) { this.coinsEngineCurrency = c; }

    public int      getBonusPercent()              { return bonusPercent; }
    public void     setBonusPercent(int p)         { this.bonusPercent = p; }

    public List<String> getCommands()              { return commands; }
    public void     setCommands(List<String> c)    { this.commands = c != null ? c : new ArrayList<>(); }

    public String   getLuckpermsGroup()            { return luckpermsGroup; }
    public void     setLuckpermsGroup(String g)    { this.luckpermsGroup = g != null ? g : ""; }

    public int      getGroupDuration()             { return groupDuration; }
    public void     setGroupDuration(int d)        { this.groupDuration = d; }

    public String   getGroupDuplicateAction()                  { return groupDuplicateAction; }
    public void     setGroupDuplicateAction(String a)          { this.groupDuplicateAction = a != null ? a : ""; }

    public int      getFlyMinutes()                { return flyMinutes; }
    public void     setFlyMinutes(int m)           { this.flyMinutes = m; }

    public Material getIconMaterial()              { return iconMaterial; }
    public void     setIconMaterial(Material m)    { this.iconMaterial = m != null ? m : Material.PAPER; }

    public String   getPermission()                { return permission; }
    public void     setPermission(String p)        { this.permission = p; }

    public boolean  isEnabled()                    { return enabled; }
    public void     setEnabled(boolean e)          { this.enabled = e; }

    // ---- Computed (legacy – used by coin/fly packages) ----

    public long computeVaultTotal(int promoBonus) {
        if (vaultAmount <= 0) return 0;
        double totalPct = 1.0 + (bonusPercent + promoBonus) / 100.0;
        return Math.round(vaultAmount * totalPct);
    }

    public int computePlayerPointsTotal(int promoBonus) {
        if (playerPointsAmount <= 0) return 0;
        double totalPct = 1.0 + (bonusPercent + promoBonus) / 100.0;
        return (int) Math.round(playerPointsAmount * totalPct);
    }

    public double computeCoinsEngineTotal(int promoBonus) {
        if (coinsEngineAmount <= 0) return 0;
        double totalPct = 1.0 + (bonusPercent + promoBonus) / 100.0;
        return coinsEngineAmount * totalPct;
    }
}
