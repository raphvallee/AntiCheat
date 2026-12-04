package me.raph.anticheat.server;

import me.raph.anticheat.network.PacketInput;
import org.jspecify.annotations.Nullable;

/**
 * Receives everything the pipeline did with one player, in the order it did it. Implemented by the flight recorder
 * (writes a trace) and by the replay harness (collects the outcomes). Main thread only.
 */
public interface TraceSink {

    /**
     * A step started, with its frozen clock.
     */
    void step(Step step, long millis, long nanos, int tick);

    /**
     * The dispatcher is about to process an input taken from the inbox.
     */
    void input(PacketInput input, long nanos);

    /**
     * The server answered a question.
     */
    <T> void answer(Answer<T> question, @Nullable String argument, @Nullable T value);

    /**
     * An outside change was applied.
     */
    void event(ServerEvent event);

    /**
     * Something was held against the player.
     */
    void outcome(Outcome outcome);

    /**
     * Whether near misses must be detected for this player (scanning every check's buffer after each update).
     */
    default boolean wantsNearMisses() {
        return true;
    }

    /**
     * The player's data is going away (quit, rejoin, shutdown): nothing follows.
     */
    default void end(String reason) {
    }
}
