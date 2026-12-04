package me.raph.anticheat.replay;

import me.raph.anticheat.capture.TraceHeader;
import me.raph.anticheat.capture.TraceReader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opentest4j.AssertionFailedError;
import org.opentest4j.TestAbortedException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The corpus rules of {@link VanillaCorpusTest}, on a trace that flags, and pseudonymisation.
 */
class CorpusTest {

    @TempDir
    static Path root;

    static Path flagging;

    @BeforeAll
    static void record() throws Exception {
        OfflinePacketEvents.install();
        flagging = ScriptedSession.record(root.resolve("recorded"), 200);
    }

    private static Corpus.Entry place(String label, Corpus.Expectation expectation) throws Exception {
        Path directory = Files.createDirectories(root.resolve("corpus-" + System.nanoTime()).resolve(label));
        Path trace = directory.resolve("trace.actrace");
        Files.copy(flagging, trace);
        if (expectation.quarantine() != null) {
            Corpus.writeExpectation(trace, expectation);
        }
        List<Corpus.Entry> entries = Corpus.list(directory.getParent());
        assertEquals(1, entries.size());
        return entries.getFirst();
    }

    @Test
    void legitPlayThatFlagsFails() throws Exception {
        Corpus.Entry entry = place(TraceHeader.LABEL_VANILLA, Corpus.Expectation.NONE);
        AssertionFailedError error = assertThrows(AssertionFailedError.class,
                () -> VanillaCorpusTest.check(entry, LocalDate.now()));
        assertTrue(error.getMessage().contains("triggers on legit play"), error::getMessage);
    }

    @Test
    void aQuarantinedFalsePositiveIsSkippedUntilItsDate() throws Exception {
        Corpus.Entry entry = place(TraceHeader.LABEL_VANILLA, new Corpus.Expectation(
                new Corpus.Quarantine("https://example.invalid/issues/1", "2030-01-01", "test")));
        assertEquals("2030-01-01", entry.expectation().quarantine().until());

        assertThrows(TestAbortedException.class, () -> VanillaCorpusTest.check(entry, LocalDate.of(2029, 6, 1)));
        AssertionFailedError expired = assertThrows(AssertionFailedError.class,
                () -> VanillaCorpusTest.check(entry, LocalDate.of(2030, 1, 2)));
        assertTrue(expired.getMessage().contains("quarantine expired"), expired::getMessage);
    }

    @Test
    void aCanaryMustFlag() throws Exception {
        VanillaCorpusTest.check(place(Corpus.CANARY, Corpus.Expectation.NONE), LocalDate.now());
    }

    @Test
    void anUnknownLabelFails() throws Exception {
        Corpus.Entry entry = place("suspect", Corpus.Expectation.NONE);
        assertThrows(AssertionFailedError.class, () -> VanillaCorpusTest.check(entry, LocalDate.now()));
    }

    @Test
    void pseudonymisingKeepsTheReplayAndDropsTheIdentity() throws Exception {
        Path copy = root.resolve("pseudonymised.actrace");
        new Pseudonymizer("salt").rewrite(flagging, copy);

        TraceHeader original = TraceReader.readHeader(flagging);
        TraceHeader header = TraceReader.readHeader(copy);
        assertNotEquals(original.player(), header.player());
        assertTrue(header.playerName().startsWith("player-"));
        assertTrue(header.labels().contains("pseudonymised"));

        ReplayResult result = ReplayHarness.replay(copy);
        assertTrue(result.faithful(), result::difference);
        assertEquals(ReplayHarness.replay(flagging).replayedSignatures(), result.replayedSignatures());
    }
}
