package me.raph.anticheat.data.tracker;

import me.raph.anticheat.TestFixtures;
import me.raph.anticheat.update.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Baseline handling only: {@link MovementTracker#process} reads the world, which needs a server.
 */
class MovementTrackerTest {

    private final MovementTracker tracker = new MovementTracker(TestFixtures.player("Mover", false));

    @Test
    void hasNoBaselineBeforeTheFirstResync() {
        assertTrue(tracker.awaitingResync());
        assertNull(tracker.position());
        assertThrows(IllegalStateException.class, () -> tracker.process(new Vec3(0, 64, 0), true, 1));
    }

    @Test
    void resyncSetsTheBaselineAndClearsMotion() {
        Vec3 at = new Vec3(10, 64, -5);
        tracker.resync(at);
        assertFalse(tracker.awaitingResync());
        assertEquals(at, tracker.position());
        assertEquals(at, tracker.lastPosition());
        assertEquals(0.0, tracker.deltaXZ());
        assertEquals(0.0, tracker.deltaY());
        assertEquals(0.0, tracker.lastDeltaY());
        assertTrue(tracker.onGround());
        assertTrue(tracker.lastOnGround());
        assertEquals(0, tracker.airTicks());
    }

    @Test
    void requestResyncDropsTheBaselineUntilTheNextResync() {
        tracker.resync(new Vec3(0, 64, 0));
        tracker.requestResync();
        assertTrue(tracker.awaitingResync());
        tracker.resync(new Vec3(1, 64, 1));
        assertFalse(tracker.awaitingResync());
    }
}
