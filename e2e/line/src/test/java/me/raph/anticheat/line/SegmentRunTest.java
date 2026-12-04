package me.raph.anticheat.line;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SegmentRunTest {

    private static Segment segment(String id) {
        return Segments.ALL.stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
    }

    private static SegmentRun reached(String id, double startY, double... ys) {
        SegmentRun run = new SegmentRun(Style.WALK, segment(id), 0L);
        run.started(10L, startY);
        for (double y : ys) {
            run.tick(y, false, false, Set.of(), -1.0);
        }
        run.end(SegmentRun.End.REACHED, 1000L);
        return run;
    }

    @Test
    void aCleanRunPasses() {
        SegmentRun run = reached("stone", 64.0, 64.0, 64.0);

        assertEquals(Verdict.PASS, run.judge());
        assertTrue(run.reasons().isEmpty());
    }

    @Test
    void aShoveIsProvenBySidewaysDistance() {
        SegmentRun pushedLittle = reached("piston-shove", 64.0, 64.0);
        pushedLittle.lateral(0.3);
        assertEquals(Verdict.INVALID, pushedLittle.judge());
        assertTrue(pushedLittle.reasons().getFirst().startsWith("not shoved"));

        SegmentRun shoved = reached("piston-shove", 64.0, 64.0);
        shoved.lateral(0.2);
        shoved.lateral(0.8);
        shoved.lateral(0.1);
        assertEquals(Verdict.PASS, shoved.judge());
        assertEquals(0.8, shoved.lateral());
    }

    @Test
    void aFlagFailsEvenWhenTheSegmentDidNotComplete() {
        SegmentRun run = new SegmentRun(Style.WALK, segment("stone"), 0L);
        run.started(10L, 64.0);
        run.hit(new SegmentRun.Hit("FLAG", "SpeedA", 1.0, 20L));
        run.end(SegmentRun.End.TIMEOUT, 1000L);

        assertEquals(Verdict.FAIL, run.judge());
        assertEquals("FLAG SpeedA", run.reasons().getFirst());
        assertTrue(run.reasons().contains("timeout"));
    }

    @Test
    void notPlainVanillaIsInvalidEvenWithAFlag() {
        SegmentRun run = reached("stone", 64.0, 64.0);
        run.hit(new SegmentRun.Hit("FLAG", "SpeedA", 1.0, 20L));
        run.tick(64.0, false, false, Set.of(), 0.01);

        assertEquals(Verdict.INVALID, run.judge());
        assertTrue(run.reasons().getFirst().startsWith("Grim offset"));
    }

    @Test
    void aServerCorrectionIsInvalid() {
        SegmentRun run = reached("stone", 64.0, 64.0);
        run.corrected();

        assertEquals(Verdict.INVALID, run.judge());
    }

    @Test
    void missingEvidenceIsInvalid() {
        assertEquals(Verdict.INVALID, reached("ladder", 64.0, 64.0, 66.0).judge());
        assertEquals(Verdict.PASS, reached("ladder", 64.0, 64.0, 68.0).judge());
        assertEquals(Verdict.INVALID, reached("drop-10-water", 74.0, 74.0, 66.0).judge());
        assertEquals(Verdict.PASS, reached("drop-10-water", 74.0, 74.0, 64.0).judge());
        assertEquals(Verdict.INVALID, reached("gap-2", 64.0, 64.0, 62.0).judge());
        assertEquals(Verdict.PASS, reached("gap-2", 64.0, 64.5, 64.0).judge());
    }

    @Test
    void theCanaryFlagIsEvidenceNotAFailure() {
        SegmentRun run = reached("canary", 64.0, 64.0);
        assertEquals(Verdict.INVALID, run.judge(), "no canary flag");

        run.hit(new SegmentRun.Hit("FLAG", SegmentRun.CANARY_CHECK, 1.0, 20L));
        assertEquals(Verdict.PASS, run.judge());
        assertTrue(run.canaryFlagged());

        run.hit(new SegmentRun.Hit("FLAG", "SpeedA", 1.0, 30L));
        assertEquals(Verdict.FAIL, run.judge());
    }

    @Test
    void nearMissesAndWeakCoverageWarn() {
        SegmentRun near = reached("stone", 64.0, 64.0);
        near.hit(new SegmentRun.Hit("NEAR_MISS", "SpeedA", 3.0, 20L));
        assertEquals(Verdict.WARN, near.judge());

        SegmentRun exempt = new SegmentRun(Style.WALK, segment("stone"), 0L);
        exempt.started(0L, 64.0);
        for (int i = 0; i < 10; i++) {
            exempt.tick(64.0, false, false, i < 6 ? Set.of("TELEPORT") : Set.of(), -1.0);
        }
        exempt.end(SegmentRun.End.REACHED, 500L);
        assertEquals(Verdict.WARN, exempt.judge());
        assertTrue(exempt.reasons().getFirst().contains("TELEPORT"));
    }

    @Test
    void theFirstEndIsKept() {
        SegmentRun run = reached("stone", 64.0, 64.0);
        run.end(SegmentRun.End.ABORTED, 2000L);

        assertEquals(SegmentRun.End.REACHED, run.end());
        assertEquals(1000L, run.endedMillis());
    }
}
