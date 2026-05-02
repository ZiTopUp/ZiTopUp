package com.zitopup.managers;

import com.zitopup.ZiTopup;
import com.zitopup.models.TopupPackage;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.*;

/**
 * Loads and caches regular top-up packages from shop/packages.yml.
 */
public class PackageManager {

    private final ZiTopup plugin;
    private final Map<String, TopupPackage> packages = new LinkedHashMap<>();

    public PackageManager(ZiTopup plugin) {
        this.plugin = plugin;
    }

    public void loadPackages() {
        packages.clear();
        File file = new File(plugin.getDataFolder(), "shop/packages.yml");
        if (!file.exists()) {
            plugin.saveResource("shop/packages.yml", false);
        }
        FileConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = cfg.getConfigurationSection("packages");
        if (section == null) {
            plugin.getLogger().warning("[ZiTopup] shop/packages.yml has no 'packages' section!");
            return;
        }

        for (String id : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(id);
            if (s == null) continue;

            TopupPackage pkg = new TopupPackage();
            pkg.setId(id);
            pkg.setDisplayName(s.getString("display-name", id));

            // New rank-package schema
            double bankPrice = s.getDouble("bank-price", 0);
            pkg.setBankPrice(bankPrice);
            pkg.setPrice(bankPrice);  // legacy price alias for display/compat
            pkg.setCoinPrice(s.getLong("coin-price", 0));
            pkg.setRankName(s.getString("rank-name", ""));
            pkg.setRankDurationDays(s.getInt("rank-duration", 0));
            pkg.setRenewable(s.getBoolean("renewable", true));
            pkg.setCommands(s.getStringList("commands"));

            // Renewal config
            pkg.setRenewalBankPrice(s.getDouble("renewal-bank-price", 0));
            pkg.setRenewalCoinPrice(s.getLong("renewal-coin-price", 0));
            pkg.setRenewalDurationDays(s.getInt("renewal-duration", 0));
            pkg.setRenewalFlyMinutes(s.getInt("renewal-fly-minutes", 0));

            // Bonus fly for new purchase
            pkg.setFlyMinutes(s.getInt("fly-minutes", 0));

            pkg.setPermission(s.getString("permission", ""));
            pkg.setEnabled(s.getBoolean("enabled", true));

            String matName = s.getString("icon", "PAPER");
            Material mat = Material.matchMaterial(matName);
            pkg.setIconMaterial(mat != null ? mat : Material.PAPER);

            // Load note (rank benefit)
            if (s.isList("note")) {
                pkg.setNote(s.getStringList("note"));
            }

            packages.put(id.toLowerCase(), pkg);
        }
        plugin.getLogger().info("[ZiTopup] Loaded " + packages.size() + " package(s) from shop/packages.yml.");
    }

    public TopupPackage getPackage(String id) {
        return packages.get(id.toLowerCase());
    }

    public Collection<TopupPackage> getAllPackages() {
        return packages.values();
    }

    public List<TopupPackage> getEnabledPackages() {
        return packages.values().stream()
                .filter(TopupPackage::isEnabled)
                .toList();
    }

    public boolean packageExists(String id) {
        return packages.containsKey(id.toLowerCase());
    }
}
