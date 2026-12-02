package me.raph.anticheat.update;

/**
 * One movement tick checked by a movement simulation (prediction engine). Seen by every
 * {@link me.raph.anticheat.check.handler.PredictionHandler}.
 *
 * <p>The framework has no prediction engine of its own: these come from Grim, through the optional Grim bridge,
 * only while it is installed ({@link me.raph.anticheat.data.PlayerData#hasPrediction()}).
 *
 * <p>Ordering: Grim simulates a movement packet while it receives it, before this framework captures that packet.
 * The update for a move therefore arrives <em>before</em> the {@link MoveUpdate} of the same packet: the client
 * view and the movement tracker still hold the previous position. Grim may also simulate a tick the client sent no
 * movement packet for, or report a tick late, so do not pair updates with moves one to one.
 *
 * @param source   plugin that ran the simulation, for example {@code "Grim"}
 * @param offset   distance in blocks between the movement the client sent and the closest movement the simulation
 *                 found possible. 0 for a fully explained movement
 * @param nanoTime {@link System#nanoTime()} when the simulation finished
 */
public record PredictionUpdate(String source, double offset, long nanoTime) {
}
