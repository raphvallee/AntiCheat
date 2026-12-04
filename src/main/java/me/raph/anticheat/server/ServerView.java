package me.raph.anticheat.server;

import org.jspecify.annotations.Nullable;

import java.util.function.Supplier;

/**
 * Everything the packet pipeline learns from the server instead of from packets: the clock, and every Bukkit read
 * (the world around the player, their live state, attack targets, attributes). The pipeline never reads Bukkit any
 * other way.
 *
 * <p>Why it exists: a recording of what a player sent can then be replayed without a server. Live, the
 * {@linkplain BukkitServerView Bukkit view} runs the read and, while the player is recorded, writes its result into
 * the trace. In replay, the view serves the recorded results back, in the same order, so the same code reaches the
 * same decisions.
 *
 * <p>Rules for pipeline code:
 * <ul>
 *   <li>Read the time with {@link #millis()}, {@link #nanos()} and {@link #tick()}, never with {@code System} or
 *       {@code Bukkit}. They are frozen for the duration of a {@link Step}.</li>
 *   <li>Put every Bukkit read inside the supplier of {@link #answer}: the supplier only runs live. In replay the
 *       {@code Player} is a stub that throws, so a read outside an answer fails loudly.</li>
 *   <li>One {@link Answer} kind per question, read in a fixed order: a replay that asks something else at that point
 *       has diverged and stops.</li>
 * </ul>
 */
public interface ServerView {

    /**
     * Epoch millis at the start of the current step.
     */
    long millis();

    /**
     * {@link System#nanoTime()} at the start of the current step, on the same scale as packet timestamps.
     */
    long nanos();

    /**
     * Server tick number at the start of the current step.
     */
    int tick();

    /**
     * Starts a step: freezes the clock and, while recording, writes it to the trace. Main thread only.
     */
    void step(Step step);

    /**
     * The answer to a question about the server.
     *
     * @param question what is asked
     * @param argument what it is asked about (an attribute key, an entity id), only for questions that take one
     * @param live     reads the server; only called live
     */
    <T> T answer(Answer<T> question, @Nullable String argument, Supplier<T> live);

    default <T> T answer(Answer<T> question, Supplier<T> live) {
        return answer(question, null, live);
    }

    /**
     * The answer to a question without recording it, for a keyframe that asks on the side what a fresh join would
     * ask (see {@code capture/Keyframes}). Live only: a replay never builds keyframes.
     */
    default <T> T peek(Answer<T> question, @Nullable String argument, Supplier<T> live) {
        return live.get();
    }

    /**
     * Where this player's trace goes, {@code null} when nothing records them.
     */
    @Nullable TraceSink sink();
}
