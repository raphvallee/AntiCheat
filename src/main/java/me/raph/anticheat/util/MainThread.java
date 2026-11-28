package me.raph.anticheat.util;

import org.bukkit.plugin.Plugin;

/**
 * Runs side effects (messages, commands, kicks) on the server main thread.
 */
public final class MainThread {

    private MainThread() {
    }

    /**
     * Runs {@code task} now if already on the main thread, otherwise on the next tick. Skipped once the plugin is disabled.
     */
    public static void run(Plugin plugin, Runnable task) {
        if (!plugin.isEnabled()) {
            return;
        }
        if (plugin.getServer().isPrimaryThread()) {
            task.run();
        } else {
            plugin.getServer().getScheduler().runTask(plugin, task);
        }
    }

    public static void runNextTick(Plugin plugin, Runnable task) {
        if (!plugin.isEnabled()) {
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, task);
    }
}
