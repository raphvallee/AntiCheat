package me.raph.anticheat.network;

/**
 * One packet, copied out of the network buffer on the Netty thread so it can be processed later, in order, on the
 * main thread. Either a packet the client sent ({@link ClientPacket}), one the server sent ({@link ServerPacket}),
 * or an input another plugin produced while handling those packets ({@link IntegrationInput}, see the Grim bridge).
 *
 * <p>Both directions share one queue per player, so the main thread sees them exactly in the order they crossed the
 * network. That order is what latency compensation is built on: a server packet followed by a transaction is
 * known to be applied by the client once the client answers that transaction.
 *
 * <p>Pure data on purpose: no PacketEvents wrapper (it is tied to the packet buffer) and no Bukkit object
 * (it must not be touched off the main thread). Adding a packet means one new record in {@link ClientPacket} or
 * {@link ServerPacket} and one decode branch in {@link me.raph.anticheat.listener.PacketCaptureListener}.
 */
public sealed interface PacketInput permits ClientPacket, ServerPacket, IntegrationInput {
}
