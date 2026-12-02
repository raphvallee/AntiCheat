package me.raph.anticheat.integration.grim;

import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.network.ConnectionManager;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

import java.util.function.Supplier;

/**
 * Entry point of the optional Grim bridge, safe to load without Grim.
 *
 * <p>This class never names a GrimAPI type. {@link GrimBridge} does, and it is only touched after the GrimAC plugin
 * was found enabled, so without Grim no GrimAPI class is ever loaded and the plugin runs as usual. The plugin
 * declares GrimAC as a soft dependency, so Grim is enabled first when it is installed.
 */
public final class GrimIntegration {

    /**
     * Name of Grim's plugin, from its {@code plugin.yml}.
     */
    public static final String PLUGIN_NAME = "GrimAC";

    private final GrimBridge bridge;

    private GrimIntegration(GrimBridge bridge) {
        this.bridge = bridge;
    }

    /**
     * Subscribes to Grim's events if GrimAC is installed and enabled. Main thread, on enable.
     *
     * @return the running bridge, or {@code null} without Grim or when its API cannot be used
     */
    public static @Nullable GrimIntegration start(Plugin plugin, ConnectionManager connections,
                                                  Supplier<PluginConfig> config) {
        Plugin grim = plugin.getServer().getPluginManager().getPlugin(PLUGIN_NAME);
        if (grim == null || !grim.isEnabled()) {
            return null;
        }
        try {
            GrimIntegration integration = new GrimIntegration(GrimBridge.start(plugin, connections, config));
            plugin.getSLF4JLogger().info("Grim bridge active (GrimAC {}): prediction offsets reach PredictionHandler checks",
                    grim.getPluginMeta().getVersion());
            return integration;
        } catch (RuntimeException | LinkageError e) {
            // An incompatible Grim version: run without the bridge rather than fail to enable.
            plugin.getSLF4JLogger().warn("GrimAC is installed but its API could not be used, the Grim bridge is off", e);
            return null;
        }
    }

    /**
     * Unsubscribes from Grim's events. Main thread, on disable.
     */
    public void stop() {
        bridge.close();
    }
}
