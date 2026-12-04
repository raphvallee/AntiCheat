package me.raph.anticheat.integration.grim;

import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.network.ConnectionManager;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Entry point of the optional Grim bridge, safe to load without Grim.
 *
 * <p>This class names no Grim type. {@link GrimBridge} and {@link GrimInternals} do, and they are only touched once
 * GrimAC is enabled and is an official release this plugin supports ({@link GrimBuild}). Without it, no Grim class
 * is ever loaded, {@code PredictionHandler} checks receive nothing and the rest of the plugin runs as usual. The
 * plugin declares GrimAC as a soft dependency, so Grim is enabled first when it is installed.
 *
 * <h2>Server reloads</h2>
 * Grim does not survive {@code /bukkit:reload} (tested with 2.3.74): it no longer simulates the players who were
 * online during the reload until they rejoin, and with ViaVersion installed its packet handling stops for everyone
 * until a restart. After a reload the bridge therefore runs {@link GrimStatus.State#LIMITED limited}, or stays
 * {@link GrimStatus.State#OFF off} when ViaVersion is installed, and says so in its {@link #status()}.
 */
public final class GrimIntegration {

    /**
     * Name of Grim's plugin, from its {@code plugin.yml}.
     */
    public static final String PLUGIN_NAME = "GrimAC";

    /**
     * Name of ViaVersion's plugin: with it, a reload breaks Grim's packet handling.
     */
    static final String VIAVERSION = "ViaVersion";

    /**
     * Told about every flag Grim gives (not cancelled), as an independent witness for recordings. Called on
     * whatever thread Grim flags on.
     */
    @FunctionalInterface
    public interface Witness {

        Witness NONE = (player, check, vl, verbose) -> {
        };

        void flagged(UUID player, String check, double vl, String verbose);
    }

    private final @Nullable GrimBridge bridge;
    private final GrimStatus status;

    private GrimIntegration(@Nullable GrimBridge bridge, GrimStatus status) {
        this.bridge = bridge;
        this.status = status;
    }

    /**
     * Starts reading Grim's movement simulation if the supported GrimAC release is installed and usable. Main
     * thread, on enable. Logs the outcome.
     *
     * @param reloaded whether this enable is a server reload ({@link me.raph.anticheat.ServerReload})
     * @param witness  told about Grim's flags
     */
    public static GrimIntegration start(Plugin plugin, ConnectionManager connections, Supplier<PluginConfig> config,
                                        boolean reloaded, Witness witness) {
        Plugin grim = plugin.getServer().getPluginManager().getPlugin(PLUGIN_NAME);
        if (grim == null || !grim.isEnabled()) {
            return new GrimIntegration(null, GrimStatus.notInstalled());
        }
        String version = grim.getPluginMeta().getVersion();
        String reason;
        try {
            reason = GrimBuild.unsupportedReason(version, jar(grim));
        } catch (URISyntaxException | RuntimeException e) {
            reason = "Could not locate the GrimAC jar: " + e;
        }
        if (reason != null) {
            return off(plugin, reason + ".", false);
        }
        Plugin via = plugin.getServer().getPluginManager().getPlugin(VIAVERSION);
        if (reloaded && via != null && via.isEnabled()) {
            return off(plugin, "The server was reloaded with ViaVersion installed, which stops Grim's packet handling"
                    + " (Grim does not check anyone). Restart the server to restore it.", true);
        }
        GrimBridge bridge;
        try {
            bridge = GrimBridge.start(plugin, connections, config, witness);
        } catch (RuntimeException | LinkageError e) {
            // Should not happen with a verified build. Run without the bridge rather than fail to enable.
            plugin.getSLF4JLogger().warn("Grim bridge off: GrimAC {} could not be read", version, e);
            return new GrimIntegration(null, new GrimStatus(GrimStatus.State.OFF,
                    "GrimAC " + version + " could not be read: " + e + ".", false));
        }
        if (reloaded) {
            GrimStatus status = new GrimStatus(GrimStatus.State.LIMITED, "The server was reloaded: Grim no longer "
                    + "checks the players who were online during the reload, and the bridge gets nothing for them, "
                    + "until they rejoin. Restart the server to restore it.", true);
            plugin.getSLF4JLogger().warn("Grim bridge limited (GrimAC {}): {}", version, status.detail());
            return new GrimIntegration(bridge, status);
        }
        plugin.getSLF4JLogger().info("Grim bridge active (GrimAC {}): Grim's movement simulation reaches "
                + "PredictionHandler checks", version);
        return new GrimIntegration(bridge, new GrimStatus(GrimStatus.State.ACTIVE,
                "Reading GrimAC " + version + ".", false));
    }

    private static GrimIntegration off(Plugin plugin, String reason, boolean causedByReload) {
        plugin.getSLF4JLogger().warn("Grim bridge off, PredictionHandler checks will not run: {}", reason);
        return new GrimIntegration(null, new GrimStatus(GrimStatus.State.OFF, reason, causedByReload));
    }

    private static Path jar(Plugin grim) throws URISyntaxException {
        return Path.of(grim.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    /**
     * Whether Grim's simulation reaches {@code PredictionHandler} checks (active or limited).
     */
    public boolean isRunning() {
        return bridge != null;
    }

    public GrimStatus status() {
        return status;
    }

    /**
     * Stops reading Grim. Main thread, on disable.
     */
    public void stop() {
        if (bridge != null) {
            bridge.close();
        }
    }
}
