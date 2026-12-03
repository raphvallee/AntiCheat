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
 */
public final class PlayerData {

    public static final UUID CONSOLE = new UUID(0L, 0L);
    private final Player player;
    private final UUID uuid;
    private final String name;
    private final Plugin plugin;
    private final Supplier<PluginConfig> config;
    private final Consumer<Violation> violationSink;
    private final MovementTracker movement;
    private final CombatTracker combat = new CombatTracker();
    private final TeleportTracker teleports = new TeleportTracker();
    private final RotationTracker rotations = new RotationTracker();
    private final ClientTickTracker clientTicks = new ClientTickTracker();
    private final ExemptionManager exemptions = new ExemptionManager();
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
        this.player = Objects.requireNonNull(player, "player");
        this.uuid = player.getUniqueId();
        this.name = player.getName();
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.config = Objects.requireNonNull(config, "config");
        this.violationSink = Objects.requireNonNull(violationSink, "violationSink");
        this.movement = new MovementTracker(player);
        this.connection = Objects.requireNonNull(connection, "connection");
        this.latency = new TransactionTracker(connection, plugin.getSLF4JLogger());
        this.self = new ClientPlayer(latency, player);
        this.entities = new ClientEntities(latency, player::getWorld);
        this.world = new ClientWorld(latency, player::getWorld);
        this.inventory = new ClientInventory(latency, heldSlot(player));
        this.clientState = new ClientStateProcessor(latency, self, entities, world, inventory, this::handleVelocity);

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

    private static int heldSlot(Player player) {
        org.bukkit.inventory.PlayerInventory inventory = player.getInventory();
        return inventory == null ? 0 : inventory.getHeldItemSlot();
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
        for (H handler : handlers) {
            Check check = (Check) handler;
            if (removed) {
                return;
            }
            if (!check.isActive()) {
                continue;
            }
            try {
                call.accept(handler);
            } catch (Throwable t) {
                fail(check, t);
            }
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
     * Sends a simulated move to every active {@link PredictionHandler}.
     */
    public void handlePrediction(PredictionUpdate update) {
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
        violationSink.accept(violation);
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
            bypassing = false;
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
     */
    public void applyConfig(PluginConfig newConfig) {
        for (Check check : checks) {
            check.setEnabled(newConfig.check(check.id()).enabled());
        }
    }

    /**
     * Decays the VL of every check.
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
     * Whether {@code /ac bypass} is on: the player still flags, alerts and gets logged, but is never punished.
     */
    public boolean isBypassing() {
        return bypassing;
    }

    public void setBypassing(boolean bypassing) {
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
        this.predictionAvailable = available;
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
