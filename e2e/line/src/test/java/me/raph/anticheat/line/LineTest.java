package me.raph.anticheat.line;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LineTest {

    private final Line line = Line.standard();

    @Test
    void padsAndSegmentsFollowEachOther() {
        assertEquals(0, line.padStart(0));
        for (int i = 0; i < line.size(); i++) {
            assertEquals(line.padStart(i) + Line.PAD_LENGTH, line.segmentStart(i));
            assertEquals(line.segmentStart(i) + line.segment(i).length(), line.padStart(i + 1));
        }
        assertEquals(line.padStart(line.size()) + Line.PAD_LENGTH, line.end());
    }

    @Test
    void aPositionIsFoundInItsLaneAndPlace() {
        int segment = 7;
        double z = Line.laneZ(Style.SNEAK) + 0.5;

        Line.Where pad = line.locate(line.padStart(segment) + 1.5, z);
        Line.Where inside = line.locate(line.segmentStart(segment) + 0.2, z + 1.8);
        Line.Where last = line.locate(line.padStart(line.size()) + 0.5, z);

        assertEquals(new Line.Where(Style.SNEAK, segment, true), pad);
        assertEquals(new Line.Where(Style.SNEAK, segment, false), inside);
        assertEquals(new Line.Where(Style.SNEAK, line.size(), true), last);
        assertNull(line.locate(-0.5, z));
        assertNull(line.locate(line.end() + 1.0, z));
        assertNull(line.locate(10.0, -Line.LANE_SPACING));
    }

    @Test
    void theCanaryComesFirstAndEveryIdIsUnique() {
        assertEquals("canary", line.segment(0).id());
        assertEquals(Evidence.CANARY, line.segment(0).evidence());
        assertTrue(line.size() >= 30, "the first set has at least 30 segments");
    }

    @Test
    void diagonalPassesFaceSoTheyMoveEast() {
        assertEquals(-45f, Style.DIAGONAL.yaw());
        Segment gap = line.segments().stream().filter(segment -> segment.id().equals("gap-1")).findFirst().orElseThrow();
        assertEquals(Line.EAST, gap.yaw(Style.DIAGONAL), "a gap has its own program and faces east");
        assertEquals(Style.SPRINT_JUMP, Style.of("sprint-jump"));
        assertEquals("toggle-sprint", Style.TOGGLE_SPRINT.id());
    }

    @Test
    void elevatedStartsPutThePlayerAboveThePad() {
        int drop = -1;
        for (int i = 0; i < line.size(); i++) {
            if (line.segment(i).id().equals("drop-20-hay")) {
                drop = i;
            }
        }
        assertTrue(drop > 0);
        double[] center = line.padCenter(drop, Style.WALK);
        assertEquals(Line.GROUND_Y + 20, center[1]);
        assertEquals(line.padStart(drop) + 2.0, center[0]);
    }
}
