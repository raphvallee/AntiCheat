package me.raph.anticheat.data.tracker;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeleportTrackerTest {

    private final TeleportTracker teleports = new TeleportTracker();

    @Test
    void notPendingInitially() {
        assertFalse(teleports.isPending());
        assertFalse(teleports.onConfirm(0), "nothing to confirm");
    }

    @Test
    void pendingUntilTheSameIdIsConfirmed() {
        teleports.onSent(7);
        assertTrue(teleports.isPending());
        assertFalse(teleports.onConfirm(6), "another id");
        assertTrue(teleports.isPending());
        assertTrue(teleports.onConfirm(7));
        assertFalse(teleports.isPending());
        assertFalse(teleports.onConfirm(7), "already confirmed");
    }

    @Test
    void onlyTheLatestResentTeleportCounts() {
        teleports.onSent(1);
        teleports.onSent(2);
        assertFalse(teleports.onConfirm(1), "the server waits for the latest id");
        assertTrue(teleports.isPending());
        assertTrue(teleports.onConfirm(2));
    }

    @Test
    void resetNeverLeavesThePlayerPending() {
        teleports.onSent(3);
        teleports.reset();
        assertFalse(teleports.isPending());
        assertFalse(teleports.onConfirm(3));
    }
}
