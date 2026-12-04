package me.raph.anticheat.replay;

import me.raph.anticheat.server.Outcome;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Replays every promoted trace with the current build (plan 3.3):
 * <ul>
 *   <li>legit play (every label but {@code canary}) must replay with no flag, setback, check failure or near miss;
 *       a quarantined trace (a known false positive not fixed yet) is skipped until its date, and must have its
 *       quarantine lifted once it replays clean;</li>
 *   <li>a canary must flag, so a replay that silently stopped seeing flags fails the build.</li>
 * </ul>
 * Traces are replayed leniently: they were recorded by older builds.
 */
class VanillaCorpusTest {

    @TestFactory
    List<DynamicTest> corpus() throws IOException {
        List<Corpus.Entry> entries = Corpus.list(Corpus.SOURCE);
        List<DynamicTest> tests = new ArrayList<>();
        if (entries.isEmpty()) {
            tests.add(DynamicTest.dynamicTest("corpus is empty", () -> {
            }));
        }
        LocalDate today = LocalDate.now();
        for (Corpus.Entry entry : entries) {
            tests.add(DynamicTest.dynamicTest(entry.name(), entry.trace().toUri(), () -> check(entry, today)));
        }
        return tests;
    }

    static void check(Corpus.Entry entry, LocalDate today) throws IOException {
        assertTrue(Corpus.LABELS.contains(entry.label()), "unknown corpus label '" + entry.label()
                + "', expected one of " + Corpus.LABELS);
        ReplayResult result = ReplayHarness.replay(entry.trace(), ReplayHarness.Mode.LENIENT);
        assertNull(result.failure(), () -> "the replay stopped: " + result.failure());
        String context = " (replayed " + result.inputs() + " inputs, " + result.approximations() + ")";
        if (entry.canary()) {
            assertFalse(result.flags().isEmpty(), "the canary did not flag" + context);
            return;
        }
        List<Outcome> triggers = result.triggers();
        Corpus.Quarantine quarantine = entry.expectation().quarantine();
        if (triggers.isEmpty()) {
            assertNull(quarantine, "this trace replays clean now: lift its quarantine (" + (quarantine == null ? ""
                    : quarantine.issue()) + ") by deleting its .expect.json");
            return;
        }
        String found = triggers.stream().map(Outcome::signature).distinct().limit(10)
                               .collect(Collectors.joining(", "));
        if (quarantine != null) {
            assertFalse(quarantine.expired(today), "quarantine expired on " + quarantine.until() + " ("
                    + quarantine.issue() + "): still " + found);
            Assumptions.abort("quarantined until " + quarantine.until() + " (" + quarantine.issue() + "): " + found);
        }
        fail(triggers.size() + " triggers on legit play: " + found + context);
    }
}
