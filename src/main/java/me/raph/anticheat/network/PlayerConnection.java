package me.raph.anticheat.network;

import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPing;
import org.jspecify.annotations.Nullable;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The network side of one player: the only per-player object the Netty thread touches.
 *
 * <p>Created on the first play packet, before the player joins, so the packets sent during login (join game,
 * abilities, the first teleport, the first chunks) are not missed. {@link me.raph.anticheat.data.PlayerData}
 * takes it over on join.
 *
 * <p>Thread safe: the inbox is concurrent, the entity id is volatile, transaction ids come from an atomic counter
 * and the ids sent but not seen leaving yet are a concurrent set. The packet limiter counters are only touched by
 * this player's Netty thread.
 */
public final class PlayerConnection {

    /**
     * Highest transaction id. Ids are negative and strictly below the {@code short} range: other plugins use
     * positive ids, and Grim uses {@code 0} to {@code -32767} (it only accepts ids that fit in a {@code short}),
     * so neither ever sees one of ours as its own, nor we one of theirs.
     */
    static final int ID_BASE = Short.MIN_VALUE - 1;
    /**
     * Ids cycle through {@code ID_BASE} down to {@code ID_BASE - ID_MASK}, far above {@link Integer#MIN_VALUE}.
     */
    private static final int ID_MASK = 0x3FFF_FFFF;
    /**
     * Ids sent but never seen leaving (a cancelled ping) stay in {@link #sentIds}. Past this many, it is cleared,
     * so a plugin cancelling every ping cannot grow it without limit.
     */
    private static final int MAX_UNSEEN_IDS = 4096;
    private static final long SECOND_NANOS = 1_000_000_000L;

    private final @Nullable User user;
    private final PacketInbox inbox;
    private final AtomicInteger transactions = new AtomicInteger();
    /**
     * Ids of the transactions this connection sent that the capture listener has not seen leave yet.
     */
    private final Set<Integer> sentIds = ConcurrentHashMap.newKeySet();
    private volatile int entityId = -1;

    private long limiterWindowStart;
    private int limiterCount;
    private volatile boolean limitExceeded;

    public PlayerConnection(@Nullable User user) {
        this(user, new PacketInbox());
    }

    public PlayerConnection(@Nullable User user, PacketInbox inbox) {
        this.user = user;
        this.inbox = inbox;
    }

    /**
     * Whether {@code id} is in the framework's transaction id range. Says nothing about who sent it: use
     * {@link #claimSent(int)} for outgoing pings. A pong outside this range is another plugin's.
     */
    public static boolean isTransactionId(int id) {
        return id <= ID_BASE && id >= ID_BASE - ID_MASK;
    }

    /**
     * The id of the transaction number {@code counter}, always in the range of {@link #isTransactionId(int)}.
     */
    public static int transactionId(int counter) {
        return ID_BASE - (counter & ID_MASK);
    }

    /**
     * Takes the next transaction id and remembers it as sent by this connection. Any thread.
     */
    int nextTransactionId() {
        int id = transactionId(transactions.getAndIncrement());
        if (sentIds.size() >= MAX_UNSEEN_IDS) {
            sentIds.clear();
        }
        sentIds.add(id);
        return id;
    }

    /**
     * An outgoing ping with this id is leaving. Netty thread, called by the capture listener.
     *
     * @return {@code true} if this connection sent it (once per id): it is one of the framework's transactions.
     *         {@code false} for another plugin's ping (Grim's, for example), which the framework must ignore
     */
    public boolean claimSent(int id) {
        return isTransactionId(id) && sentIds.remove(id);
    }

    /**
     * Sends a transaction (ping) to the client. Any thread. The capture listener sees it go out and queues it in
     * network order, which is how the main thread learns about it.
     *
     * @return {@code false} when the client cannot receive one now (not in the play state, or no connection)
     */
    public boolean sendTransaction() {
        if (user == null || user.getEncoderState() != ConnectionState.PLAY) {
            return false;
        }
        // Remembered before sending: the capture listener sees the packet leave right after, on the Netty thread.
        user.sendPacket(new WrapperPlayServerPing(nextTransactionId()));
        return true;
    }

    /**
     * Counts one received packet for the packet limiter. Netty thread of this player only.
     *
     * @return packets received during the current one second window, this one included
     */
    public int countPacket(long nanoTime) {
        if (nanoTime - limiterWindowStart >= SECOND_NANOS) {
            limiterWindowStart = nanoTime;
            limiterCount = 0;
        }
        return ++limiterCount;
    }

    /**
     * Marks the connection as over the packet limit.
     *
     * @return {@code true} the first time only, so the kick is scheduled once
     */
    public boolean markLimitExceeded() {
        if (limitExceeded) {
            return false;
        }
        limitExceeded = true;
        return true;
    }

    public boolean isLimitExceeded() {
        return limitExceeded;
    }

    /**
     * PacketEvents user, {@code null} for a connection built without PacketEvents (tests).
     */
    public @Nullable User user() {
        return user;
    }

    public PacketInbox inbox() {
        return inbox;
    }

    /**
     * The player's own entity id, -1 until known.
     */
    public int entityId() {
        return entityId;
    }

    public void setEntityId(int entityId) {
        this.entityId = entityId;
    }
}
