package me.raph.anticheat.listener;

import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.ExemptType;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.data.tracker.MovementTracker;
import me.raph.anticheat.latency.TransactionTracker;
import me.raph.anticheat.network.ClientPacket;
import me.raph.anticheat.network.IntegrationInput;
import me.raph.anticheat.network.PacketInbox;
import me.raph.anticheat.network.PacketInput;
import me.raph.anticheat.network.ServerPacket;
import me.raph.anticheat.profile.Profiler;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.server.Step;
import me.raph.anticheat.server.TraceSink;
import me.raph.anticheat.update.TransactionUpdate;
import me.raph.anticheat.update.Vec3;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.slf4j.Logger;

import java.util.function.Supplier;

/**
 * Main thread half of the packet pipeline: drains every player's {@link PacketInbox} once per tick, in network
 * order, and turns each packet into what checks receive.
 *
 * <p>For a client packet, in this order:
 * <ol>
 *   <li>the raw packet goes to every {@code ClientPacketHandler}, while the client view still holds the state
 *       before it;</li>
 *   <li>the client view applies it ({@code ClientStateProcessor});</li>
 *   <li>the derived updates are built and dispatched: rotation, move, attack, client tick, transaction;</li>
 *   <li>a setback asked for by a check is carried out.</li>
 * </ol>
 * For a server packet: the client view schedules it (latency compensated), then it goes to every
 * {@code ServerPacketHandler}.
 *
 * <p>An {@link IntegrationInput} comes from another plugin (the Grim bridge): a simulated movement tick goes to every
 * {@code PredictionHandler}. What Grim reports about a packet is usually queued just before that packet, but not
 * always: never pair them by order.
 *
 * <p>Runs at the start of the tick, before {@link PlayerDataManager#tick()}. The server handles packets between
 * ticks, so by then the world and player state read while building updates already include these packets.
 *
 * <p>A drain is {@link #process} for each input, then {@link #finishDrain}: a replay calls the same two with the
 * recorded inputs.
 */
public final class PacketInputDispatcher {

    private final PlayerDataManager dataManager;
    private final MovementListener movement;
    private final CombatListener combat;
    private final Supplier<PluginConfig> config;
    private final Logger logger;
    private final Profiler profiler;

    public PacketInputDispatcher(PlayerDataManager dataManager, MovementListener movement, CombatListener combat,
                                 Supplier<PluginConfig> config, Logger logger) {
        this(dataManager, movement, combat, config, logger, Profiler.NONE);
    }

    /**
     * @param profiler counts the inputs drained
     */
    public PacketInputDispatcher(PlayerDataManager dataManager, MovementListener movement, CombatListener combat,
                                 Supplier<PluginConfig> config, Logger logger, Profiler profiler) {
        this.dataManager = dataManager;
        this.movement = movement;
        this.combat = combat;
        this.config = config;
        this.logger = logger;
        this.profiler = profiler;
    }

    /**
     * Processes the inputs of every player. Main thread only, once per tick.
     */
    public void tick() {
        for (PlayerData data : dataManager.all()) {
            drain(data);
        }
    }

    private void drain(PlayerData data) {
        data.beginStep(Step.DRAIN);
        PacketInbox inbox = data.inbox();
        // Bounded: inputs that arrive while draining wait for the next tick, so a flood cannot stall this one.
        int budget = inbox.size();
        int processed = 0;
        for (int i = 0; i < budget && !data.isRemoved(); i++) {
            PacketInbox.Received received = inbox.poll();
            if (received == null) {
                break;
            }
            process(data, received.input(), received.nanoTime());
            processed++;
        }
        profiler.inputs(processed);
        if (inbox.clearIfOverflowed()) {
            data.apply(new ServerEvent.LostPackets());
            logger.warn("Dropped packets of {}: more than {} were waiting at once", data.name(), inbox.capacity());
        }
        finishDrain(data);
    }

    /**
     * Processes one input taken from the inbox, then carries out the setback a check asked for. Main thread only.
     *
     * @param nanoTime {@link System#nanoTime()} when the input was captured
     */
    public void process(PlayerData data, PacketInput input, long nanoTime) {
        TraceSink sink = data.server().sink();
        if (sink != null) {
            sink.input(input, nanoTime);
        }
        try {
            dispatch(data, input, nanoTime);
        } catch (RuntimeException e) {
            // Checks are already isolated by PlayerData, so this is tracker or listener code. Start again from
            // a clean baseline rather than measuring the next move against a half updated state.
            data.movement().requestResync();
            logger.error("Failed to process {} for {}", input.getClass().getSimpleName(), data.name(), e);
        }
        applySetback(data);
    }

    /**
     * End of a drain. Main thread only.
     */
    public void finishDrain(PlayerData data) {
        if (data.isRemoved()) {
            return;
        }
        // A passenger sends no position, so the move after dismounting starts from wherever the player lands.
        Player player = data.player();
        if (data.server().answer(Answers.IN_VEHICLE, player::isInsideVehicle)) {
            data.movement().requestResync();
        }
    }

