package me.raph.anticheat.check.handler;

import me.raph.anticheat.network.ServerPacket;

/**
 * Implement on a {@link me.raph.anticheat.check.Check} to see every packet the server sends to the player, in
 * network order.
 *
 * <p>Called when the packet leaves the server, so the client does not have it yet. The framework already tracks
 * what the client sees ({@link me.raph.anticheat.data.PlayerData#self()}, {@code entities()}, {@code world()},
 * {@code inventory()}); to act once the client did apply a packet, call
 * {@code data().latency().afterConfirmed(...)} from here.
 */
public interface ServerPacketHandler {

    /**
     * @param packet    the packet
     * @param sentNanos {@link System#nanoTime()} when it left the server
     */
    void handleServerPacket(ServerPacket packet, long sentNanos);
}
