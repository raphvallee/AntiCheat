package me.raph.anticheat.data.tracker;

import me.raph.anticheat.update.RotationUpdate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RotationTrackerTest {

    @Test
    void firstRotationHasNoDelta() {
        RotationTracker tracker = new RotationTracker();
        RotationUpdate first = tracker.process(90f, 10f);
        assertTrue(first.afterTeleport());
        assertEquals(0f, first.deltaYaw());

        RotationUpdate second = tracker.process(95f, 12f);
        assertFalse(second.afterTeleport());
        assertEquals(5f, second.deltaYaw(), 1e-6);
        assertEquals(2f, second.deltaPitch(), 1e-6);
        assertEquals(5f, tracker.process(100f, 12f).lastDeltaYaw(), 1e-6);
    }

    @Test
    void teleportResetsTheBaseline() {
        RotationTracker tracker = new RotationTracker();
        tracker.process(0f, 0f);
        tracker.process(1f, 1f);
        tracker.onTeleport();
        assertTrue(tracker.process(180f, 0f).afterTeleport());
    }

    @Test
    void recoversTheSensitivityStep() {
        RotationTracker tracker = new RotationTracker();
        double step = 0.0573;
        int[] multiples = {3, 7, 2, 9, 4, 5, 11, 6, 8, 3, 13, 2, 7, 5, 9, 4, 6, 10, 3, 7};
        float pitch = 0f;
        tracker.process(0f, pitch);
        RotationUpdate last = null;
        for (int multiple : multiples) {
            pitch += (float) (step * multiple);
            last = tracker.process(0f, pitch);
        }
        assertNotNull(last);
        assertEquals(step, last.sensitivityDivisor(), 2e-3);
    }

    @Test
    void wrapsYaw() {
        RotationUpdate update = new RotationUpdate(0f, 0f, 350f, 0f, 0f, 0f, 0.0, false);
        assertEquals(-10f, update.wrappedDeltaYaw(), 1e-6);
    }
}
