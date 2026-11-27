package me.raph.anticheat.check.handler;

import me.raph.anticheat.update.MoveUpdate;

/**
 * Implement on a {@link me.raph.anticheat.check.Check} to receive every player movement.
 *
 * <p>The update is built once per move from the shared {@link me.raph.anticheat.data.tracker.MovementTracker},
 * so all checks see the same values. Treat it as read only.
 */
public interface MovementHandler {

    /**
     * Called for every movement of the player, after the tracker has been updated.
     *
     * @param update immutable snapshot of the move and the player's surroundings
     */
    void handleMove(MoveUpdate update);
}
