package com.zitopup.managers;

import com.zitopup.ZiTopup;
import com.zitopup.models.TopupPackage;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.*;

/**
 * Manages shop organization — loads packages from multiple YAML files:
 * - shop/packages.yml     → regular packages (rank/purchase, no fly)
 * - shop/fly_sell.yml     → fly packages
 * - shop/coin.yml         → coin packages (handled via CoinManager)
 */
public class ShopManager {

    private final ZiTopup plugin;
    private final Map<String, TopupPackage> packages = new LinkedHashMap<>();
    private final Map<String, TopupPackage> flyPackages = new LinkedHashMap<>();
    /** Whether buying fly again stacks on existing time (true) or overwrites (false). */
    private boolean flyStackOnRepurchase = true;

    public ShopManager(ZiTopup plugin) {
        this.plugin = plugin;
    }

    public void loadShop() {
        loadPackagesFromFile("shop/packages.yml", packages);
        loadFlyPackages();
    }

    private void loadPackagesFromFile(String filePath, Map<String, TopupPackage> target) {
        target.clear();
        File file = new File(plugin.getDataFolder(), filePath);
        if (!file.exists()) {
            plugin.saveResource(filePath, false);
        }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = cfg.getConfigurationSection("packages");
        if (section == null) {
            plugin.getLogger().warning("[ZiTopup] " + filePath + " has no 'packages' section!");
            return;
        }

        for (String id : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(id);
            if (s == null) continue;

            TopupPackage pkg = loadPackageFromSection(id, s);
            target.put(id.toLowerCase(), pkg);
        }
        plugin.getLogger().info("[ZiTopup] Loaded " + target.size() + " package(s) from " + filePath);
    }

    // ── Load fly packages with new schema ──────────────────────────────────

    private void loadFlyPackages() {
        flyPackages.clear();
        File file = new File(plugin.getDataFolder(), "shop/fly_sell.yml");
        if (!file.exists()) {
            plugin.saveResource("shop/fly_sell.yml", false);
        }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);

        // Read global settings
        flyStackOnRepurchase = cfg.getBoolean("settings.stack-on-repurchase", true);

        ConfigurationSection section = cfg.getConfigurationSection("packages");
        if (section == null) {
            plugin.getLogger().warning("[ZiTopup] shop/fly_sell.yml has no 'packages' section!");
            return;
        }

        for (String id : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(id);
            if (s == null) continue;

            TopupPackage pkg = new TopupPackage();
            pkg.setId(id);
            pkg.setDisplayName(s.getString("display-name", id));
            pkg.setBankPrice(s.getDouble("bank-price", 0));
            pkg.setPrice(pkg.getBankPrice()); // legacy alias
            pkg.setCoinPrice(s.getLong("coin-price", 0));
            pkg.setFlyMinutes(s.getInt("duration", 0));
            pkg.setCommands(s.getStringList("commands"));
            pkg.setPermission(s.getString("permission", ""));
            pkg.setEnabled(s.getBoolean("enabled", true));

            String matName = s.getString("icon", "FEATHER");
            Material mat = Material.matchMaterial(matName);
            pkg.setIconMaterial(mat != null ? mat : Material.FEATHER);

            flyPackages.put(id.toLowerCase(), pkg);
        }
        plugin.getLogger().info("[ZiTopup] Loaded " + flyPackages.size() + " fly package(s) from shop/fly_sell.yml"
                + " (stack-on-repurchase=" + flyStackOnRepurchase + ")");
    }

    // ── Load regular packages (packages.yml) ──────────────────────────────

    private TopupPackage loadPackageFromSection(String id, ConfigurationSection s) {
        TopupPackage pkg = new TopupPackage();
        pkg.setId(id);
        pkg.setDisplayName(s.getString("display-name", id));
        pkg.setPrice(s.getDouble("price", 0));
        pkg.setVaultAmount(s.getLong("vault-amount", 0));
        pkg.setPlayerPointsAmount(s.getInt("playerpoints-amount", 0));
        pkg.setCoinsEngineAmount(s.getDouble("coinsengine-amount", 0));
        pkg.setCoinsEngineCurrency(s.getString("coinsengine-currency",
                plugin.getConfig().getString("hooks.coinsengine.currency", "Coins")));
        pkg.setBonusPercent(s.getInt("bonus-percent", 0));
        pkg.setCommands(s.getStringList("commands"));
        pkg.setLuckpermsGroup(s.getString("luckperms-group", ""));
        pkg.setGroupDuration(s.getInt("group-duration", 0));
        pkg.setGroupDuplicateAction(s.getString("group-duplicate-action", ""));
        pkg.setFlyMinutes(s.getInt("fly-minutes", 0));
        pkg.setPermission(s.getString("permission", ""));
        pkg.setEnabled(s.getBoolean("enabled", true));

        String matName = s.getString("icon", "PAPER");
        Material mat = Material.matchMaterial(matName);
        pkg.setIconMaterial(mat != null ? mat : Material.PAPER);

        return pkg;
    }

    public TopupPackage getPackage(String id) {
        return packages.get(id.toLowerCase());
    }

    public TopupPackage getFlyPackage(String id) {
        return flyPackages.get(id.toLowerCase());
    }

    public TopupPackage getAnyPackage(String id) {
        TopupPackage pkg = packages.get(id.toLowerCase());
        if (pkg == null) pkg = flyPackages.get(id.toLowerCase());
        return pkg;
    }

    public Collection<TopupPackage> getAllPackages() {
        return packages.values();
    }

    public Collection<TopupPackage> getAllFlyPackages() {
        return flyPackages.values();
    }

    public List<TopupPackage> getEnabledPackages() {
        return packages.values().stream()
                .filter(TopupPackage::isEnabled)
                .toList();
    }

    public List<TopupPackage> getEnabledFlyPackages() {
        return flyPackages.values().stream()
                .filter(TopupPackage::isEnabled)
                .toList();
    }

    public boolean packageExists(String id) {
        return packages.containsKey(id.toLowerCase()) || flyPackages.containsKey(id.toLowerCase());
    }

    /** Whether fly time stacks on repurchase (true) or overwrites (false). */
    public boolean isFlyStackOnRepurchase() {
        return flyStackOnRepurchase;
    }
}
