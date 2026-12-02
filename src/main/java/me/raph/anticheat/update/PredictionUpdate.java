package me.raph.anticheat.update;

/**
 * One movement tick checked by a movement simulation (prediction engine). Seen by every
 * {@link me.raph.anticheat.check.handler.PredictionHandler}.
 *
 * <p>The framework has no prediction engine of its own: these come from Grim, through the optional Grim bridge,
 * only while it is installed ({@link me.raph.anticheat.data.PlayerData#hasPrediction()}).
 *
 * <p>Ordering: there is one update per movement packet Grim simulated, and none for a tick without one. Grim runs
 * its own copy of PacketEvents, so which plugin reads a packet first depends on the order of their handlers in the
 * Netty pipeline, not on listener priorities. Observed with Grim 2.3.75: the update for a move usually arrives just
 * <em>before</em> the {@link MoveUpdate} of the same packet (the client view and the movement tracker still hold
 * the previous position), but for the first move after a teleport Grim may report it after that move. Never pair
 * updates with moves by order.
 *
 * @param source   plugin that ran the simulation, for example {@code "Grim"}
 * @param offset   distance in blocks between the movement the client sent and the closest movement the simulation
 *                 found possible. 0 for a fully explained movement
 * @param nanoTime {@link System#nanoTime()} when the simulation finished
 */
public record PredictionUpdate(String source, double offset, long nanoTime) {
}
