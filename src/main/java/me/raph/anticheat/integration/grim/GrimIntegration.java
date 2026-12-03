package me.raph.anticheat.integration.grim;

import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.network.ConnectionManager;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.function.Supplier;

/**
 * Entry point of the optional Grim bridge, safe to load without Grim.
 *
 * <p>This class names no Grim type. {@link GrimBridge} and {@link GrimInternals} do, and they are only touched once
 * GrimAC is enabled and is an official release this plugin supports ({@link GrimBuild}). Without it, no Grim class
 * is ever loaded, {@code PredictionHandler} checks receive nothing and the rest of the plugin runs as usual. The
 * plugin declares GrimAC as a soft dependency, so Grim is enabled first when it is installed.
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
     * Starts reading Grim's movement simulation if the supported GrimAC release is installed. Main thread, on enable.
     *
     * @return the running bridge, or {@code null} without Grim, with another Grim build, or when it cannot be read
     */
    public static @Nullable GrimIntegration start(Plugin plugin, ConnectionManager connections,
                                                  Supplier<PluginConfig> config) {
        Plugin grim = plugin.getServer().getPluginManager().getPlugin(PLUGIN_NAME);
        if (grim == null || !grim.isEnabled()) {
            return null;
        }
        String version = grim.getPluginMeta().getVersion();
        String reason;
        try {
            reason = GrimBuild.unsupportedReason(version, jar(grim));
        } catch (URISyntaxException | RuntimeException e) {
            reason = "could not locate the GrimAC jar: " + e;
        }
        if (reason != null) {
            plugin.getSLF4JLogger().warn("Grim bridge off, PredictionHandler checks will not run: {}", reason);
            return null;
        }
        try {
            GrimIntegration integration = new GrimIntegration(GrimBridge.start(plugin, connections, config));
            plugin.getSLF4JLogger().info("Grim bridge active (GrimAC {}): Grim's movement simulation reaches "
                    + "PredictionHandler checks", version);
            return integration;
        } catch (RuntimeException | LinkageError e) {
            // Should not happen with a verified build. Run without the bridge rather than fail to enable.
            plugin.getSLF4JLogger().warn("Grim bridge off: GrimAC {} could not be read", version, e);
            return null;
        }
    }

    private static Path jar(Plugin grim) throws URISyntaxException {
        return Path.of(grim.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    /**
     * Stops reading Grim. Main thread, on disable.
     */
    public void stop() {
        bridge.close();
    }
}
