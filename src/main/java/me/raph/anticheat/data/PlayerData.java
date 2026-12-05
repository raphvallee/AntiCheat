package me.raph.anticheat.data;

import me.raph.anticheat.Permissions;
import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckRegistry;
import me.raph.anticheat.check.handler.ClientPacketHandler;
import me.raph.anticheat.check.handler.ClientTickHandler;
import me.raph.anticheat.check.handler.CombatHandler;
import me.raph.anticheat.check.handler.MovementHandler;
import me.raph.anticheat.check.handler.PredictionHandler;
import me.raph.anticheat.check.handler.RotationHandler;
import me.raph.anticheat.check.handler.ServerPacketHandler;
import me.raph.anticheat.check.handler.TickHandler;
import me.raph.anticheat.check.handler.TransactionHandler;
import me.raph.anticheat.check.handler.VelocityHandler;
import me.raph.anticheat.client.ClientEntities;
import me.raph.anticheat.client.ClientInventory;
import me.raph.anticheat.client.ClientPlayer;
import me.raph.anticheat.client.ClientStateProcessor;
import me.raph.anticheat.client.ClientWorld;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.tracker.ClientTickTracker;
import me.raph.anticheat.data.tracker.CombatTracker;
import me.raph.anticheat.data.tracker.MovementTracker;
import me.raph.anticheat.data.tracker.RotationTracker;
import me.raph.anticheat.data.tracker.TeleportTracker;
import me.raph.anticheat.latency.TransactionTracker;
import me.raph.anticheat.network.ClientPacket;
import me.raph.anticheat.network.PacketInbox;
import me.raph.anticheat.network.PlayerConnection;
import me.raph.anticheat.network.ServerPacket;
import me.raph.anticheat.profile.Profiler;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.BukkitProbes;
import me.raph.anticheat.server.BukkitServerView;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.Probes;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.server.ServerView;
import me.raph.anticheat.server.Step;
import me.raph.anticheat.server.TraceSink;
import me.raph.anticheat.update.AttackUpdate;
import me.raph.anticheat.update.ClientTickUpdate;
import me.raph.anticheat.update.MoveUpdate;
import me.raph.anticheat.update.PredictionUpdate;
import me.raph.anticheat.update.RotationUpdate;
import me.raph.anticheat.update.TransactionUpdate;
import me.raph.anticheat.update.VelocityUpdate;
import me.raph.anticheat.util.MainThread;
import me.raph.anticheat.violation.Violation;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Everything the anticheat knows about one online player: trackers, the latency compensated client view,
 * exemptions and their own instance of every check. Created on join, dropped on quit.
 *
 * <p>What checks read from here:
 * <ul>
 *   <li>{@link #latency()}: transactions, ping, and scheduling code for when the client received something;</li>
 *   <li>{@link #self()}: the player as their client sees them (abilities, effects, attributes, health, input);</li>
 *   <li>{@link #entities()}: every entity the client sees, with compensated positions and hitboxes;</li>
 *   <li>{@link #world()}: the blocks the client sees;</li>
 *   <li>{@link #inventory()}: held slot, open window, inventory content;</li>
 *   <li>{@link #movement()}, {@link #rotations()}, {@link #combat()}, {@link #teleports()}: shared trackers.</li>
 * </ul>
 *
 * <p>The {@code handleX} methods are the only way updates reach checks. Each check runs inside its own
 * try/catch: a check that throws is logged once and turned off for this player, the others keep running.
 *
 * <p>Nothing here reads Bukkit directly: every server read goes through {@link #server()}, and every change from
 * outside the packets through {@link #apply(ServerEvent)}, so a recording of the player can be replayed without a
 * server.
 */
public final class PlayerData {

    public static final UUID CONSOLE = new UUID(0L, 0L);
    /**
     * Moves exempt after a teleport or a resync.
     */
    public static final int TELEPORT_MOVES = 3;
    /**
     * Longest exemption after a teleport or a resync, whatever the moves.
     */
    public static final long TELEPORT_MAX_MS = 1000L;
    private final Player player;
    private final UUID uuid;
    private final String name;
    private final Plugin plugin;
    private final Supplier<PluginConfig> config;
    private final Consumer<Violation> violationSink;
    private final MovementTracker movement = new MovementTracker();
    private final CombatTracker combat = new CombatTracker();
    private final TeleportTracker teleports = new TeleportTracker();
    private final RotationTracker rotations = new RotationTracker();
    private final ClientTickTracker clientTicks = new ClientTickTracker();
    private final ServerView server;
    private final ExemptionManager exemptions;
    private final SetbackManager setbacks = new SetbackManager();
    /**
     * The only part of this object the Netty thread touches.
     */
    private final PlayerConnection connection;
    private final TransactionTracker latency;
    private final ClientPlayer self;
    private final ClientEntities entities;
    private final ClientWorld world;
    private final ClientInventory inventory;
    private final ClientStateProcessor clientState;
    private final Probes.JoinState joinState;
    private final List<Check> checks;
    private final List<MovementHandler> movementHandlers;
    private final List<CombatHandler> combatHandlers;
    private final List<TickHandler> tickHandlers;
    private final List<ClientPacketHandler> clientPacketHandlers;
    private final List<ServerPacketHandler> serverPacketHandlers;
    private final List<RotationHandler> rotationHandlers;
    private final List<ClientTickHandler> clientTickHandlers;
    private final List<VelocityHandler> velocityHandlers;
    private final List<TransactionHandler> transactionHandlers;
    private final List<PredictionHandler> predictionHandlers;
    /**
     * Viewer to the ids of the checks they are debugging on this player.
     */
    private final Map<UUID, Set<String>> debugViewers = new ConcurrentHashMap<>();
    /**
     * Whether {@code /ac bypass} is on. Never set by the permission alone.
     */
    private volatile boolean bypassing;
    private volatile boolean removed;
    /**
     * Whether the Grim bridge reads Grim's prediction engine. Set by {@link PlayerDataManager}.
     */
    private volatile boolean predictionAvailable;
    /**
     * Largest offset of the prediction engine since {@link #takeMaxPredictionOffset()} was last called, -1 for none.
     */
    private double maxPredictionOffset = -1.0;
    /**
     * Checks whose buffer is at or above the near miss ratio, so a near miss is reported once per climb.
     */
    private final Set<String> nearMiss = new HashSet<>();
    /**
     * Told about every outcome, recorded or not. Set by {@link PlayerDataManager} (the public {@code OutcomeEvent});
     * nothing in replays.
     */
    private volatile Consumer<Outcome> outcomeListener = outcome -> {
    };
    /**
     * Times every check call while it runs. Set by {@link PlayerDataManager}; never started in replays.
     */
    private volatile Profiler profiler = Profiler.NONE;

    /**
     * @param player        the player
     * @param plugin        owning plugin, used for logging and scheduling
     * @param config        current config, read again on every use so reloads apply
     * @param violationSink receives every violation, normally {@code ViolationHandler::handle}
     * @param registry      builds this player's checks
     */
    public PlayerData(Player player, Plugin plugin, Supplier<PluginConfig> config,
                      Consumer<Violation> violationSink, CheckRegistry registry) {
        this(player, plugin, config, violationSink, registry, new PlayerConnection(null));
    }

    /**
     * @param connection the player's network side, which may already hold packets captured before the join
     */
    public PlayerData(Player player, Plugin plugin, Supplier<PluginConfig> config,
                      Consumer<Violation> violationSink, CheckRegistry registry, PlayerConnection connection) {
        this(player, plugin, config, violationSink, registry, connection, new BukkitServerView());
    }

    /**
     * @param player     the player; only read through {@code server}
     * @param connection the player's network side, which may already hold packets captured before the join
     * @param server     every server read and the clock: {@link BukkitServerView} live, a recorded one in replay.
     *                   Its {@linkplain ServerView#sink() sink} must be set before this constructor runs for the
     *                   join to be recorded
     */
    public PlayerData(Player player, Plugin plugin, Supplier<PluginConfig> config,
                      Consumer<Violation> violationSink, CheckRegistry registry, PlayerConnection connection,
                      ServerView server) {
        this.player = Objects.requireNonNull(player, "player");
        this.uuid = player.getUniqueId();
        this.name = player.getName();
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.config = Objects.requireNonNull(config, "config");
        this.violationSink = Objects.requireNonNull(violationSink, "violationSink");
        this.server = Objects.requireNonNull(server, "server");
        this.exemptions = new ExemptionManager(server::millis);
        this.connection = Objects.requireNonNull(connection, "connection");
        this.latency = new TransactionTracker(connection, plugin.getSLF4JLogger());
        this.joinState = server.answer(Answers.JOIN, () -> BukkitProbes.join(player));
        this.self = new ClientPlayer(latency, player, server, joinState);
        this.entities = new ClientEntities(latency, server, player);
        this.world = new ClientWorld(latency, server, player);
        this.inventory = new ClientInventory(latency, joinState.heldSlot());
        this.clientState = new ClientStateProcessor(latency, server, self, entities, world, inventory,
                this::handleVelocity);

        this.checks = registry.create(this);
        this.movementHandlers = handlers(checks, MovementHandler.class);
        this.combatHandlers = handlers(checks, CombatHandler.class);
        this.tickHandlers = handlers(checks, TickHandler.class);
        this.clientPacketHandlers = handlers(checks, ClientPacketHandler.class);
        this.serverPacketHandlers = handlers(checks, ServerPacketHandler.class);
        this.rotationHandlers = handlers(checks, RotationHandler.class);
        this.clientTickHandlers = handlers(checks, ClientTickHandler.class);
        this.velocityHandlers = handlers(checks, VelocityHandler.class);
        this.transactionHandlers = handlers(checks, TransactionHandler.class);
        this.predictionHandlers = handlers(checks, PredictionHandler.class);
    }

    private static <H> List<H> handlers(List<Check> checks, Class<H> type) {
        List<H> result = new ArrayList<>();
        for (Check check : checks) {
            if (type.isInstance(check)) {
                result.add(type.cast(check));
            }
        }
        return List.copyOf(result);
    }

    // ---------------------------------------------------------------- dispatch

    private static @Nullable CommandSender resolveViewer(Server server, UUID key) {
        return key.equals(CONSOLE) ? server.getConsoleSender() : server.getPlayer(key);
    }

    public static @Nullable UUID viewerKey(CommandSender sender) {
        if (sender instanceof Player player) {
            return player.getUniqueId();
        }
        if (sender instanceof ConsoleCommandSender) {
            return CONSOLE;
        }
        return null;
    }

    private static Component debugLine(String prefix, String message) {
        return Component.text(prefix, NamedTextColor.DARK_AQUA).append(Component.text(message, NamedTextColor.GRAY));
    }

    /**
     * Calls {@code call} on every active handler, each in its own try/catch.
     */
    private <H> void dispatch(List<H> handlers, Consumer<H> call) {
        TraceSink sink = server.sink();
        boolean nearMisses = sink != null && sink.wantsNearMisses();
        for (H handler : handlers) {
            Check check = (Check) handler;
            if (removed) {
                return;
            }
            if (!check.isActive()) {
                continue;
            }
            long begin = profiler.begin();
            try {
                call.accept(handler);
            } catch (Throwable t) {
                fail(check, t);
            }
            profiler.endCheck(check.id(), begin);
            if (nearMisses) {
                checkNearMiss(check);
            }
        }
    }

    /**
     * Reports a near miss when {@code check}'s buffer climbs to {@link Outcome#NEAR_MISS_RATIO} of its max.
     */
    private void checkNearMiss(Check check) {
        double max = check.info().maxBuffer();
        if (max <= 0.0) {
            return;
        }
        if (check.buffer() >= max * Outcome.NEAR_MISS_RATIO) {
            if (nearMiss.add(check.id())) {
                outcome(new Outcome(Outcome.Kind.NEAR_MISS, check.id(), check.buffer(),
                        String.format(java.util.Locale.ROOT, "buffer %.2f of %.2f", check.buffer(), max),
                        server.millis()));
            }
        } else {
            nearMiss.remove(check.id());
        }
    }

    /**
     * Sends a move to every active {@link MovementHandler}.
     */
    public void handleMove(MoveUpdate update) {
        dispatch(movementHandlers, handler -> handler.handleMove(update));
    }

    /**
     * Sends an attack to every active {@link CombatHandler}.
     */
    public void handleAttack(AttackUpdate update) {
        dispatch(combatHandlers, handler -> handler.handleAttack(update));
    }

    /**
     * Ticks every active {@link TickHandler}.
     */
    public void handleTick() {
        dispatch(tickHandlers, TickHandler::handleTick);
    }

    /**
     * Sends a client packet to every active {@link ClientPacketHandler}, before the client view applies it.
     */
    public void handleClientPacket(ClientPacket packet, long receivedNanos) {
        if (!clientPacketHandlers.isEmpty()) {
            dispatch(clientPacketHandlers, handler -> handler.handleClientPacket(packet, receivedNanos));
        }
    }

    /**
     * Sends a server packet to every active {@link ServerPacketHandler}, after the client view scheduled it.
     */
    public void handleServerPacket(ServerPacket packet, long sentNanos) {
        if (!serverPacketHandlers.isEmpty()) {
            dispatch(serverPacketHandlers, handler -> handler.handleServerPacket(packet, sentNanos));
        }
    }

    public void handleRotation(RotationUpdate update) {
        dispatch(rotationHandlers, handler -> handler.handleRotation(update));
    }

    public void handleClientTick(ClientTickUpdate update) {
        dispatch(clientTickHandlers, handler -> handler.handleClientTick(update));
    }

    public void handleVelocity(VelocityUpdate update) {
        dispatch(velocityHandlers, handler -> handler.handleVelocity(update));
    }

    public void handleTransaction(TransactionUpdate update) {
        dispatch(transactionHandlers, handler -> handler.handleTransaction(update));
    }

    /**
     * The largest offset the prediction engine gave since the last call, -1 when it gave none, then starts over.
     * Main thread only.
     */
    public double takeMaxPredictionOffset() {
        double max = maxPredictionOffset;
        maxPredictionOffset = -1.0;
        return max;
    }

    /**
     * Sends a simulated move to every active {@link PredictionHandler}.
     */
    public void handlePrediction(PredictionUpdate update) {
        maxPredictionOffset = Math.max(maxPredictionOffset, update.offset());
        if (!predictionHandlers.isEmpty()) {
            dispatch(predictionHandlers, handler -> handler.handlePrediction(update));
        }
    }

    // ---------------------------------------------------------------- violations and debug

    private void fail(Check check, Throwable t) {
        if (t instanceof VirtualMachineError error) {
            throw error;
        }
        check.markFailed();
        outcome(new Outcome(Outcome.Kind.CHECK_FAILURE, check.id(), 0.0, String.valueOf(t), server.millis()));
        plugin.getSLF4JLogger().error("Check {} threw an exception for {}, it is now disabled for this player",
                check.id(), name, t);
    }

    /**
     * Called by {@link Check#flag(String)}.
     */
    public void reportViolation(Violation violation) {
        if (removed) {
            return;
        }
        outcome(new Outcome(Outcome.Kind.FLAG, violation.checkId(), violation.vl(), violation.debug(),
                violation.timestamp()));
        violationSink.accept(violation);
    }

    /**
     * Called by {@link Check#flag(String)} when the player was exempt: no violation, but a recording notes it.
     */
    public void reportSuppressedFlag(Check check, String debug) {
        if (!removed) {
            outcome(new Outcome(Outcome.Kind.SUPPRESSED, check.id(), check.vl(), debug, server.millis()));
        }
    }

    /**
     * Passes something held against the player to the recording, if any, then to the outcome listener.
     */
    public void outcome(Outcome outcome) {
        TraceSink sink = server.sink();
        if (sink != null) {
            sink.outcome(outcome);
        }
        try {
            outcomeListener.accept(outcome);
        } catch (RuntimeException e) {
            // Another plugin's handler: it must never break the pipeline.
            plugin.getSLF4JLogger().warn("An outcome listener failed for {}", name, e);
        }
    }

    /**
     * Sets what is told about every outcome of this player, recorded or not. Main thread.
     */
    public void onOutcome(Consumer<Outcome> listener) {
        this.outcomeListener = listener;
    }

    /**
     * Measures this player's check calls with {@code profiler} (only while it runs).
     */
    public void setProfiler(Profiler profiler) {
        this.profiler = Objects.requireNonNull(profiler, "profiler");
    }

    /**
     * Whether someone is debugging {@code check} on this player. Cheap when nobody is.
     */
    public boolean isDebugging(Check check) {
        if (debugViewers.isEmpty()) {
            return false;
        }
        for (Set<String> watched : debugViewers.values()) {
            if (watched.contains(check.id())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Called by {@link Check#debug(String)}. Forwards the line to everyone debugging that check.
     * A player debugging themselves gets the line without their own name.
     */
    public void debug(Check check, String message) {
        if (debugViewers.isEmpty()) {
            return;
        }
        Server server = plugin.getServer();
        if (server == null) {
            return;
        }
        Component named = null;
        Component self = null;
        for (Map.Entry<UUID, Set<String>> entry : debugViewers.entrySet()) {
            if (!entry.getValue().contains(check.id())) {
                continue;
            }
            CommandSender viewer = resolveViewer(server, entry.getKey());
            if (viewer == null) {
                continue;
            }
            Component line;
            if (entry.getKey().equals(uuid)) {
                if (self == null) {
                    self = debugLine("[" + check.id() + "] ", message);
                }
                line = self;
            } else {
                if (named == null) {
                    named = debugLine("[" + check.id() + " " + name + "] ", message);
                }
                line = named;
            }
            MainThread.run(plugin, () -> viewer.sendMessage(line));
        }
    }

    /**
     * The ids of the checks {@code viewer} is debugging on this player, in check order. Empty if none.
     */
    public List<String> debuggedBy(CommandSender viewer) {
        UUID key = viewerKey(viewer);
        Set<String> watched = key == null ? null : debugViewers.get(key);
        if (watched == null || watched.isEmpty()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (Check check : checks) {
            if (watched.contains(check.id())) {
                result.add(check.id());
            }
        }
        return result;
    }

    /**
     * Streams the debug lines of {@code check} to {@code viewer}, on top of what they already watch.
     */
    public boolean startDebug(CommandSender viewer, Check check) {
        UUID key = viewerKey(viewer);
        if (key == null || removed) {
            return false;
        }
        debugViewers.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet()).add(check.id());
        return true;
    }

    /**
     * Stops streaming {@code check} to {@code viewer}. Other checks they watch keep streaming.
     */
    public void stopDebug(CommandSender viewer, Check check) {
        UUID key = viewerKey(viewer);
        if (key == null) {
            return;
        }
        debugViewers.computeIfPresent(key, (k, watched) -> {
            watched.remove(check.id());
            return watched.isEmpty() ? null : watched;
        });
    }

    /**
     * Whether the player with this UUID is debugging at least one check on this player.
     */
    public boolean hasDebugViewer(UUID viewerId) {
        return debugViewers.containsKey(viewerId);
    }

    /**
     * Stops every debug stream {@code viewer} has on this player (for example on quit).
     *
     * @return whether {@code viewer} was debugging anything
     */
    public boolean stopDebug(CommandSender viewer) {
        UUID key = viewerKey(viewer);
        return key != null && stopDebug(key);
    }

    public boolean stopDebug(UUID viewerKey) {
        return debugViewers.remove(viewerKey) != null;
    }

    /**
     * Turns {@code /ac bypass} off if the player lost {@code anticheat.bypass}, and closes debug sessions
     * of viewers who lost {@code anticheat.debug}. Main thread only.
     */
    public void refreshPermissions() {
        if (bypassing && !player.hasPermission(Permissions.BYPASS)) {
            apply(new ServerEvent.Bypass(false));
            player.sendMessage(Component.text("Bypass disabled: you no longer have " + Permissions.BYPASS + ".",
                    NamedTextColor.YELLOW));
        }
        if (debugViewers.isEmpty()) {
            return;
        }
        Server server = plugin.getServer();
        if (server == null) {
            return;
        }
        debugViewers.keySet().removeIf(key -> {
            if (key.equals(CONSOLE)) {
                return false;
            }
            Player viewer = server.getPlayer(key);
            return viewer == null || !viewer.hasPermission(Permissions.DEBUG);
        });
    }

    void markRemoved() {
        removed = true;
        debugViewers.clear();
    }

    public boolean isRemoved() {
        return removed;
    }

    // ---------------------------------------------------------------- state

    /**
     * Applies a reloaded config to the existing checks without recreating them.
     *
     * @param yaml the whole {@code config.yml} it was loaded from, for recordings
     */
    public void applyConfig(PluginConfig newConfig, String yaml) {
        TraceSink sink = server.sink();
        if (sink != null) {
            sink.event(new ServerEvent.Config(yaml));
        }
        applyConfigNow(newConfig);
    }

    /**
     * Framework internal: {@link #applyConfig(PluginConfig, String)} without recording it.
     */
    public void applyConfigNow(PluginConfig newConfig) {
        for (Check check : checks) {
            check.setEnabled(newConfig.check(check.id()).enabled());
        }
    }

    /**
     * Decays the VL of every check. Called through {@link ServerEvent.Decay}.
     */
    public void decay(double amount) {
        for (Check check : checks) {
            check.decayVl(amount);
        }
    }

    public Map<String, Double> vlSnapshot() {
        Map<String, Double> result = new HashMap<>();
        for (Check check : checks) {
            if (check.vl() > 0.0) {
                result.put(check.id(), check.vl());
            }
        }
        return result;
    }

    /**
     * Events that bring a fresh copy of this data to the state the pipeline keeps outside the client view: whether
     * the Grim bridge runs, bypass, every VL above 0 and the running exemptions. With
     * {@link me.raph.anticheat.client.ClientStateProcessor#snapshot()} it makes a keyframe, where a replay can start
     * mid-session. Main thread only.
     */
    public List<ServerEvent> keyframeEvents() {
        List<ServerEvent> events = new ArrayList<>();
        events.add(new ServerEvent.Prediction(predictionAvailable));
        if (bypassing) {
            events.add(new ServerEvent.Bypass(true));
        }
        new TreeMap<>(vlSnapshot()).forEach((check, vl) -> events.add(new ServerEvent.RestoreVl(check, vl)));
        events.addAll(exemptions.snapshot(server.millis()));
        return events;
    }

    /**
     * The VL of every check, 0 included, as events. A rolling buffer writes them where a keyframe's warm-up ends: a
     * replay that started at the keyframe could not reproduce the flags inside the warm-up, and without them every
     * VL after it would differ. Applying them live changes nothing. Main thread only.
     */
    public List<ServerEvent> vlResync() {
        TreeMap<String, Double> vls = new TreeMap<>();
        for (Check check : checks) {
            vls.put(check.id(), check.vl());
        }
        List<ServerEvent> events = new ArrayList<>(vls.size());
        vls.forEach((check, vl) -> events.add(new ServerEvent.RestoreVl(check, vl)));
        return events;
    }

    /**
     * Whether {@code /ac bypass} is on: the player still flags, alerts and gets logged, but is never punished.
     */
    public boolean isBypassing() {
        return bypassing;
    }

    public void setBypassing(boolean bypassing) {
        apply(new ServerEvent.Bypass(bypassing));
    }

    /**
     * Framework internal: {@link #setBypassing(boolean)} without recording it.
     */
    public void setBypassingNow(boolean bypassing) {
        this.bypassing = bypassing;
    }

    /**
     * Whether a prediction engine reports this player's movement ({@link PredictionHandler} is called): the Grim
     * bridge runs (the supported GrimAC release is installed) and {@code framework.grim.enabled} is on. Checks that
     * can use either Grim's simulation or their own delta based logic read this to pick one. Even when {@code true},
     * Grim skips some moves (players it exempts, some vehicles), so a missing update is not a flag.
     */
    public boolean hasPrediction() {
        return predictionAvailable && config.get().framework().grim().enabled();
    }

    /**
     * Framework internal: set by {@link PlayerDataManager} when the Grim bridge starts or stops.
     */
    public void setPredictionAvailable(boolean available) {
        apply(new ServerEvent.Prediction(available));
    }

    /**
     * Framework internal: {@link #setPredictionAvailable(boolean)} without recording it.
     */
    public void setPredictionAvailableNow(boolean available) {
        this.predictionAvailable = available;
    }

    // ---------------------------------------------------------------- server

    /**
     * Every server read and the clock. Pipeline code must read Bukkit through it only, see {@link ServerView}.
     */
    public ServerView server() {
        return server;
    }

    /**
     * The player as they were when this data was created.
     */
    public Probes.JoinState joinState() {
        return joinState;
    }

    /**
     * Starts a step: freezes the clock of {@link #server()}. Main thread only.
     */
    public void beginStep(Step step) {
        server.step(step);
    }

    /**
     * Applies a change that comes from outside the packets (Bukkit event, command, timer), recording it first when
     * the player is recorded. Main thread only.
     */
    public void apply(ServerEvent event) {
        TraceSink sink = server.sink();
        if (sink != null) {
            sink.event(event);
        }
        event.applyTo(this);
    }

    /**
     * Live states for exemptions (game mode, flight, gliding, vehicle, swimming, riptide), as the server knows them.
     */
    public Probes.LiveState liveState() {
        return server.answer(Answers.LIVE, () -> BukkitProbes.live(player));
    }

    /**
     * Second half of creating the data, shared with replays: seeds the client view and starts the join exemption.
     * Main thread only.
     *
     * @param joinExemptMillis how long the player is exempt after joining
     */
    public void join(long joinExemptMillis) {
        clientState.initialize(joinState);
        refreshPermissions();
        exemptions.refresh(liveState());
        exemptions.exempt(ExemptType.JOIN, joinExemptMillis);
    }

    /**
     * The server tick: refreshes live exemptions, then runs the tick handlers. Main thread only.
     */
    public void serverTick() {
        exemptions.refresh(liveState());
        handleTick();
    }

    /**
     * The inbox overflowed, so some packets are gone: a move, a teleport, a transaction or a chunk may be missing.
     * Starts again from a clean baseline. Called through {@link ServerEvent.LostPackets}.
     */
    public void recoverLostPackets() {
        teleports.reset();
        movement.requestResync();
        clientState.reset();
        exemptions.exemptForMoves(ExemptType.RESYNC, TELEPORT_MOVES, TELEPORT_MAX_MS);
    }

    public Player player() {
        return player;
    }

    public UUID uuid() {
        return uuid;
    }

    public String name() {
        return name;
    }

    public PluginConfig config() {
        return config.get();
    }

    public MovementTracker movement() {
        return movement;
    }

    public CombatTracker combat() {
        return combat;
    }

    public TeleportTracker teleports() {
        return teleports;
    }

    /**
     * Packets captured on the Netty thread, waiting to be processed on the main thread.
     */
    public PacketInbox inbox() {
        return connection.inbox();
    }

    /**
     * The network side of the player (inbox, transaction sending). Thread safe.
     */
    public PlayerConnection connection() {
        return connection;
    }

    /**
     * Latency compensation: transactions, ping, and tasks run when the client received what was sent so far.
     */
    public TransactionTracker latency() {
        return latency;
    }

    /**
     * The player as their own client sees them.
     */
    public ClientPlayer self() {
        return self;
    }

    /**
     * Every entity the client sees.
     */
    public ClientEntities entities() {
        return entities;
    }

    /**
     * The blocks the client sees.
     */
    public ClientWorld world() {
        return world;
    }

    public ClientInventory inventory() {
        return inventory;
    }

    /**
     * Applies packets to the client view. Framework internal: only the packet dispatcher calls it.
     */
    public ClientStateProcessor clientState() {
        return clientState;
    }

    public RotationTracker rotations() {
        return rotations;
    }

    public ClientTickTracker clientTicks() {
        return clientTicks;
    }

    public SetbackManager setbacks() {
        return setbacks;
    }

    public ExemptionManager exemptions() {
        return exemptions;
    }

    public List<Check> checks() {
        return checks;
    }

    /**
     * The check with this id (case insensitive), or {@code null}.
     */
    public @Nullable Check check(String checkId) {
        for (Check check : checks) {
            if (check.id().equalsIgnoreCase(checkId)) {
                return check;
            }
        }
        return null;
    }
}
