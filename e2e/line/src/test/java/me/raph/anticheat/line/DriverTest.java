package me.raph.anticheat.line;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DriverTest {

    /**
     * A game with keys only: the test moves the player itself. The sprint key toggles when the option says so.
     */
    static final class FakeBody implements Driver.Body {
        double x;
        double y = Line.GROUND_Y;
        double z;
        boolean onGround = true;
        boolean toggleSprint;
        boolean autoJump;
        final Set<Key> down = EnumSet.noneOf(Key.class);
        final List<String> log = new ArrayList<>();
        int canaries;

        @Override
        public double x() {
            return x;
        }

        @Override
        public double y() {
            return y;
        }

        @Override
        public double z() {
            return z;
        }

        @Override
        public boolean onGround() {
            return onGround;
        }

        @Override
        public void key(Key key, boolean pressed, boolean click) {
            if (key == Key.SPRINT && toggleSprint) {
                if (pressed && !down.remove(key)) {
                    down.add(key);
                }
            } else if (pressed) {
                down.add(key);
            } else {
                down.remove(key);
            }
            if (click) {
                log.add("click " + key);
            }
        }

        @Override
        public boolean isDown(Key key) {
            return down.contains(key);
        }

        @Override
        public void options(boolean autoJump, boolean toggleSprint) {
            this.autoJump = autoJump;
            this.toggleSprint = toggleSprint;
        }

        @Override
        public void canary() {
            canaries++;
        }

        void at(Line line, int pad, Style style) {
            double[] center = line.padCenter(pad, style);
            x = center[0];
            y = center[1];
            z = center[2];
        }
    }

    private static void stand(Driver driver, FakeBody body, int ticks) {
        for (int i = 0; i < ticks; i++) {
            driver.tick(body);
        }
    }

    @Test
    void standsStillOnAPadThenPlaysTheSegmentWithTheLaneStyle() {
        Line line = Line.standard();
        Driver driver = new Driver(line);
        FakeBody body = new FakeBody();
        body.at(line, 1, Style.SPRINT);

        stand(driver, body, Line.STILL_TICKS);
        assertEquals(-1, driver.running());
        assertTrue(body.down.isEmpty());

        driver.tick(body);
        assertEquals(1, driver.running());
        assertEquals(EnumSet.of(Key.FORWARD, Key.SPRINT), body.down);
        assertEquals(Style.SPRINT, driver.style());
    }

    @Test
    void aMoveOnThePadRestartsTheWait() {
        Line line = Line.standard();
        Driver driver = new Driver(line);
        FakeBody body = new FakeBody();
        body.at(line, 1, Style.WALK);

        stand(driver, body, Line.STILL_TICKS - 1);
        body.x += 0.1;
        stand(driver, body, Line.STILL_TICKS);
        assertEquals(-1, driver.running());
        driver.tick(body);
        assertEquals(1, driver.running());
    }

    @Test
    void reachingTheNextPadReleasesEverything() {
        Line line = Line.standard();
        Driver driver = new Driver(line);
        FakeBody body = new FakeBody();
        body.at(line, 1, Style.WALK);
        stand(driver, body, Line.STILL_TICKS + 1);
        body.x = line.segmentStart(1) + 1.0;
        driver.tick(body);
        assertTrue(body.down.contains(Key.FORWARD));

        body.x = line.padStart(2) + 0.5;
        driver.tick(body);

        assertEquals(-1, driver.running());
        assertTrue(body.down.isEmpty());
    }

    @Test
    void aTapLastsOneTickAndFiresAtItsPosition() {
        Line line = Line.standard();
        Driver driver = new Driver(line);
        FakeBody body = new FakeBody();
        int steps = index(line, "step-ups");
        body.at(line, steps, Style.WALK);
        stand(driver, body, Line.STILL_TICKS + 1);
        double tapAt = line.segmentStart(steps) + Segments.STEPS[0] - 0.45;

        body.x = tapAt - 0.1;
        driver.tick(body);
        assertFalse(body.down.contains(Key.JUMP));
        body.x = tapAt + 0.05;
        driver.tick(body);
        assertTrue(body.down.contains(Key.JUMP));
        body.x += 0.2;
        driver.tick(body);
        assertFalse(body.down.contains(Key.JUMP));
        assertEquals(1, body.log.stream().filter("click JUMP"::equals).count());
    }

    @Test
    void anEdgeTapFiresOnTheLastTickBeforeTheEdge() {
        Line line = Line.standard();
        Driver driver = new Driver(line);
        FakeBody body = new FakeBody();
        int gap = index(line, "gap-4");
        body.at(line, gap, Style.WALK);
        stand(driver, body, Line.STILL_TICKS + 1);
        assertEquals(EnumSet.of(Key.FORWARD, Key.SPRINT), body.down, "a gap has its own program");
        double edge = line.segmentStart(gap) + Segments.GAP_EDGE + Segments.EDGE_OVERHANG;

        // Walking at 0.25 blocks a tick up to the edge.
        while (body.x + 0.25 < edge - 0.35) {
            body.x += 0.25;
            driver.tick(body);
            assertFalse(body.down.contains(Key.JUMP), "too early at " + (body.x - edge));
        }
        body.x = edge - 0.35;
        driver.tick(body);
        assertFalse(body.down.contains(Key.JUMP), "next tick still short of the edge");
        body.x = edge - 0.1;
        driver.tick(body);
        assertTrue(body.down.contains(Key.JUMP), "next tick would be past the edge");
        body.x = edge + 0.15;
        driver.tick(body);
        assertFalse(body.down.contains(Key.JUMP));
        assertEquals(1, body.log.stream().filter("click JUMP"::equals).count());
    }

    private static int index(Line line, String id) {
        for (int i = 0; i < line.size(); i++) {
            if (line.segment(i).id().equals(id)) {
                return i;
            }
        }
        throw new IllegalArgumentException(id);
    }

    @Test
    void toggleSprintIsOnePressOnAndOnePressOff() {
        Line line = Line.standard();
        Driver driver = new Driver(line);
        FakeBody body = new FakeBody();
        body.at(line, 1, Style.TOGGLE_SPRINT);
        stand(driver, body, Line.STILL_TICKS + 1);

        assertTrue(body.toggleSprint);
        assertTrue(body.down.contains(Key.SPRINT));
        driver.tick(body);
        driver.tick(body);
        assertTrue(body.down.contains(Key.SPRINT), "held on without pressing again");
        assertEquals(1, body.log.stream().filter("click SPRINT"::equals).count());

        body.x = line.padStart(2) + 0.5;
        driver.tick(body);
        assertFalse(body.down.contains(Key.SPRINT));
        assertEquals(2, body.log.stream().filter("click SPRINT"::equals).count());
    }

    @Test
    void aNewLaneSetsItsOptions() {
        Line line = Line.standard();
        Driver driver = new Driver(line);
        FakeBody body = new FakeBody();
        body.at(line, 0, Style.AUTO_JUMP);

        driver.tick(body);

        assertTrue(body.autoJump);
        assertFalse(body.toggleSprint);
        body.at(line, 0, Style.WALK);
        driver.tick(body);
        assertFalse(body.autoJump);
    }

    @Test
    void theCanaryFiresOnce() {
        Line line = Line.standard();
        Driver driver = new Driver(line);
        FakeBody body = new FakeBody();
        body.at(line, 0, Style.WALK);
        stand(driver, body, Line.STILL_TICKS + 1);

        for (double dx = 0.0; dx < 3.0; dx += 0.2) {
            body.x = line.segmentStart(0) + dx;
            driver.tick(body);
        }

        assertEquals(1, body.canaries);
    }

    @Test
    void offTheLineNothingIsHeld() {
        Line line = Line.standard();
        Driver driver = new Driver(line);
        FakeBody body = new FakeBody();
        body.at(line, 1, Style.WALK);
        stand(driver, body, Line.STILL_TICKS + 1);

        body.z = -100;
        driver.tick(body);

        assertTrue(body.down.isEmpty());
        assertEquals(-1, driver.running());
    }
}
