package me.raph.anticheat.latency;

import me.raph.anticheat.network.PlayerConnection;
import org.slf4j.Logger;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Latency compensation for one player, built on transactions: pings the server sends after the packets that matter,
 * which the client answers (pong) only once it has processed everything sent before them.
 *
 * <h2>The model</h2>
 * Transactions are numbered with a sequence number ({@code seq}) that only grows. For a server packet sent between
 * transaction {@code N} and {@code N + 1}:
 * <ul>
 *   <li>until the client answers {@code N}, it has certainly not applied the packet;</li>
 *   <li>between the answers to {@code N} and {@code N + 1}, it may or may not have;</li>
 *   <li>once it answers {@code N + 1}, it certainly has.</li>
 * </ul>
 * The framework sends a transaction at the end of every server tick and right after packets that change what the
 * client may do (velocity, abilities, game mode, teleports, effects, attributes), so the window is short.
 *
 * <h2>Using it in a check</h2>
 * <ul>
 *   <li>{@link #afterConfirmed(Runnable)}: run code once the client has processed every packet sent so far.</li>
 *   <li>{@link #whenPossiblyReceived(Runnable)}: run code once the client may have processed them.</li>
 *   <li>{@link #compensated(Object)}: a value that follows what the client sees, see {@link Compensated}.</li>
 *   <li>{@link #pingMillis()}: round trip time measured with transactions, harder to fake than keep alives.</li>
 * </ul>
 * Main thread only, like everything that reads it. Tasks run in sequence order, while the pong that confirms them is
 * processed, so a check called for the following packet already sees their effect.
 */
public final class TransactionTracker {

    private static final double PING_SMOOTHING = 0.1;

    private final PlayerConnection connection;
    private final Logger logger;
    private final ArrayDeque<Sent> inFlight = new ArrayDeque<>();
    private final TreeMap<Long, List<Runnable>> tasks = new TreeMap<>();

    private long lastSent;
    private long lastAcknowledged;
    private long lastRttNanos = -1L;
    private double averageRttNanos = -1.0;
    private long lastAckNanos;

    public TransactionTracker(PlayerConnection connection, Logger logger) {
        this.connection = connection;
        this.logger = logger;
    }

    /**
     * Sends a transaction now. Any thread. Only needed for a check that wants a tighter window than the
     * transaction sent at the end of every tick.
     */
    public boolean send() {
        return connection.sendTransaction();
    }

    /**
     * A transaction left the server. Called by the dispatcher in network order.
     */
    public void onSent(int id, long nanoTime) {
        lastSent++;
        inFlight.addLast(new Sent(id, lastSent, nanoTime));
    }

    /**
     * The client answered a ping. Runs every task the answer confirms. Called by the dispatcher in network order.
     */
    public Ack onPong(int id, long nanoTime) {
        if (!PlayerConnection.isTransactionId(id)) {
            return new Ack(AckResult.FOREIGN, -1L, -1L);
        }
        Sent match = null;
        for (Sent sent : inFlight) {
            if (sent.id() == id) {
                match = sent;
                break;
            }
        }
        if (match == null) {
            return new Ack(AckResult.UNKNOWN, -1L, -1L);
        }
        boolean skipped = inFlight.peekFirst() != match;
        while (true) {
            Sent sent = inFlight.pollFirst();
            if (sent == null || sent == match) {
                break;
            }
        }
        long rtt = Math.max(0L, nanoTime - match.nanoTime());
        lastRttNanos = rtt;
        averageRttNanos = averageRttNanos < 0.0 ? rtt : averageRttNanos + (rtt - averageRttNanos) * PING_SMOOTHING;
        lastAckNanos = nanoTime;
        acknowledge(match.seq());
        return new Ack(skipped ? AckResult.SKIPPED : AckResult.IN_ORDER, match.seq(), rtt);
    }

    private void acknowledge(long seq) {
        if (seq <= lastAcknowledged) {
            return;
        }
        lastAcknowledged = seq;
        while (!tasks.isEmpty() && tasks.firstKey() <= seq) {
            Map.Entry<Long, List<Runnable>> entry = tasks.pollFirstEntry();
            for (Runnable task : entry.getValue()) {
                run(task);
            }
        }
    }

    private void run(Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            logger.error("A latency compensated task failed", e);
        }
    }

    /**
     * Runs {@code task} once transaction {@code seq} is answered, right away if it already is.
     */
    public void schedule(long seq, Runnable task) {
        if (seq <= lastAcknowledged) {
            run(task);
            return;
        }
        tasks.computeIfAbsent(seq, key -> new ArrayList<>(2)).add(task);
    }

    /**
     * Runs {@code task} once the client has certainly processed every packet sent before now.
     */
    public void afterConfirmed(Runnable task) {
        schedule(lastSent + 1, task);
    }

    /**
     * Runs {@code task} once the client may have processed every packet sent before now (it answered the
     * transaction sent before them). Pair with {@link #afterConfirmed(Runnable)} to bound the uncertain window.
     */
    public void whenPossiblyReceived(Runnable task) {
        schedule(lastSent, task);
    }

    /**
     * A new latency compensated value, starting at {@code initial} as if the client already had it.
     */
    public <T> Compensated<T> compensated(T initial) {
        return new Compensated<>(this, initial);
    }

    /**
     * Treats every transaction as answered and runs every task. Used when packets were lost and the answers will
     * never be seen.
     */
    public void flush() {
        inFlight.clear();
        acknowledge(Math.max(lastSent + 1, lastAcknowledged));
        lastSent = lastAcknowledged;
    }

    /**
     * Sequence number of the last transaction sent.
     */
    public long lastSent() {
        return lastSent;
    }

    /**
     * Sequence number of the last transaction the client answered.
     */
    public long lastAcknowledged() {
        return lastAcknowledged;
    }

    /**
     * Transactions sent and not answered yet.
     */
    public int pending() {
        return inFlight.size();
    }

    /**
     * Transactions sent and not answered yet, oldest first, with when they left. A keyframe sends them again to the
     * data it builds, so the answers that arrive after it are known there too.
     */
    public List<InFlight> inFlight() {
        List<InFlight> list = new ArrayList<>(inFlight.size());
        for (Sent sent : inFlight) {
            list.add(new InFlight(sent.id(), sent.nanoTime()));
        }
        return list;
    }

    /**
     * How long the oldest unanswered transaction has been waiting, 0 when none is.
     */
    public long oldestPendingNanos(long nanoTime) {
        Sent oldest = inFlight.peekFirst();
        return oldest == null ? 0L : Math.max(0L, nanoTime - oldest.nanoTime());
    }

    /**
     * Round trip time of the last answered transaction in milliseconds, -1 before the first answer.
     */
    public int pingMillis() {
        return lastRttNanos < 0L ? -1 : (int) (lastRttNanos / 1_000_000L);
    }

    /**
     * Smoothed round trip time in milliseconds, -1 before the first answer.
     */
    public int averagePingMillis() {
        return averageRttNanos < 0.0 ? -1 : (int) (averageRttNanos / 1_000_000.0);
    }

    /**
     * {@link System#nanoTime()} of the last answered transaction, 0 before the first.
     */
    public long lastAcknowledgedNanos() {
        return lastAckNanos;
    }

    public enum AckResult {
        /**
         * Answer to the oldest transaction in flight, as a vanilla client does.
         */
        IN_ORDER,
        /**
         * Answer to a later transaction while older ones were still unanswered: the client skipped or reordered
         * answers. Everything up to this one is treated as answered.
         */
        SKIPPED,
        /**
         * One of the framework's ids that is not in flight: never sent, or already answered.
         */
        UNKNOWN,
        /**
         * Not one of the framework's ids (another plugin's ping).
         */
        FOREIGN
    }

    /**
     * Result of one pong.
     *
     * @param seq       sequence number answered, -1 unless {@link AckResult#IN_ORDER} or {@link AckResult#SKIPPED}
     * @param rttNanos  round trip time of this transaction, -1 when there is none
     */
    public record Ack(AckResult result, long seq, long rttNanos) {
    }

    /**
     * A transaction in flight.
     *
     * @param id       transaction id
     * @param nanoTime {@link System#nanoTime()} when it left the server
     */
    public record InFlight(int id, long nanoTime) {
    }

    private record Sent(int id, long seq, long nanoTime) {
    }
}
