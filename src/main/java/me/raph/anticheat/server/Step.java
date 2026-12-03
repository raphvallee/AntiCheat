package me.raph.anticheat.server;

/**
 * The moments the pipeline works on a player. The clock of the {@link ServerView} is frozen for each, so a replay
 * sees the same time as the live run.
 */
public enum Step {
    /**
     * The player joined: their data is being created.
     */
    JOIN,
    /**
     * Start of the tick: the dispatcher drains the player's inbox.
     */
    DRAIN,
    /**
     * After the drain: live states are refreshed and tick handlers run.
     */
    TICK
}
