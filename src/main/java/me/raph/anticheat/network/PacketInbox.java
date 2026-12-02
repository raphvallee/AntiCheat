package me.raph.anticheat.network;

import org.jspecify.annotations.Nullable;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded queue of one player's {@link PacketInput}s in both directions, from the Netty thread (producer) to the
 * main thread (single consumer). Network order is kept, and each input is stamped with {@link System#nanoTime()}
 * when it was captured.
 *
 * <p>Bounded so a client flooding packets cannot grow memory without limit (the packet limiter normally kicks them
 * long before). Once full, the inbox drops <em>every</em> input until the consumer calls
 * {@link #clearIfOverflowed()}: a queue with a hole in the middle would make the next move look like a jump. The
 * consumer then starts again from a fresh baseline.
 */
public final class PacketInbox {

    /**
     * Server packets (entity moves, chunks) dominate. Only a frozen server or a flooding client gets there.
     */
    public static final int DEFAULT_CAPACITY = 1 << 17;

    private final Queue<Received> queue = new ConcurrentLinkedQueue<>();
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
     * Adds an input, stamped with the current time. Any thread.
     *
     * @return {@code false} if it was dropped because the inbox is full or recovering from an overflow
     */
    public boolean offer(PacketInput input) {
        return offer(input, System.nanoTime());
    }

    /**
     * Adds an input captured at {@code nanoTime}. Any thread.
     */
    public boolean offer(PacketInput input, long nanoTime) {
        if (overflowed) {
            return false;
        }
        if (size.incrementAndGet() > capacity) {
            size.decrementAndGet();
            overflowed = true;
            return false;
        }
        queue.offer(new Received(input, nanoTime));
        return true;
    }

    /**
     * Takes the oldest input, or {@code null} if empty. Consumer thread only.
     */
    public @Nullable Received poll() {
        Received received = queue.poll();
        if (received != null) {
            size.decrementAndGet();
        }
        return received;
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
            // Everything queued is from before the hole: useless once the state is reset.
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

    /**
     * An input and the {@link System#nanoTime()} at which it crossed the network layer.
     */
    public record Received(PacketInput input, long nanoTime) {
    }
}