    private void dispatch(PlayerData data, PacketInput input, long nanoTime) {
        switch (input) {
            case ClientPacket packet -> client(data, packet, nanoTime);
            case ServerPacket packet -> server(data, packet, nanoTime);
            case IntegrationInput integration -> integration(data, integration);
        }
    }

    // ---------------------------------------------------------------- client packets

    private void client(PlayerData data, ClientPacket packet, long nanoTime) {
        // Checks see every packet the client sent, even the ones the server ignores below.
        data.handleClientPacket(packet, nanoTime);
        // The server ignores movement until the client confirms the latest teleport: so does the client view.
        if (packet instanceof ClientPacket.Flying && data.teleports().isPending()) {
            return;
        }
        data.clientState().applyClient(packet);
        switch (packet) {
            case ClientPacket.Flying flying -> flying(data, flying);
            case ClientPacket.TickEnd ignored -> data.handleClientTick(data.clientTicks().onTickEnd(nanoTime));
            case ClientPacket.Attack attack -> combat.handleAttack(data, attack, nanoTime);
            case ClientPacket.TeleportConfirm confirm -> teleportConfirm(data, confirm);
            case ClientPacket.Pong pong -> pong(data, pong, nanoTime);
            default -> {
                // Only the raw packet handlers care about the rest.
            }
        }
    }

    private void flying(PlayerData data, ClientPacket.Flying flying) {
        data.clientTicks().onFlying(flying.hasPosition(), flying.hasRotation());
        if (flying.hasRotation()) {
            data.handleRotation(data.rotations().process(flying.yaw(), flying.pitch()));
        }
        if (!flying.hasPosition()) {
            return;
        }
        Vec3 position = flying.position();
        MovementTracker tracker = data.movement();
        if (tracker.awaitingResync()) {
            tracker.resync(position);
            data.setbacks().onTeleported(position);
            return;
        }
        movement.handleMove(data, position, flying.onGround());
        data.setbacks().onMoveChecked(position);
    }

    private void teleportConfirm(PlayerData data, ClientPacket.TeleportConfirm confirm) {
        if (!data.teleports().onConfirm(confirm.teleportId())) {
            return;
        }
        data.rotations().onTeleport();
        Vec3 position = confirm.position();
        if (position != null) {
            data.movement().resync(position);
            data.clientState().teleportConfirmed(position);
            data.setbacks().onTeleported(position);
        } else {
            data.movement().requestResync();
        }
        // The teleport event fired a round trip ago: exempt the first moves after the client actually arrived.
        data.exemptions().exemptForMoves(ExemptType.TELEPORT, PlayerData.TELEPORT_MOVES, PlayerData.TELEPORT_MAX_MS);
    }

    private void pong(PlayerData data, ClientPacket.Pong pong, long nanoTime) {
        TransactionTracker.Ack ack = data.latency().onPong(pong.id(), nanoTime);
        if (ack.result() != TransactionTracker.AckResult.FOREIGN) {
            data.handleTransaction(new TransactionUpdate(pong.id(), ack.result(), ack.rttNanos(),
                    data.latency().pending()));
        }
    }

    // ---------------------------------------------------------------- server packets

    private void server(PlayerData data, ServerPacket packet, long nanoTime) {
        switch (packet) {
            case ServerPacket.Transaction transaction -> data.latency().onSent(transaction.id(), nanoTime);
            case ServerPacket.Teleport teleport -> data.teleports().onSent(teleport.teleportId());
            default -> {
                // Everything else only changes the client view.
            }
        }
        data.clientState().applyServer(packet);
        data.handleServerPacket(packet, nanoTime);
    }

    // ---------------------------------------------------------------- other plugins

    private void integration(PlayerData data, IntegrationInput input) {
        switch (input) {
            case IntegrationInput.Prediction prediction -> data.handlePrediction(prediction.update());
        }
    }

    // ---------------------------------------------------------------- setbacks and recovery

    private void applySetback(PlayerData data) {
        if (!data.setbacks().isRequested() || data.isRemoved()) {
            return;
        }
        boolean allowed = config.get().framework().setbacks() && !data.isBypassing();
        Player player = data.player();
        String reason = data.setbacks().apply(allowed,
                target -> data.server().answer(Answers.SETBACK, () -> teleport(player, target)));
        if (reason != null) {
            data.outcome(new Outcome(Outcome.Kind.SETBACK, "", 0.0, reason, data.server().millis()));
            logger.debug("Set back {} ({})", data.name(), reason);
        }
    }

    /**
     * Teleports the player back, unless they ride something.
     */
    private static boolean teleport(Player player, Vec3 target) {
        if (player.isInsideVehicle()) {
            return false;
        }
        Location location = player.getLocation();
        location.set(target.x(), target.y(), target.z());
        player.teleport(location, PlayerTeleportEvent.TeleportCause.PLUGIN);
        return true;
    }
}
