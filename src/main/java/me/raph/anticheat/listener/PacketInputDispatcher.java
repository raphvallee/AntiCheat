package me.raph.anticheat.listener;

import me.raph.anticheat.data.ExemptType;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.data.tracker.MovementTracker;
import me.raph.anticheat.network.PacketInbox;
import me.raph.anticheat.network.PacketInput;
import me.raph.anticheat.update.Vec3;
import org.slf4j.Logger;

/**
 * Main thread half of the packet pipeline: drains every player's {@link PacketInbox} once per tick, in arrival
 * order, keeps the teleport and baseline state in sync with the server, and routes each input to the listener
 * that turns it into an update.
 *
 * <p>Runs at the start of the tick, before {@link PlayerDataManager#tick()}. The server handles packets between
 * ticks, so by then the world and player state read while building updates already include these packets.
 */
public final class PacketInputDispatcher {

    private final PlayerDataManager dataManager;
    private final MovementListener movement;
    private final CombatListener combat;
    private final Logger logger;

    public PacketInputDispatcher(PlayerDataManager dataManager, MovementListener movement, CombatListener combat,
                                 Logger logger) {
        this.dataManager = dataManager;
        this.movement = movement;
        this.combat = combat;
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
        for (int i = 0; i < inbox.capacity() && !data.isRemoved(); i++) {
            PacketInput input = inbox.poll();
            if (input == null) {
                break;
            }
            try {
                dispatch(data, input);
            } catch (RuntimeException e) {
                // Checks are already isolated by PlayerData, so this is tracker or listener code. Start again from
                // a clean baseline rather than measuring the next move against a half updated state.
                data.movement().requestResync();
                logger.error("Failed to process {} for {}", input.getClass().getSimpleName(), data.name(), e);
            }
        }
        if (inbox.clearIfOverflowed()) {
            recoverLostPackets(data);
        }
        // A passenger sends no position, so the move after dismounting starts from wherever the player lands.
        if (data.player().isInsideVehicle()) {
            data.movement().requestResync();
        }
    }

    private void dispatch(PlayerData data, PacketInput input) {
        switch (input) {
            case PacketInput.Move move -> handleMove(data, move);
            case PacketInput.Attack attack -> combat.handleAttack(data, attack);
            case PacketInput.TeleportSent sent -> data.teleports().onSent(sent.teleportId());
            case PacketInput.TeleportConfirm confirm -> handleTeleportConfirm(data, confirm);
        }
    }

    private void handleMove(PlayerData data, PacketInput.Move move) {
        // The server ignores these too: they were sent before the client saw the teleport.
        if (data.teleports().isPending()) {
            return;
        }
        MovementTracker tracker = data.movement();
        if (tracker.awaitingResync()) {
            tracker.resync(move.position());
            return;
        }
        movement.handleMove(data, move);
    }

    private void handleTeleportConfirm(PlayerData data, PacketInput.TeleportConfirm confirm) {
        if (!data.teleports().onConfirm(confirm.teleportId())) {
            return;
        }
        Vec3 position = confirm.position();
        if (position != null) {
            data.movement().resync(position);
        } else {
            data.movement().requestResync();
        }
        // The teleport event fired a round trip ago: exempt the first moves after the client actually arrived.
        data.exemptions().exemptForMoves(ExemptType.TELEPORT,
                ExemptionListener.TELEPORT_MOVES, ExemptionListener.TELEPORT_MAX_MS);
    }

    /**
     * The inbox overflowed, so some packets are gone: a move, a teleport or its confirm may be missing.
     */
    private void recoverLostPackets(PlayerData data) {
        data.teleports().reset();
        data.movement().requestResync();
        data.exemptions().exemptForMoves(ExemptType.RESYNC,
                ExemptionListener.TELEPORT_MOVES, ExemptionListener.TELEPORT_MAX_MS);
        logger.warn("Dropped packets of {}: more than {} were waiting at once", data.name(),
                data.inbox().capacity());
    }
}
