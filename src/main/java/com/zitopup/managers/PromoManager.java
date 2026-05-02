package com.zitopup.managers;

import com.zitopup.ZiTopup;
import com.zitopup.models.PromoSchedule;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * Loads promotional schedules from promos.yml, provides the current
 * active bonus, and starts a scheduler that fires bossbar / broadcast updates.
 */
public class PromoManager {

    private final ZiTopup plugin;
    private final Map<String, PromoSchedule> promos = new LinkedHashMap<>();
    private BukkitTask schedulerTask;
    /** Track which promos were active on last tick to detect transitions. */
    private final Set<String> previouslyActive = new HashSet<>();

    private FileConfiguration promosCfg;
    private File promosFile;

    public PromoManager(ZiTopup plugin) {
        this.plugin = plugin;
    }

    public void loadPromos() {
        promos.clear();
        promosFile = new File(plugin.getDataFolder(), "promos.yml");
        if (!promosFile.exists()) plugin.saveResource("promos.yml", false);

        promosCfg = YamlConfiguration.loadConfiguration(promosFile);
        ConfigurationSection section = promosCfg.getConfigurationSection("promos");
        if (section == null) {
            plugin.getLogger().warning("[ZiTopup] promos.yml has no 'promos' section!");
            return;
        }
        for (String id : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(id);
            if (s == null) continue;
            PromoSchedule p = new PromoSchedule();
            p.setId(id);
            p.setDisplayName(s.getString("display-name", id));
            p.setEnabled(s.getBoolean("enabled", false));
            p.setRecurring(s.getString("recurring", "none"));
            p.setStartEpoch(s.getLong("start-epoch", 0));
            p.setEndEpoch(s.getLong("end-epoch", 0));
            p.setStartHour(s.getInt("start-hour", 0));
            p.setStartMinute(s.getInt("start-minute", 0));
            p.setEndHour(s.getInt("end-hour", 23));
            p.setEndMinute(s.getInt("end-minute", 59));
            p.setStartDay(s.getString("start-day", "1"));
            p.setBonusPercent(s.getInt("bonus-percent", 0));
            p.setShowBossBar(s.getBoolean("show-bossbar", true));
            p.setBossBarText(s.getString("bossbar-text", "&e⭐ PROMO: +{bonus}% xu! Còn {time}!"));
            promos.put(id, p);
        }
        plugin.getLogger().info("[ZiTopup] Loaded " + promos.size() + " promo schedule(s).");
    }

    public void startScheduler() {
        if (schedulerTask != null) schedulerTask.cancel();
        long interval = plugin.getConfig().getLong("bossbar.update-interval", 40);
        schedulerTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, interval, interval);
    }

    private void tick() {
        for (PromoSchedule promo : promos.values()) {
            boolean nowActive = promo.isActiveNow();
            boolean wasActive = previouslyActive.contains(promo.getId());

            if (nowActive && !wasActive) {
                // Promo just started → broadcast
                broadcast(plugin.getConfig().getString("prefix", "&8[&6ZiTopup&8] &r")
                        + plugin.getConfig().getString("messages.promo-started-broadcast",
                          "&6[PROMO] &eKhuyến mãi &f{name} &evừa bắt đầu! +{bonus}% xu khi nạp!")
                          .replace("{name}",  promo.getDisplayName())
                          .replace("{bonus}", String.valueOf(promo.getBonusPercent())));
                previouslyActive.add(promo.getId());

            } else if (!nowActive && wasActive) {
                // Promo just ended → broadcast
                broadcast(plugin.getConfig().getString("prefix", "&8[&6ZiTopup&8] &r")
                        + plugin.getConfig().getString("messages.promo-ended-broadcast",
                          "&7[PROMO] &fKhuyến mãi &7{name} &fđã kết thúc.")
                          .replace("{name}", promo.getDisplayName()));
                previouslyActive.remove(promo.getId());
                plugin.getBossBarManager().removePromoBar(promo.getId());
            }

            if (nowActive && promo.isShowBossBar()
                    && plugin.getConfig().getBoolean("bossbar.enabled", true)) {
                String text = promo.getBossBarText()
                        .replace("{name}",  promo.getDisplayName())
                        .replace("{bonus}", String.valueOf(promo.getBonusPercent()))
                        .replace("{time}",  promo.remainingFormatted());
                plugin.getBossBarManager().updatePromoBar(promo.getId(), text);
            }
        }
    }

    private void broadcast(String msg) {
        plugin.getServer().broadcastMessage(color(msg));
    }

    private String color(String s) {
        return org.bukkit.ChatColor.translateAlternateColorCodes('&', s);
    }

    /** Returns total active bonus percent (sum of all active promos). */
    public int getActiveBonusPercent() {
        return promos.values().stream()
                .filter(PromoSchedule::isActiveNow)
                .mapToInt(PromoSchedule::getBonusPercent)
                .sum();
    }

    public Collection<PromoSchedule> getAllPromos() {
        return Collections.unmodifiableCollection(promos.values());
    }

    public PromoSchedule getPromo(String id) {
        return promos.get(id);
    }

    /** Toggle a promo on/off and persist change to promos.yml. */
    public void setPromoEnabled(String id, boolean enabled) {
        PromoSchedule p = promos.get(id);
        if (p == null) return;
        p.setEnabled(enabled);
        promosCfg.set("promos." + id + ".enabled", enabled);
        try {
            promosCfg.save(promosFile);
        } catch (IOException e) {
            plugin.getLogger().warning("[ZiTopup] Could not save promos.yml: " + e.getMessage());
        }
        if (!enabled) {
            plugin.getBossBarManager().removePromoBar(id);
            previouslyActive.remove(id);
        }
    }

    public void stopScheduler() {
        if (schedulerTask != null) schedulerTask.cancel();
    }
}
