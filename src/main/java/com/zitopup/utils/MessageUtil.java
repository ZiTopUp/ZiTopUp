package com.zitopup.utils;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Utility for loading and resolving messages from messages.yml.
 */
public class MessageUtil {

    private final FileConfiguration messages;
    private final String prefix;

    public MessageUtil(File dataFolder, InputStream defaultStream, String prefix) {
        File msgFile = new File(dataFolder, "messages.yml");
        messages = YamlConfiguration.loadConfiguration(msgFile);

        // Merge defaults from JAR
        if (defaultStream != null) {
            YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                    new InputStreamReader(defaultStream, StandardCharsets.UTF_8));
            messages.setDefaults(defaults);
            messages.options().copyDefaults(true);
            try {
                messages.save(msgFile);
            } catch (IOException ignored) {
                // Keep running even if we cannot persist merged defaults.
            }
        }
        this.prefix = prefix;
    }

    /**
     * Get a message from messages.yml, colorised.
     * Uses the plugin prefix unless the key starts with a raw section.
     */
    public String get(String key) {
        String raw = messages.getString(key, "&c[Missing message: " + key + "]");
        return color(raw);
    }

    /**
     * Get a message and apply placeholder replacements.
     * Pass alternating key-value pairs: key1, val1, key2, val2, ...
     */
    public String get(String key, Object... replacements) {
        String msg = get(key);
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            msg = msg.replace("{" + replacements[i] + "}", String.valueOf(replacements[i + 1]));
        }
        return msg;
    }

    /** Get with prefix prepended. */
    public String getWithPrefix(String key, Object... replacements) {
        return color(prefix) + get(key, replacements);
    }

    public static String color(String s) {
        if (s == null) return "";
        return s.replaceAll("(?i)&([0-9A-FK-ORX])", "§$1");
    }

    public static String stripColor(String s) {
        if (s == null) return "";
        return color(s).replaceAll("(?i)§[0-9A-FK-ORX]", "");
    }
}
