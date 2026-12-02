package me.raph.anticheat.listener;

import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.ExemptType;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.data.tracker.MovementTracker;
import me.raph.anticheat.latency.TransactionTracker;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.network.ClientPacket;
import me.raph.anticheat.network.IntegrationInput;
import me.raph.anticheat.network.PacketInbox;
import me.raph.anticheat.network.PacketInput;
import me.raph.anticheat.network.ServerPacket;
import me.raph.anticheat.update.PredictionUpdate;
import me.raph.anticheat.update.TransactionUpdate;
import me.raph.anticheat.update.Vec3;
import me.raph.anticheat.violation.Violation;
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
 * {@code PredictionHandler}, a mirrored flag to the violation pipeline. Grim handles a packet before this framework
 * captures it, so what it reports about a packet is queued just before that packet.
 *
 * <p>Runs at the start of the tick, before {@link PlayerDataManager#tick()}. The server handles packets between
 * ticks, so by then the world and player state read while building updates already include these packets.
 */
public final class PacketInputDispatcher {

    private final PlayerDataManager dataManager;
    private final MovementListener movement;
    private final CombatListener combat;
    private final Supplier<PluginConfig> config;
    private final Logger logger;

    public PacketInputDispatcher(PlayerDataManager dataManager, MovementListener movement, CombatListener combat,
                                 Supplier<PluginConfig> config, Logger logger) {
        this.dataManager = dataManager;
        this.movement = movement;
        this.combat = combat;
        this.config = config;
        this.logger = logger;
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
        PacketInbox inbox = data.inbox();
        // Bounded: inputs that arrive while draining wait for the next tick, so a flood cannot stall this one.
        int budget = inbox.size();
        for (int i = 0; i < budget && !data.isRemoved(); i++) {
            PacketInbox.Received received = inbox.poll();
            if (received == null) {
                break;
            }
            try {
                dispatch(data, received.input(), received.nanoTime());
            } catch (RuntimeException e) {
                // Checks are already isolated by PlayerData, so this is tracker or listener code. Start again from
                // a clean baseline rather than measuring the next move against a half updated state.
                data.movement().requestResync();
                logger.error("Failed to process {} for {}", received.input().getClass().getSimpleName(),
                        data.name(), e);
            }
            applySetback(data);
        }
        if (inbox.clearIfOverflowed()) {
            recoverLostPackets(data);
        }
        // A passenger sends no position, so the move after dismounting starts from wherever the player lands.
        if (data.player().isInsideVehicle()) {
            data.movement().requestResync();
        }
    }

    private void dispatch(PlayerData data, PacketInput input, long nanoTime) {
        switch (input) {
            case ClientPacket packet -> client(data, packet, nanoTime);
            case ServerPacket packet -> server(data, packet, nanoTime);
            case IntegrationInput integration -> integration(data, integration, nanoTime);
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
        data.exemptions().exemptForMoves(ExemptType.TELEPORT,
                ExemptionListener.TELEPORT_MOVES, ExemptionListener.TELEPORT_MAX_MS);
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

    private void integration(PlayerData data, IntegrationInput input, long nanoTime) {
        switch (input) {
            case IntegrationInput.Prediction prediction ->
                    data.handlePrediction(new PredictionUpdate(prediction.source(), prediction.offset(), nanoTime));
            case IntegrationInput.ExternalFlag flag -> data.reportViolation(externalViolation(data, flag));
        }
    }

    /**
     * A flag of another anticheat, reported through this plugin's alerts and log. Experimental, so it is never
     * punished here: the other plugin punishes, or not, by its own config. The VL is the other plugin's.
     */
    static Violation externalViolation(PlayerData data, IntegrationInput.ExternalFlag flag) {
        return new Violation(data.uuid(), data.name(), flag.source() + ":" + flag.checkName(),
                CheckCategory.EXTERNAL, true, Math.max(0.0, flag.vl() - 1.0), flag.vl(), flag.verbose(),
                System.currentTimeMillis());
    }

    // ---------------------------------------------------------------- setbacks and recovery

    private void applySetback(PlayerData data) {
        if (!data.setbacks().isRequested() || data.isRemoved()) {
            return;
        }
        boolean allowed = config.get().framework().setbacks() && !data.isBypassing();
        String reason = data.setbacks().apply(data.player(), allowed);
        if (reason != null) {
            logger.debug("Set back {} ({})", data.name(), reason);
        }
    }

    /**
     * The inbox overflowed, so some packets are gone: a move, a teleport, a transaction or a chunk may be missing.
     */
    private void recoverLostPackets(PlayerData data) {
        data.teleports().reset();
        data.movement().requestResync();
        data.clientState().reset();
        data.exemptions().exemptForMoves(ExemptType.RESYNC,
                ExemptionListener.TELEPORT_MOVES, ExemptionListener.TELEPORT_MAX_MS);
        logger.warn("Dropped packets of {}: more than {} were waiting at once", data.name(),
                data.inbox().capacity());
    }
}
