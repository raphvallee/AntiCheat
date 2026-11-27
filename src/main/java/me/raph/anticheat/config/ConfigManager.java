package me.raph.anticheat.config;

import org.bukkit.plugin.java.JavaPlugin;

/**
 * Holds the current {@link PluginConfig} and rebuilds it from disk on reload.
 */
public final class ConfigManager {

    private final JavaPlugin plugin;
    private volatile PluginConfig current;

    public ConfigManager(JavaPlugin plugin) {
        this.plugin = plugin;
        plugin.saveDefaultConfig();
        this.current = read();
    }

    /**
     * Re-reads {@code config.yml}. Main thread only.
     */
    public PluginConfig reload() {
        current = read();
        return current;
    }

    public PluginConfig get() {
        return current;
    }

    private PluginConfig read() {
        plugin.reloadConfig();
        return PluginConfig.load(plugin.getConfig(), plugin.getSLF4JLogger());
    }
}
