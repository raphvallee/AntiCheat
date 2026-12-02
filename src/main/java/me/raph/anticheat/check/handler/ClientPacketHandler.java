package me.raph.anticheat.check.handler;

import me.raph.anticheat.network.ClientPacket;

/**
 * Implement on a {@link me.raph.anticheat.check.Check} to receive every packet the client sends, in network order.
 * The base of protocol checks: invalid values, impossible combinations, wrong packet order.
 *
 * <p>Called <em>before</em> the framework applies the packet to the client view, so
 * {@link me.raph.anticheat.data.PlayerData#self()} and the other trackers still hold the state the packet must be
 * valid against. For example, a "duplicate sprint" check compares a start sprinting action with
 * {@code self().isSprinting()}, which is still the previous state.
 */
public interface ClientPacketHandler {

    /**
     * @param packet        the packet, copied as the client sent it
     * @param receivedNanos {@link System#nanoTime()} when it arrived from the network
     */
    void handleClientPacket(ClientPacket packet, long receivedNanos);
}
