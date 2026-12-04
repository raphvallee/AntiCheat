package me.raph.anticheat.data.tracker;

/**
 * Mirrors the server's "awaiting teleport" state of one player. Main thread only, fed in packet order.
 *
 * <p>After sending a position packet, the server ignores every move until the client confirms that exact
 * teleport id: moves sent before the client saw the teleport are from the old position. Like the server, only
 * the latest id counts, because an unconfirmed teleport is sent again every second with a new id.
 */
public final class TeleportTracker {

    private boolean pending;
    private int awaitedId;

    /**
     * The server sent a position packet with this id.
     */
    public void onSent(int teleportId) {
        pending = true;
        awaitedId = teleportId;
    }

    /**
     * The client confirmed a teleport.
     *
     * @return whether this confirms the teleport the server waits for, so the client is now at the new position
     */
    public boolean onConfirm(int teleportId) {
        if (!pending || teleportId != awaitedId) {
            return false;
        }
        pending = false;
        return true;
    }

    /**
     * Whether moves are currently ignored because the client has not confirmed the last teleport yet.
     */
    public boolean isPending() {
        return pending;
    }

    /**
     * The teleport id the server waits for, -1 when none is pending.
     */
    public int awaitedId() {
        return pending ? awaitedId : -1;
    }

    /**
     * Forgets the awaited teleport, after packets were lost. Never leaves the player stuck as pending.
     */
    public void reset() {
        pending = false;
    }
}
