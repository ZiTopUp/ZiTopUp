package com.zitopup.managers;

import com.zitopup.ZiTopup;
import com.zitopup.models.TopupPackage;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.*;

/**
 * Manages coin packages loaded from shop/coin.yml.
 * Structure:
 *   bank.packages.<id>.*   – coin packages purchasable via bank transfer
 *   card.packages.<id>.*   – coin packages purchasable via phone card
 *
 * Each package has: display-name, price, coins, bonus-percent, commands,
 * fly-minutes, icon, enabled.
 */
public class CoinManager {

    private final ZiTopup plugin;
    private final Map<String, TopupPackage> bankPackages = new LinkedHashMap<>();
    private final Map<String, TopupPackage> cardPackages = new LinkedHashMap<>();

    public CoinManager(ZiTopup plugin) {
        this.plugin = plugin;
    }

    public void loadCoinConfiguration() {
        bankPackages.clear();
        cardPackages.clear();

        File file = new File(plugin.getDataFolder(), "shop/coin.yml");
        if (!file.exists()) {
            plugin.saveResource("shop/coin.yml", false);
        }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);

        // Load bank coin packages
        loadSection(cfg, "bank.packages", bankPackages, "bank");
        // Load card coin packages
        loadSection(cfg, "card.packages", cardPackages, "card");

        plugin.getLogger().info("[ZiTopup] Loaded " + bankPackages.size() + " bank coin package(s), "
                + cardPackages.size() + " card coin package(s).");
    }

    private void loadSection(YamlConfiguration cfg, String path, Map<String, TopupPackage> target, String method) {
        ConfigurationSection section = cfg.getConfigurationSection(path);
        if (section == null) return;

        for (String id : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(id);
            if (s == null) continue;

            TopupPackage pkg = new TopupPackage();
            pkg.setId(id);
            pkg.setDisplayName(s.getString("display-name", id));
            pkg.setPrice(s.getDouble("price", 0));
            pkg.setBankPrice("bank".equals(method) ? s.getDouble("price", 0) : 0);
            pkg.setVaultAmount(s.getLong("coins", 0));
            pkg.setBonusPercent(s.getInt("bonus-percent", 0));
            pkg.setCommands(s.getStringList("commands"));
            pkg.setFlyMinutes(s.getInt("fly-minutes", 0));
            pkg.setEnabled(s.getBoolean("enabled", true));

            String matName = s.getString("icon", "PAPER");
            Material mat = Material.matchMaterial(matName);
            pkg.setIconMaterial(mat != null ? mat : Material.PAPER);

            target.put(id.toLowerCase(), pkg);
        }
    }

    // ---- Bank package getters ----

    public TopupPackage getBankPackage(String id) {
        return bankPackages.get(id.toLowerCase());
    }

    public List<TopupPackage> getEnabledBankPackages() {
        return bankPackages.values().stream().filter(TopupPackage::isEnabled).toList();
    }

    /** Find a bank package by its price amount (VND). */
    public TopupPackage getBankPackageByPrice(long price) {
        return bankPackages.values().stream()
                .filter(p -> p.isEnabled() && Math.round(p.getPrice()) == price)
                .findFirst().orElse(null);
    }

    // ---- Card package getters ----

    public TopupPackage getCardPackage(String id) {
        return cardPackages.get(id.toLowerCase());
    }

    public List<TopupPackage> getEnabledCardPackages() {
        return cardPackages.values().stream().filter(TopupPackage::isEnabled).toList();
    }

    /** Find a card package by its denomination (VND). */
    public TopupPackage getCardPackageByPrice(long price) {
        return cardPackages.values().stream()
                .filter(p -> p.isEnabled() && Math.round(p.getPrice()) == price)
                .findFirst().orElse(null);
    }

    // ---- Combined getters ----

    public TopupPackage getCoinPackage(String id) {
        TopupPackage pkg = bankPackages.get(id.toLowerCase());
        return pkg != null ? pkg : cardPackages.get(id.toLowerCase());
    }

    public Collection<TopupPackage> getAllCoinPackages() {
        List<TopupPackage> all = new ArrayList<>(bankPackages.values());
        all.addAll(cardPackages.values());
        return all;
    }

    public List<TopupPackage> getEnabledCoinPackages() {
        List<TopupPackage> all = new ArrayList<>(getEnabledBankPackages());
        all.addAll(getEnabledCardPackages());
        return all;
    }
}
