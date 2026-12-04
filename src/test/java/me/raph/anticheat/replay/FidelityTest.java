package me.raph.anticheat.replay;

import me.raph.anticheat.capture.TraceEntry;
import me.raph.anticheat.capture.TraceFormat;
import me.raph.anticheat.capture.TraceReader;
import me.raph.anticheat.capture.TraceWriter;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.Probes;
import me.raph.anticheat.server.Step;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The fidelity rule (plan 3.2): a trace replayed with the build that recorded it gives the exact live outcome.
 */
class FidelityTest {

    @TempDir
    Path root;

    @BeforeAll
    static void packetEvents() {
        OfflinePacketEvents.install();
    }

    @Test
    void aRecordedSessionReplaysWithTheExactLiveOutcome() throws Exception {
        Path trace = ScriptedSession.record(root, 200);
        assertNotNull(trace, "the session flagged, so it was kept");

        ReplayResult result = ReplayHarness.replay(trace);

        assertNull(result.failure(), () -> String.valueOf(result.failure()));
        assertTrue(result.faithful(), result::difference);
        assertEquals(200, result.ticks());
        assertTrue(result.inputs() > 600);
        assertFalse(result.cutOff());
        assertTrue(result.recorded().stream().anyMatch(o -> o.kind() == Outcome.Kind.FLAG),
                () -> "the script makes checks flag: " + result.recordedSignatures());
        assertEquals(result.recordedSignatures(), result.replayedSignatures());
    }

    @Test
    void aLenientReplayOfTheSameBuildIsExact() throws Exception {
        Path trace = ScriptedSession.record(root, 120);

        ReplayResult result = ReplayHarness.replay(trace, ReplayHarness.Mode.LENIENT);

        assertTrue(result.faithful(), result::difference);
        assertTrue(result.approximations().none(), () -> result.approximations().toString());
    }

    @Test
    void aLenientReplayFillsAnswersAnOlderBuildNeverRecorded() throws Exception {
        Path trace = ScriptedSession.record(root, 120);
        Path older = root.resolve("older.actrace");
        int dropped = 0;
        // As if the recording build never asked the live state at each tick.
        try (TraceReader reader = TraceReader.open(trace); TraceWriter writer = TraceWriter.create(older)) {
            TraceReader.RawEntry raw;
            while ((raw = reader.nextRaw()) != null) {
                if (raw.tag() == TraceFormat.ANSWER && TraceEntry.decode(raw.tag(), raw.payload())
                        instanceof TraceEntry.AnswerEntry answer && answer.question() == Answers.LIVE) {
                    dropped++;
                    continue;
                }
                writer.write(raw.tag(), raw.payload());
            }
        }

        ReplayResult strict = ReplayHarness.replay(older);
        ReplayResult lenient = ReplayHarness.replay(older, ReplayHarness.Mode.LENIENT);

        assertNotNull(strict.failure());
        assertEquals(ReplayFailure.Kind.DESYNC, strict.failure().kind());
        assertNull(lenient.failure(), () -> String.valueOf(lenient.failure()));
        assertEquals(dropped, lenient.approximations().filled());
        assertEquals(120, lenient.ticks());
    }

    @Test
    void aTraceThatAnswersSomethingElseIsADesync() throws Exception {
        Path trace = root.resolve("desync.actrace");
        try (TraceWriter writer = TraceWriter.create(trace)) {
            writer.write(new TraceEntry.Header(ScriptedSession.header()));
            writer.write(new TraceEntry.StepEntry(Step.JOIN, ScriptedSession.START, 0L, 0));
            // The data asks the join state first, not the live state.
            writer.write(new TraceEntry.AnswerEntry(Answers.LIVE, null, Probes.LiveState.NONE));
        }

        ReplayResult result = ReplayHarness.replay(trace);

        assertNotNull(result.failure());
        assertEquals(ReplayFailure.Kind.DESYNC, result.failure().kind());
        assertTrue(result.failure().getMessage().contains("asked join"), result.failure()::getMessage);
        assertFalse(result.faithful());
    }

    @Test
    void aTraceCutAfterTheJoinStopsCleanly() throws Exception {
        Path trace = root.resolve("short.actrace");
        try (TraceWriter writer = TraceWriter.create(trace)) {
            writer.write(new TraceEntry.Header(ScriptedSession.header()));
            writer.write(new TraceEntry.StepEntry(Step.JOIN, ScriptedSession.START, 0L, 0));
        }

        ReplayResult result = ReplayHarness.replay(trace);

        assertNotNull(result.failure(), "the join answer is missing");
        assertEquals(ReplayFailure.Kind.DESYNC, result.failure().kind());
    }
}
