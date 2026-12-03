package me.raph.anticheat.data.tracker;

import me.raph.anticheat.server.Probes;
import me.raph.anticheat.update.MoveUpdate;
import me.raph.anticheat.update.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The world comes in a {@link Probes.MoveProbe}, so the tracker is tested without a server.
 */
class MovementTrackerTest {

    private static final Probes.MoveProbe GROUND = probe(true, false);
    private static final Probes.MoveProbe AIR = probe(false, false);
    private static final Probes.MoveProbe ICE = probe(true, true);

    private final MovementTracker tracker = new MovementTracker();

    private static Probes.MoveProbe probe(boolean onGround, boolean ice) {
        return new Probes.MoveProbe(onGround, ice, false, false, false, false, false, false, false, false, false,
                1, 0, 0.13);
    }

    @Test
    void hasNoBaselineBeforeTheFirstResync() {
        assertTrue(tracker.awaitingResync());
        assertNull(tracker.position());
        assertThrows(IllegalStateException.class, () -> tracker.process(new Vec3(0, 64, 0), true, 1, GROUND));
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

    @Test
    void processMeasuresTheMoveFromTheBaseline() {
        tracker.resync(new Vec3(0, 64, 0));
        MoveUpdate update = tracker.process(new Vec3(0.3, 64.42, 0.4), false, 7, AIR);
        assertEquals(0.5, update.deltaXZ(), 1e-9);
        assertEquals(0.42, update.deltaY(), 1e-9);
        assertFalse(update.onGround());
        assertTrue(update.lastOnGround());
        assertEquals(1, update.airTicks());
        assertEquals(1, update.environment().speedLevel());
        assertEquals(0.13, update.environment().movementSpeed());
    }

    @Test
    void ticksSinceCountUpFromTheLastProbeThatSawIt() {
        tracker.resync(new Vec3(0, 64, 0));
        tracker.process(new Vec3(0.1, 64, 0), true, 1, ICE);
        MoveUpdate later = tracker.process(new Vec3(0.2, 64, 0), true, 2, GROUND);
        assertEquals(1, later.environment().ticksSinceIce());
        assertEquals(MovementTracker.NEVER, later.environment().ticksSinceWeb());
    }
}
