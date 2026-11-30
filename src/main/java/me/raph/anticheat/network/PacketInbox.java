package me.raph.anticheat.network;

import org.jspecify.annotations.Nullable;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded queue of one player's {@link PacketInput}s, from the Netty thread (producer) to the main thread
 * (single consumer). Arrival order is kept.
 *
 * <p>Bounded so a client flooding packets cannot grow memory without limit. Once full, the inbox drops
 * <em>every</em> input until the consumer calls {@link #clearIfOverflowed()}: a queue with a hole in the middle
 * would make the next move look like a jump. The consumer then starts again from a fresh baseline.
 */
public final class PacketInbox {

    /**
     * About 50 seconds of movement at 20 moves per second. Only a frozen server or a flooding client gets there.
     */
    public static final int DEFAULT_CAPACITY = 1024;

    private final Queue<PacketInput> queue = new ConcurrentLinkedQueue<>();
    private final AtomicInteger size = new AtomicInteger();
    private final int capacity;
    private volatile boolean overflowed;

    public PacketInbox() {
        this(DEFAULT_CAPACITY);
    }

    public PacketInbox(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
    }

    /**
     * Adds an input. Any thread.
     *
     * @return {@code false} if it was dropped because the inbox is full or recovering from an overflow
     */
    public boolean offer(PacketInput input) {
        if (overflowed) {
            return false;
        }
        if (size.incrementAndGet() > capacity) {
            size.decrementAndGet();
            overflowed = true;
            return false;
        }
        queue.offer(input);
        return true;
    }

    /**
     * Takes the oldest input, or {@code null} if empty. Consumer thread only.
     */
    public @Nullable PacketInput poll() {
        PacketInput input = queue.poll();
        if (input != null) {
            size.decrementAndGet();
        }
        return input;
    }

    /**
     * If inputs were dropped since the last call, empties the inbox, accepts inputs again and returns {@code true}.
     * Consumer thread only.
     */
    public boolean clearIfOverflowed() {
        if (!overflowed) {
            return false;
        }
        while (poll() != null) {
            // Everything queued is from before the hole: useless once the baseline is reset.
        }
        overflowed = false;
        return true;
    }

    public int capacity() {
        return capacity;
    }

    public int size() {
        return size.get();
    }
}
