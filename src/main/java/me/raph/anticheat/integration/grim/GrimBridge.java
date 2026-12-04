package me.raph.anticheat.integration.grim;

import ac.grim.grimac.api.AbstractCheck;
import ac.grim.grimac.api.GrimAPIProvider;
import ac.grim.grimac.api.GrimAbstractAPI;
import ac.grim.grimac.api.GrimUser;
import ac.grim.grimac.api.event.ListenerPriority;
import ac.grim.grimac.api.event.events.CompletePredictionEvent;
import ac.grim.grimac.api.event.events.FlagEvent;
import ac.grim.grimac.api.plugin.GrimPlugin;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.network.ConnectionManager;
import me.raph.anticheat.network.IntegrationInput;
import me.raph.anticheat.network.PlayerConnection;
import me.raph.anticheat.update.PredictionUpdate;
import org.bukkit.plugin.Plugin;

import java.util.function.Supplier;

/**
 * Reads every move Grim's prediction engine simulated and queues it for this plugin's checks. Only loaded by
 * {@link GrimIntegration} once the supported Grim release was found ({@link GrimBuild}).
 *
 * <p>Works in parallel with Grim, never in its place: it listens to {@link CompletePredictionEvent} at
 * {@code MONITOR} and never changes whether it is cancelled, so Grim flags and sets back exactly as it would without
 * this plugin. It also listens to {@link FlagEvent}, the same way, to tell recordings when Grim flagged their player
 * (an independent witness).
 *
 * <h2>Threads and ordering</h2>
 * Grim fires the event on the player's Netty thread, while it handles the move. The handler copies Grim's state into
 * a {@link PredictionUpdate} ({@link GrimInternals}) and offers it to the player's inbox, like the capture listener
 * does for packets; the main thread processes it in network order. Grim runs its own copy of PacketEvents, so the
 * order against this framework's capture of the same packet follows the Netty pipeline: usually the update is
 * queued just before that packet, but not always. {@link PredictionUpdate#to()} identifies the move.
 */
final class GrimBridge {

    static final String SOURCE = "Grim";

    private final GrimAbstractAPI api;
    private final GrimPlugin owner;
    private final ConnectionManager connections;
    private final Supplier<PluginConfig> config;
    private final GrimIntegration.Witness witness;

    private GrimBridge(GrimAbstractAPI api, GrimPlugin owner, ConnectionManager connections,
                       Supplier<PluginConfig> config, GrimIntegration.Witness witness) {
        this.api = api;
        this.owner = owner;
        this.connections = connections;
        this.config = config;
        this.witness = witness;
    }

    static GrimBridge start(Plugin plugin, ConnectionManager connections, Supplier<PluginConfig> config,
                            GrimIntegration.Witness witness) {
        GrimAbstractAPI api = plugin.getServer().getServicesManager().load(GrimAbstractAPI.class);
        if (api == null) {
            api = GrimAPIProvider.get();
        }
        GrimBridge bridge = new GrimBridge(api, api.getGrimPlugin(plugin), connections, config, witness);
        // MONITOR and ignoreCancelled false: read every simulated move, after any plugin that changes the event.
        api.getEventBus().get(CompletePredictionEvent.class)
                .onCompletePrediction(bridge.owner, bridge::onPrediction, ListenerPriority.MONITOR, false);
        api.getEventBus().get(FlagEvent.class).onFlagSupplier(bridge.owner, bridge::onFlag, ListenerPriority.MONITOR,
                false);
        return bridge;
    }

    void close() {
        api.getEventBus().unregisterAllListeners(owner);
    }

    /**
     * Netty thread. Returns the event's cancelled state unchanged: Grim decides what to do with its own result.
     */
    private boolean onPrediction(GrimUser user, AbstractCheck check, double offset, boolean cancelled) {
        if (!config.get().framework().grim().enabled()) {
            return cancelled;
        }
        PlayerConnection connection = connections.get(user.getUniqueId());
        if (connection == null) {
            return cancelled;
        }
        PredictionUpdate update = GrimInternals.read(user, offset);
        if (update != null) {
            connection.inbox().offer(new IntegrationInput.Prediction(update));
        }
        return cancelled;
    }

    /**
     * Grim's thread. A flag another plugin cancelled did not count, so it is not reported. Returns the cancelled
     * state unchanged.
     */
    private boolean onFlag(GrimUser user, AbstractCheck check, Supplier<String> verbose, boolean cancelled) {
        if (!cancelled) {
            String text = verbose == null ? null : verbose.get();
            witness.flagged(user.getUniqueId(), check.getCheckName(), check.getViolations(),
                    text == null ? "" : text);
        }
        return cancelled;
    }
}
