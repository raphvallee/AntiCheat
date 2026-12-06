package me.raph.anticheat.data;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckRegistry;
import me.raph.anticheat.config.FrameworkConfig;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.network.ConnectionManager;
import me.raph.anticheat.network.PlayerConnection;
import me.raph.anticheat.profile.Profiler;
import me.raph.anticheat.server.BukkitServerView;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.server.ServerView;
import me.raph.anticheat.server.Step;
import me.raph.anticheat.server.TraceSink;
import me.raph.anticheat.violation.Violation;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Owns the {@link PlayerData} of every online player.
 */
public final class PlayerDataManager {

    public static final long JOIN_EXEMPT_MS = 3000L;

    static final long SAVED_VL_RETENTION_MS = 30L * 60L * 1000L;

    private final Map<UUID, PlayerData> players = new ConcurrentHashMap<>();
    private final Map<UUID, SavedVl> savedVl = new ConcurrentHashMap<>();
    private final Plugin plugin;
    private final Supplier<PluginConfig> config;
    private final Consumer<Violation> violationSink;
    private final CheckRegistry registry;
    private final LongSupplier clock;
    private final ConnectionManager connections;
    private volatile boolean predictionAvailable;
    private volatile JoinHook joinHook = JoinHook.NONE;
    private volatile Profiler profiler = Profiler.NONE;
    private volatile BiConsumer<PlayerData, Outcome> outcomeListener = (data, outcome) -> {
    };

    private int secondsSinceDecay;

    public PlayerDataManager(Plugin plugin, Supplier<PluginConfig> config,
                             Consumer<Violation> violationSink, CheckRegistry registry, ConnectionManager connections) {
        this(plugin, config, violationSink, registry, System::currentTimeMillis, connections);
    }

    PlayerDataManager(Plugin plugin, Supplier<PluginConfig> config,
                      Consumer<Violation> violationSink, CheckRegistry registry, LongSupplier clock) {
        this(plugin, config, violationSink, registry, clock, new ConnectionManager());
    }

    PlayerDataManager(Plugin plugin, Supplier<PluginConfig> config, Consumer<Violation> violationSink,
                      CheckRegistry registry, LongSupplier clock, ConnectionManager connections) {
        this.plugin = plugin;
        this.config = config;
        this.violationSink = violationSink;
        this.registry = registry;
        this.clock = clock;
        this.connections = connections;
    }

    static double offlineDecay(long elapsedMs, PluginConfig config) {
        double intervals = Math.max(0L, elapsedMs) / 1000.0 / config.decayIntervalSeconds();
        return Math.floor(intervals) * config.decayAmount();
    }

    /**
     * Creates (or replaces) the data of {@code player}. Main thread only.
     */
    public PlayerData create(Player player) {
        PlayerConnection connection = connections.attach(player);
        connection.setEntityId(player.getEntityId());
        BukkitServerView server = new BukkitServerView();
        server.setProfiler(profiler);
        // Before the data exists, so a recording starts with the join itself.
        server.setSink(joinHook.sinkFor(player));
        server.step(Step.JOIN);
        PlayerData data = new PlayerData(player, plugin, config, violationSink, registry, connection, server);
        data.onOutcome(outcome -> outcomeListener.accept(data, outcome));
        data.setProfiler(profiler);
        data.setPredictionAvailable(predictionAvailable);
        data.join(JOIN_EXEMPT_MS);
        restoreVl(data);
        PlayerData previous = players.put(player.getUniqueId(), data);
        if (previous != null) {
            previous.markRemoved();
            endRecording(previous, "rejoined");
        }
        // TODO(decision): logged at info so leaks are easy to spot while testing; lower to debug once stable.
        plugin.getSLF4JLogger().info("Created data for {} ({} tracked)", player.getName(), players.size());
        return data;
    }

    /**
     * A throwaway copy of a player's data, never registered: what a fresh join builds, reading the server through
     * {@code server}. Keyframes build one to record the answers a replay asks when it starts there. Nothing it does
     * reaches the player or the server: no violation is handled, no packet is sent.
     */
    public PlayerData detached(Player player, ServerView server) {
        return new PlayerData(player, plugin, config, violation -> {
        }, registry, new PlayerConnection(null), server);
    }

    /**
     * Drops the data of {@code player}.
     */
    public void remove(Player player) {
        PlayerData data = players.remove(player.getUniqueId());
        if (data != null) {
            data.markRemoved();
            endRecording(data, "quit");
            connections.remove(data.uuid(), data.connection());
            Map<String, Double> vl = data.vlSnapshot();
            if (!vl.isEmpty()) {
                savedVl.put(data.uuid(), new SavedVl(Map.copyOf(vl), clock.getAsLong()));
            }
        }
        plugin.getSLF4JLogger().info("Removed data for {} ({} tracked)", player.getName(), players.size());
    }

    private static void endRecording(PlayerData data, String reason) {
        TraceSink sink = data.server().sink();
        if (sink != null) {
            sink.end(reason);
        }
    }

    /**
     * Times the checks of every player created from now on. Set once, before any player joins.
     */
    public void setProfiler(Profiler profiler) {
        this.profiler = profiler;
    }

    /**
     * Whether a prediction engine (the Grim bridge) is installed.
     */
    public boolean isPredictionAvailable() {
        return predictionAvailable;
    }

