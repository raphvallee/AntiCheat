package me.raph.anticheat.server;

import org.bukkit.Bukkit;
import org.jspecify.annotations.Nullable;

import java.util.function.Supplier;

/**
 * The live {@link ServerView}: runs every read against Bukkit and, while the player is recorded, passes its result
 * to the {@link TraceSink}.
 *
 * <p>The clock is read once per step and stays frozen until the next one, so the pipeline sees one time per drain
 * or tick (a fraction of a millisecond off the exact time, never more). Thread safe for reading the clock; the rest is
 * main thread only.
 */
public final class BukkitServerView implements ServerView {

    private volatile long millis = System.currentTimeMillis();
    private volatile long nanos = System.nanoTime();
    private volatile int tick = currentTick();
    private volatile @Nullable TraceSink sink;

    /**
     * The current server tick, 0 when there is no server (tests).
     */
    public static int currentTick() {
        return Bukkit.getServer() == null ? 0 : Bukkit.getCurrentTick();
    }

    @Override
    public long millis() {
        return millis;
    }

    @Override
    public long nanos() {
        return nanos;
    }

    @Override
    public int tick() {
        return tick;
    }

    @Override
    public void step(Step step) {
        millis = System.currentTimeMillis();
        nanos = System.nanoTime();
        tick = currentTick();
        TraceSink current = sink;
        if (current != null) {
            current.step(step, millis, nanos, tick);
        }
    }

    @Override
    public <T> T answer(Answer<T> question, @Nullable String argument, Supplier<T> live) {
        T value = live.get();
        TraceSink current = sink;
        if (current != null) {
            current.answer(question, argument, value);
        }
        return value;
    }

    @Override
    public @Nullable TraceSink sink() {
        return sink;
    }

    /**
     * Starts or stops recording this player. Main thread only.
     */
    public void setSink(@Nullable TraceSink sink) {
        this.sink = sink;
    }
}
