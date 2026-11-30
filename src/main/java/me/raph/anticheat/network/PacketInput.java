package me.raph.anticheat.network;

import me.raph.anticheat.update.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * One packet the anticheat needs, copied out of the network buffer on the Netty thread so it can be processed
 * later, in order, on the main thread.
 *
 * <p>Pure data on purpose: no PacketEvents wrapper (it is tied to the packet buffer) and no Bukkit object
 * (it must not be touched off the main thread). Adding a packet means one new record here, one decode branch in
 * {@link me.raph.anticheat.listener.PacketCaptureListener} and one case in
 * {@link me.raph.anticheat.listener.PacketInputDispatcher}; the compiler points at the missing case.
 */
public sealed interface PacketInput {

    /**
     * Client movement packet that carries a position. Rotation only packets are not captured.
     *
     * @param position position claimed by the client
     * @param onGround ground state claimed by the client. Never trust it alone
     */
    record Move(Vec3 position, boolean onGround) implements PacketInput {
    }

    /**
     * Client attacked an entity.
     *
     * @param entityId   network id of the target. May belong to an entity that only exists in packets
     * @param receivedAt epoch millis when the packet arrived. Inputs are processed in batches once per tick, so
     *                   processing time says nothing about the delay between two attacks
     */
    record Attack(int entityId, long receivedAt) implements PacketInput {
    }

    /**
     * Server sent a position packet (teleport, respawn, world change, setback). The server ignores every move
     * until the client confirms this id.
     */
    record TeleportSent(int teleportId) implements PacketInput {
    }

    /**
     * Client accepted a teleport.
     *
     * @param position where the client ended up, {@code null} when the protocol does not say (before 26.3)
     */
    record TeleportConfirm(int teleportId, @Nullable Vec3 position) implements PacketInput {
    }
}
