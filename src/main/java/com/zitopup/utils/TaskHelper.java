package com.zitopup.utils;

import com.zitopup.ZiTopup;
import org.bukkit.Bukkit;

/**
 * Thin wrapper around Bukkit scheduler for readable async/sync calls.
 */
public final class TaskHelper {

    private TaskHelper() {}

    public static void runAsync(ZiTopup plugin, Runnable task) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, task);
    }

    public static void runSync(ZiTopup plugin, Runnable task) {
        if (Bukkit.isPrimaryThread()) {
            task.run();
            return;
        }
        Bukkit.getScheduler().runTask(plugin, task);
    }
}
