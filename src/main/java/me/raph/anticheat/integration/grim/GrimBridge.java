package me.raph.anticheat.integration.grim;

import ac.grim.grimac.api.AbstractCheck;
import ac.grim.grimac.api.GrimAPIProvider;
import ac.grim.grimac.api.GrimAbstractAPI;
import ac.grim.grimac.api.GrimUser;
import ac.grim.grimac.api.event.EventBus;
import ac.grim.grimac.api.event.ListenerPriority;
import ac.grim.grimac.api.event.events.CompletePredictionEvent;
import ac.grim.grimac.api.event.events.FlagEvent;
import ac.grim.grimac.api.plugin.GrimPlugin;
import me.raph.anticheat.config.GrimConfig;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.network.ConnectionManager;
import me.raph.anticheat.network.IntegrationInput;
import me.raph.anticheat.network.PlayerConnection;
import org.bukkit.plugin.Plugin;

import java.util.function.Supplier;

/**
 * Listens to Grim through its public API (GrimAPI, MIT licensed) and turns its events into
 * {@link IntegrationInput}s. Never uses Grim's internals: they are GPL licensed and change without notice.
 *
 * <p>Only loaded by {@link GrimIntegration} once GrimAC was found: this class names GrimAPI types.
 *
 * <h2>Threads and ordering</h2>
 * Grim calls these handlers on the player's Netty thread, while it processes a packet. Like the capture listener,
 * they only touch the player's {@link PlayerConnection}: they copy the values into a record and offer it to the
 * inbox, and the main thread processes it in network order. Grim runs its own copy of PacketEvents, so the order
 * against this framework's capture follows the Netty pipeline, not listener priorities: usually the result for a
 * movement packet is queued right <em>before</em> that packet, but not always (see
 * {@link me.raph.anticheat.update.PredictionUpdate}).
 *
 * <h2>Setbacks</h2>
 * Only one plugin should set players back. By default Grim keeps its own flags and setbacks.
 * {@code framework.grim.cancel-grim-predictions} cancels {@link CompletePredictionEvent}: Grim then neither flags
 * Simulation nor sets back for that movement. {@code cancel-grim-flags} cancels every {@link FlagEvent}: Grim still
 * simulates and fires its flag events, but neither alerts, punishes nor sets back. With either one on, this
 * plugin's {@code PredictionHandler} checks own movement setbacks.
 */
final class GrimBridge {

    static final String SOURCE = "Grim";

    private final GrimAbstractAPI api;
    private final GrimPlugin owner;
    private final ConnectionManager connections;
    private final Supplier<PluginConfig> config;

    private GrimBridge(GrimAbstractAPI api, GrimPlugin owner, ConnectionManager connections,
                       Supplier<PluginConfig> config) {
        this.api = api;
        this.owner = owner;
        this.connections = connections;
        this.config = config;
    }

    static GrimBridge start(Plugin plugin, ConnectionManager connections, Supplier<PluginConfig> config) {
        GrimAbstractAPI api = plugin.getServer().getServicesManager().load(GrimAbstractAPI.class);
        if (api == null) {
            api = GrimAPIProvider.get();
        }
        GrimBridge bridge = new GrimBridge(api, api.getGrimPlugin(plugin), connections, config);
        bridge.subscribe();
        return bridge;
    }

    private void subscribe() {
        EventBus bus = api.getEventBus();
        // ignoreCancelled: the offset is worth reading even when another plugin cancelled Grim's handling of it.
        bus.get(CompletePredictionEvent.class)
                .onCompletePrediction(owner, this::onPrediction, ListenerPriority.NORMAL, true);
        // Not ignoreCancelled: a flag another plugin already cancelled never happened for Grim either.
        bus.get(FlagEvent.class).onFlagSupplier(owner, this::onFlag, ListenerPriority.NORMAL, false);
    }

    void close() {
        api.getEventBus().unregisterAllListeners(owner);
    }

    /**
     * Netty thread. Returns the new cancelled state of the event.
     */
    private boolean onPrediction(GrimUser user, AbstractCheck check, double offset, boolean cancelled) {
        GrimConfig grim = config.get().framework().grim();
        if (!grim.enabled()) {
            return cancelled;
        }
        offer(user, new IntegrationInput.Prediction(SOURCE, offset));
        return cancelled || grim.cancelGrimPredictions();
    }

    /**
     * Netty thread (or wherever Grim flags). Returns the new cancelled state of the event.
     */
    private boolean onFlag(GrimUser user, AbstractCheck check, Supplier<String> verbose, boolean cancelled) {
        GrimConfig grim = config.get().framework().grim();
        if (!grim.enabled()) {
            return cancelled;
        }
        if (grim.mirrorFlags()) {
            // The verbose text is built lazily from a buffer Grim reuses: read it now, on this thread.
            // Grim adds the violation after the event, so its VL after this flag is one more.
            offer(user, new IntegrationInput.ExternalFlag(SOURCE, check.getCheckName(), check.getViolations() + 1.0,
                    verbose.get()));
        }
        return cancelled || grim.cancelGrimFlags();
    }

    private void offer(GrimUser user, IntegrationInput input) {
        PlayerConnection connection = connections.get(user.getUniqueId());
        if (connection != null) {
            connection.inbox().offer(input);
        }
    }
}
