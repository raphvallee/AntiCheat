package me.raph.anticheat.replay;

import me.raph.anticheat.api.PerformanceProfile;
import me.raph.anticheat.profile.Profiler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The walk the benchmark uses: a session walked one tick at a time is the same replay, and sessions over one loaded
 * trace stay independent of each other.
 */
class ReplayBenchTest {

    @TempDir
    Path root;

    @BeforeAll
    static void packetEvents() {
        OfflinePacketEvents.install();
    }

    @Test
    void aSessionWalkedTickByTickGivesTheSameResultAsReplay() throws Exception {
        Path trace = ScriptedSession.record(root, 200);
        assertNotNull(trace, "the session flagged, so it was kept");

        ReplayResult whole = ReplayHarness.replay(trace);
        ReplayHarness.Session session = ReplayHarness.Session.open(ReplayHarness.Session.load(trace),
                ReplayHarness.Mode.STRICT, Profiler.NONE);
        int ticksWalked = 0;
        while (session.advanceTick()) {
            ticksWalked++;
        }
        ReplayResult walked = session.result();

        assertNull(whole.failure(), () -> String.valueOf(whole.failure()));
        assertNull(walked.failure(), () -> String.valueOf(walked.failure()));
        assertTrue(whole.faithful(), whole::difference);
        assertTrue(walked.faithful(), walked::difference);
        assertEquals(whole.ticks(), walked.ticks());
        assertEquals(whole.inputs(), walked.inputs());
        assertEquals(whole.replayed(), walked.replayed());
        assertEquals(walked.ticks(), ticksWalked);
    }

    @Test
    void threePlayersOverOneListStayFaithful() throws Exception {
        Path trace = ScriptedSession.record(root, 200);
        assertNotNull(trace, "the session flagged, so it was kept");
        ReplayHarness.Loaded loaded = ReplayHarness.Session.load(trace);
        List<ReplayHarness.Session> sessions = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            sessions.add(ReplayHarness.Session.open(loaded, ReplayHarness.Mode.STRICT, Profiler.NONE));
        }

        List<ReplayHarness.Session> active = new ArrayList<>(sessions);
        while (!active.isEmpty()) {
            for (Iterator<ReplayHarness.Session> it = active.iterator(); it.hasNext(); ) {
                if (!it.next().advanceTick()) {
                    it.remove();
                }
            }
        }

        List<ReplayResult> results = sessions.stream().map(ReplayHarness.Session::result).toList();
        assertFalse(results.get(0).replayed().isEmpty(), "the scripted walk flags, so there are outcomes to compare");
        for (ReplayResult result : results) {
            assertNull(result.failure(), () -> String.valueOf(result.failure()));
            assertTrue(result.faithful(), result::difference);
            assertEquals(results.get(0).replayed(), result.replayed());
        }
    }

    @Test
    void theProfilerSeesChecksWhenStarted() throws Exception {
        Path trace = ScriptedSession.record(root, 200);
        assertNotNull(trace, "the session flagged, so it was kept");
        Profiler profiler = new Profiler();
        profiler.start();

        ReplayHarness.Session session = ReplayHarness.Session.open(ReplayHarness.Session.load(trace),
                ReplayHarness.Mode.STRICT, profiler);
        boolean more = true;
        while (more) {
            more = session.advanceTick();
        }

        PerformanceProfile profile = profiler.snapshot();
        assertNotNull(profile);
        assertFalse(profile.checks().isEmpty(), "the checks of the replayed player were timed");
    }
}