    private void restoreVl(PlayerData data) {
        SavedVl saved = savedVl.remove(data.uuid());
        if (saved == null) {
            return;
        }
        double decayed = offlineDecay(clock.getAsLong() - saved.savedAt(), config.get());
        for (Map.Entry<String, Double> entry : saved.vl().entrySet()) {
            Check check = data.check(entry.getKey());
            if (check != null) {
                data.apply(new ServerEvent.RestoreVl(check.id(), entry.getValue() - decayed));
            }
        }
    }

    /**
     * Whether a prediction engine (the Grim bridge) is installed, for every player now and later. Main thread.
     */
    public void setPredictionAvailable(boolean available) {
        predictionAvailable = available;
        for (PlayerData data : players.values()) {
            data.setPredictionAvailable(available);
        }
    }

    public @Nullable PlayerData get(Player player) {
        return players.get(player.getUniqueId());
    }

    public @Nullable PlayerData get(UUID uuid) {
        return players.get(uuid);
    }

    public Collection<PlayerData> all() {
        return Collections.unmodifiableCollection(players.values());
    }

    /**
     * Whether the player with this UUID is running {@code /ac debug} on anyone, themselves included.
     * Such players are never punished, see {@link me.raph.anticheat.violation.PunishmentManager}.
     */
    public boolean isDebugViewer(UUID viewerId) {
        for (PlayerData data : players.values()) {
            if (data.hasDebugViewer(viewerId)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the player with this UUID has {@code /ac bypass} on.
     * Such players are never punished, see {@link me.raph.anticheat.violation.PunishmentManager}.
     */
    public boolean isBypassing(UUID uuid) {
        PlayerData data = players.get(uuid);
        return data != null && data.isBypassing();
    }

    public int size() {
        return players.size();
    }

    int savedVlCount() {
        return savedVl.size();
    }

    public void clear() {
        for (PlayerData data : players.values()) {
            data.markRemoved();
            endRecording(data, "shutdown");
        }
        players.clear();
        savedVl.clear();
        connections.clear();
    }

    /**
     * Called every tick: refreshes live exemptions, then dispatches the tick to the checks. Main thread only.
     */
    public void tick() {
        for (PlayerData data : players.values()) {
            data.beginStep(Step.TICK);
            data.serverTick();
        }
    }

    /**
     * Called every second: refreshes cached permissions and runs VL decay at the configured interval. Main thread only.
     */
    public void secondTick() {
        PluginConfig current = config.get();
        boolean decay = ++secondsSinceDecay >= current.decayIntervalSeconds();
        if (decay) {
            secondsSinceDecay = 0;
        }
        List<PlayerData> timedOut = new ArrayList<>();
        long now = System.nanoTime();
        long timeout = current.framework().transactionTimeoutSeconds() * 1_000_000_000L;
        for (PlayerData data : players.values()) {
            data.refreshPermissions();
            if (decay) {
                data.apply(new ServerEvent.Decay(current.decayAmount()));
            }
            if (timeout > 0L && data.latency().oldestPendingNanos(now) > timeout) {
                timedOut.add(data);
            }
        }
        pruneSavedVl(current);
        // Kicked after the loop: the quit event removes data from the map being iterated.
        FrameworkConfig framework = current.framework();
        for (PlayerData data : timedOut) {
            plugin.getSLF4JLogger().warn("Kicking {}: no answer to a transaction for {} seconds", data.name(),
                    framework.transactionTimeoutSeconds());
            data.outcome(new Outcome(Outcome.Kind.KICK, "", 0.0, "transaction timeout", System.currentTimeMillis()));
            data.player().kick(Component.text(framework.timeoutKickMessage()));
        }
    }

    /**
     * Sends the end of tick transaction to every player. Main thread, at the end of every server tick.
     */
    public void sendTransactions() {
        for (PlayerData data : players.values()) {
            data.latency().send();
        }
    }

    public ConnectionManager connections() {
        return connections;
    }

    /**
     * Sets what is told about every outcome of every player (the public {@code OutcomeEvent}). For players created
     * from now on.
     */
    public void setOutcomeListener(BiConsumer<PlayerData, Outcome> listener) {
        this.outcomeListener = listener;
    }

    /**
     * Decides, for each player whose data is created from now on, whether a recording starts with their join.
     */
    public void setJoinHook(JoinHook hook) {
        this.joinHook = hook == null ? JoinHook.NONE : hook;
    }

    /**
     * Called as a player's data is created, before anything is read about them.
     */
    @FunctionalInterface
    public interface JoinHook {

        JoinHook NONE = player -> null;

        /**
         * Where the player's trace goes, {@code null} to not record them.
         */
        @Nullable TraceSink sinkFor(Player player);
    }

    void pruneSavedVl(PluginConfig current) {
        long now = clock.getAsLong();
        savedVl.values().removeIf(saved -> {
            long elapsed = now - saved.savedAt();
            if (elapsed >= SAVED_VL_RETENTION_MS) {
                return true;
            }
            double decayed = offlineDecay(elapsed, current);
            return saved.vl().values().stream().allMatch(vl -> vl - decayed <= 0.0);
        });
    }

    private record SavedVl(Map<String, Double> vl, long savedAt) {
    }
}
