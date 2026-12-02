package me.raph.anticheat.network;

import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPing;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * The network side of one player: the only per-player object the Netty thread touches.
 *
 * <p>Created on the first play packet, before the player joins, so the packets sent during login (join game,
 * abilities, the first teleport, the first chunks) are not missed. {@link me.raph.anticheat.data.PlayerData}
 * takes it over on join.
 *
 * <p>Thread safe: the inbox is concurrent, the entity id is volatile, transaction ids come from an atomic counter.
 * The packet limiter counters are only touched by this player's Netty thread.
 */
public final class PlayerConnection {

    /**
     * Transaction ids are negative, so they never collide with the positive ids other plugins use for pings.
     */
    private static final int ID_MASK = 0x3FFF_FFFF;
    private static final long SECOND_NANOS = 1_000_000_000L;

    private final @Nullable User user;
    private final PacketInbox inbox;
    private final AtomicInteger transactions = new AtomicInteger();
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
     * Whether a pong id answers one of the framework's transactions.
     */
    public static boolean isTransactionId(int id) {
        return id < 0 && id >= -1 - ID_MASK;
    }

    static int transactionId(int counter) {
        return -1 - (counter & ID_MASK);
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
        user.sendPacket(new WrapperPlayServerPing(transactionId(transactions.getAndIncrement())));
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
