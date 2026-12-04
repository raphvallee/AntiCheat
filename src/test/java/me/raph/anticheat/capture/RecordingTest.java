package me.raph.anticheat.capture;

import me.raph.anticheat.api.AntiCheatApi;
import me.raph.anticheat.network.ClientPacket;
import me.raph.anticheat.replay.OfflinePacketEvents;
import me.raph.anticheat.replay.TraceJson;
import me.raph.anticheat.replay.TraceReport;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.server.Step;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.helpers.NOPLogger;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class RecordingTest {

    private static final long START = 1_700_000_000_000L;
    private static final long TRIM_MS = 30_000L;

    @TempDir
    Path root;

    @BeforeAll
    static void packetEvents() {
        OfflinePacketEvents.install();
    }

    private static TraceHeader header(boolean nearMisses) {
        return new TraceHeader(TraceFormat.VERSION, "test", "test", "26.3", 775, 775, new UUID(1, 2), "Tester",
                "vanilla", TraceHeader.SOURCE_SESSION, List.of(TraceHeader.LABEL_VANILLA), null,
                nearMisses ? "flags-and-near-misses" : "flags", nearMisses, "checks: {}\n", false,
                TraceHeader.DEFAULT_REDACTIONS, START, 0L, null, Map.of(), List.of(), null);
    }

    /**
     * Plays {@code seconds} of one drain and one tick per second, with the given outcomes at their second.
     */
    private static void play(Recording recording, int seconds, Map<Integer, Outcome.Kind> outcomes) {
        recording.step(Step.JOIN, START, 0L, 0);
        recording.answer(Answers.SETBACK, null, true);
        for (int second = 0; second <= seconds; second++) {
            long millis = START + second * 1000L;
            recording.step(Step.DRAIN, millis, second * 1_000_000_000L, second * 20);
            recording.input(new ClientPacket.Flying(second, 64, 0, 0f, 0f, true, false, true, false),
                    second * 1_000_000_000L);
            recording.event(new ServerEvent.Decay(0.5));
            Outcome.Kind kind = outcomes.get(second);
            if (kind != null) {
                recording.outcome(new Outcome(kind, "SpeedA", 2.0, "test", millis));
            }
            recording.step(Step.TICK, millis, second * 1_000_000_000L, second * 20);
        }
    }

    private record Session(Recording recording, TraceStore.FinishResult result) {
    }

    private Session record(TraceStore store, boolean nearMisses, int seconds, Map<Integer, Outcome.Kind> outcomes)
            throws Exception {
        AtomicReference<TraceStore.FinishResult> result = new AtomicReference<>();
        Recording recording = new Recording(store, NOPLogger.NOP_LOGGER, "session-" + UUID.randomUUID(),
                header(nearMisses), nearMisses, TRIM_MS,
                ended -> {
                    try {
                        result.set(store.finish(ended.finish()).get(10, TimeUnit.SECONDS));
                    } catch (Exception e) {
                        throw new AssertionError(e);
                    }
                });
        play(recording, seconds, outcomes);
        recording.end("quit", START + seconds * 1000L);
        return new Session(recording, result.get());
    }

    private static List<TraceEntry> read(Path file) throws IOException {
        List<TraceEntry> entries = new ArrayList<>();
        try (TraceReader reader = TraceReader.open(file)) {
            TraceEntry entry;
            while ((entry = reader.next()) != null) {
                entries.add(entry);
            }
            assertFalse(reader.truncated());
        }
        return entries;
    }

    private String sessionsLog() throws IOException {
        return Files.readString(root.resolve("sessions.log"), StandardCharsets.UTF_8);
    }

    private long files(String folder) throws IOException {
        Path directory = root.resolve(folder);
        if (!Files.isDirectory(directory)) {
            return 0;
        }
        try (Stream<Path> stream = Files.list(directory)) {
            return stream.count();
        }
    }

    @Test
    void aCleanSessionIsDeletedAndLogged() throws Exception {
        TraceStore store = new TraceStore(root, NOPLogger.NOP_LOGGER);
        Session session = record(store, true, 60, Map.of(5, Outcome.Kind.SUPPRESSED));
        store.close(5000L);

        assertNull(session.result().kept());
        assertEquals(0, files("tmp"));
        assertEquals(0, files("inbox"));
        assertTrue(sessionsLog().contains("Tester"));
        assertTrue(sessionsLog().contains("result=clean"));
        assertTrue(sessionsLog().contains("ticks=61"));
    }

    @Test
    void aFlaggedSessionIsKeptAndTrimmedAfterTheLastTrigger() throws Exception {
        TraceStore store = new TraceStore(root, NOPLogger.NOP_LOGGER);
        Session session = record(store, true, 120, Map.of(10, Outcome.Kind.FLAG, 20, Outcome.Kind.SETBACK));
        store.close(5000L);

        Path kept = session.result().kept();
        assertNotNull(kept);
        assertEquals(0, files("tmp"));
        List<TraceEntry> entries = read(kept);

        TraceHeader header = ((TraceEntry.Header) entries.getFirst()).header();
        assertTrue(header.labels().contains(TraceHeader.LABEL_TRIMMED));
        assertTrue(header.labels().contains(TraceHeader.LABEL_VANILLA));
        assertEquals(Map.of("FLAG SpeedA", 1, "SETBACK SpeedA", 1), header.outcomes());
        assertEquals(2, header.triggerCount());
        assertEquals(START + 20_000L + TRIM_MS, header.endMillis());
        assertEquals("quit", header.endReason());

        long lastStep = entries.stream().filter(e -> e instanceof TraceEntry.StepEntry)
                               .mapToLong(e -> ((TraceEntry.StepEntry) e).millis()).max().orElseThrow();
        assertEquals(START + 20_000L + TRIM_MS, lastStep, "cut 30 s after the last trigger");
        assertInstanceOf(TraceEntry.End.class, entries.getLast());
        assertTrue(entries.stream().anyMatch(e -> e instanceof TraceEntry.AnswerEntry answer
                && answer.question() == Answers.SETBACK && Boolean.TRUE.equals(answer.value())));
        assertTrue(sessionsLog().contains("result=kept file=" + kept.getFileName()));
    }

    @Test
    void aKeptTraceDumpsAndRendersWithItsTriggers() throws Exception {
        TraceStore store = new TraceStore(root, NOPLogger.NOP_LOGGER);
        Session session = record(store, true, 40, Map.of(12, Outcome.Kind.FLAG));
        store.close(5000L);
        Path kept = session.result().kept();

        try (TraceReader reader = TraceReader.open(kept)) {
            TraceEntry entry;
            while ((entry = reader.next()) != null) {
                assertFalse(TraceJson.entry(entry).isEmpty());
            }
        }
        String page = TraceReport.render(kept);
        assertTrue(page.contains("Triggers (1)"));
        assertTrue(page.contains("FLAG SpeedA"));
        assertTrue(page.contains("Flying"), "the packets before the flag are listed");
        assertTrue(page.contains("<polyline"));
    }

    @Test
    void notesAndLabelsReachTheKeptTraceAndItsPage() throws Exception {
        TraceStore store = new TraceStore(root, NOPLogger.NOP_LOGGER);
        AtomicReference<TraceStore.FinishResult> result = new AtomicReference<>();
        Recording recording = new Recording(store, NOPLogger.NOP_LOGGER, "notes", header(true), true, TRIM_MS,
                ended -> result.set(store.finish(ended.finish()).join()));
        recording.note(AntiCheatApi.NOTE_ZONE, "Parkour", START);
        recording.note(AntiCheatApi.NOTE_STATION, "4-block gap", START);
        recording.note(AntiCheatApi.NOTE_BOOKMARK, "felt legit", START + 500L);
        assertTrue(recording.noteThrottled("Grim/Simulation", 1000L, AntiCheatApi.NOTE_WITNESS, "Grim first",
                START + 600L));
        assertFalse(recording.noteThrottled("Grim/Simulation", 1000L, AntiCheatApi.NOTE_WITNESS, "Grim again",
                START + 900L), "a second note within the interval is dropped");
        assertTrue(recording.label(AntiCheatApi.LABEL_GRIM_FLAGGED));
        play(recording, 5, Map.of(2, Outcome.Kind.FLAG));
        recording.end("quit", START + 5000L);
        assertFalse(recording.note(AntiCheatApi.NOTE_TEXT, "after the end", START + 6000L));
        store.close(5000L);

        Path kept = result.get().kept();
        assertNotNull(kept);
        List<TraceEntry.Note> notes = read(kept).stream().filter(e -> e instanceof TraceEntry.Note)
                                                .map(e -> (TraceEntry.Note) e).toList();
        assertEquals(List.of("Parkour", "4-block gap", "felt legit", "Grim first"),
                notes.stream().map(TraceEntry.Note::text).toList());
        assertTrue(TraceReader.readHeader(kept).labels().contains(AntiCheatApi.LABEL_GRIM_FLAGGED));

        String page = TraceReport.render(kept);
        assertTrue(page.contains("at Parkour &gt; 4-block gap"), "each trigger says where it happened");
        assertTrue(page.contains("Session notes (2)"));
        assertTrue(page.contains("felt legit"));
    }

    @Test
    void notesAloneDoNotKeepARecording() throws Exception {
        TraceStore store = new TraceStore(root, NOPLogger.NOP_LOGGER);
        AtomicReference<TraceStore.FinishResult> result = new AtomicReference<>();
        Recording recording = new Recording(store, NOPLogger.NOP_LOGGER, "clean-notes", header(true), true,
                TRIM_MS, ended -> result.set(store.finish(ended.finish()).join()));
        recording.note(AntiCheatApi.NOTE_BOOKMARK, "something felt off", START);
        recording.label(AntiCheatApi.LABEL_GRIM_FLAGGED);
        play(recording, 5, Map.of());
        recording.end("quit", START + 5000L);
        store.close(5000L);

        assertNull(result.get().kept());
    }

    @Test
    void aBotSessionKeptWholeSurvivesWithoutAFlag() throws Exception {
        TraceStore store = new TraceStore(root, NOPLogger.NOP_LOGGER);
        AtomicReference<TraceStore.FinishResult> result = new AtomicReference<>();
        Recording recording = new Recording(store, NOPLogger.NOP_LOGGER, "bot-clean", header(true), true,
                TRIM_MS, ended -> result.set(store.finish(ended.finish()).join()));
        recording.keepWhole();
        play(recording, 5, Map.of());
        recording.end("quit", START + 5000L);
        store.close(5000L);

        assertNotNull(result.get().kept(), "kept for the fidelity replay");
        TraceHeader header = TraceReader.readHeader(result.get().kept());
        assertFalse(header.labels().contains(TraceHeader.LABEL_TRIMMED));
        assertTrue(header.triggers().isEmpty());
    }

    @Test
    void aShortFlaggedSessionIsNotTrimmed() throws Exception {
        TraceStore store = new TraceStore(root, NOPLogger.NOP_LOGGER);
        Session session = record(store, true, 15, Map.of(10, Outcome.Kind.FLAG));
        store.close(5000L);

        TraceHeader header = TraceReader.readHeader(session.result().kept());
        assertFalse(header.labels().contains(TraceHeader.LABEL_TRIMMED));
        assertEquals(START + 15_000L, header.endMillis());
    }

    @Test
    void nearMissesKeepARecordingOnlyWhenConfigured() throws Exception {
        TraceStore store = new TraceStore(root, NOPLogger.NOP_LOGGER);
        Session counted = record(store, true, 10, Map.of(3, Outcome.Kind.NEAR_MISS));
        Session ignored = record(store, false, 10, Map.of(3, Outcome.Kind.NEAR_MISS));
        store.close(5000L);

        assertNotNull(counted.result().kept());
        assertNull(ignored.result().kept());
        assertFalse(ignored.recording().wantsNearMisses());
    }

    @Test
    void nothingIsWrittenAfterTheEnd() throws Exception {
        TraceStore store = new TraceStore(root, NOPLogger.NOP_LOGGER);
        Session session = record(store, true, 5, Map.of(1, Outcome.Kind.FLAG));
        session.recording().outcome(new Outcome(Outcome.Kind.FLAG, "SpeedA", 3.0, "late", START));
        session.recording().end("again");
        store.close(5000L);

        assertEquals(1, session.recording().triggers());
        assertTrue(session.recording().isEnded());
    }

    @Test
    void aCrashedSessionWithATriggerIsRecoveredAtStartup() throws Exception {
        TraceStore crashed = new TraceStore(root, NOPLogger.NOP_LOGGER);
        Recording recording = new Recording(crashed, NOPLogger.NOP_LOGGER, "crashed", header(true), true, TRIM_MS,
                ended -> fail("a crash never ends a recording"));
        play(recording, 100, Map.of(30, Outcome.Kind.FLAG));
        crashed.close(5000L); // The server died: no end entry, the part file stays.
        assertEquals(1, files("tmp"));

        TraceStore restarted = new TraceStore(root, NOPLogger.NOP_LOGGER);
        List<Path> recovered = restarted.recover(TRIM_MS).get(10, TimeUnit.SECONDS);
        restarted.close(5000L);

        assertEquals(1, recovered.size());
        assertEquals(0, files("tmp"));
        TraceHeader header = TraceReader.readHeader(recovered.getFirst());
        assertTrue(header.labels().contains(TraceHeader.LABEL_CRASHED));
        assertTrue(header.labels().contains(TraceHeader.LABEL_TRIMMED));
        assertEquals("crash", header.endReason());
        assertEquals(Map.of("FLAG SpeedA", 1), header.outcomes());
        assertEquals(START + 60_000L, header.endMillis());
    }

    @Test
    void aCutOffPartFileIsReadUpToItsLastCompleteEntry() throws Exception {
        TraceStore crashed = new TraceStore(root, NOPLogger.NOP_LOGGER);
        Recording recording = new Recording(crashed, NOPLogger.NOP_LOGGER, "cut", header(true), true, TRIM_MS,
                ended -> fail("a crash never ends a recording"));
        play(recording, 200, Map.of(2, Outcome.Kind.FLAG));
        crashed.close(5000L);
        Path part = root.resolve("tmp").resolve("cut" + TraceFormat.PART_EXTENSION);
        byte[] bytes = Files.readAllBytes(part);
        try (OutputStream out = Files.newOutputStream(part)) {
            out.write(bytes, 0, bytes.length * 2 / 3);
        }

        int entries = 0;
        try (TraceReader reader = TraceReader.open(part)) {
            while (reader.nextRaw() != null) {
                entries++;
            }
            assertTrue(reader.truncated());
        }
        assertTrue(entries > 10);

        TraceStore restarted = new TraceStore(root, NOPLogger.NOP_LOGGER);
        List<Path> recovered = restarted.recover(TRIM_MS).get(10, TimeUnit.SECONDS);
        restarted.close(5000L);
        assertEquals(1, recovered.size());
        assertFalse(read(recovered.getFirst()).isEmpty());
    }

    @Test
    void aCrashedCleanSessionIsDeleted() throws Exception {
        TraceStore crashed = new TraceStore(root, NOPLogger.NOP_LOGGER);
        Recording recording = new Recording(crashed, NOPLogger.NOP_LOGGER, "clean", header(true), true, TRIM_MS,
                ended -> fail("a crash never ends a recording"));
        play(recording, 30, Map.of());
        crashed.close(5000L);

        TraceStore restarted = new TraceStore(root, NOPLogger.NOP_LOGGER);
        assertTrue(restarted.recover(TRIM_MS).get(10, TimeUnit.SECONDS).isEmpty());
        restarted.close(5000L);
        assertEquals(0, files("tmp"));
        assertTrue(sessionsLog().contains("end=crash result=clean"));
    }

    @Test
    void typedTextIsRedactedButKeepsItsLength() {
        assertEquals(new ClientPacket.Command("login *******"),
                Redaction.apply(new ClientPacket.Command("login hunter2")));
        assertEquals(new ClientPacket.Command("spawn"), Redaction.apply(new ClientPacket.Command("spawn")));
        assertEquals(new ClientPacket.Chat("*****"), Redaction.apply(new ClientPacket.Chat("hello")));
        assertEquals(new ClientPacket.TabComplete(3, "/register ***"),
                Redaction.apply(new ClientPacket.TabComplete(3, "/register abc")));
        assertEquals(new ClientPacket.NameItem("***"), Redaction.apply(new ClientPacket.NameItem("Bob")));
        ClientPacket.Pong pong = new ClientPacket.Pong(1);
        assertSame(pong, Redaction.apply(pong));
    }

    @Test
    void storageCapsDeleteTheOldestTraces() throws Exception {
        Path inbox = Files.createDirectories(root.resolve("inbox"));
        for (int i = 0; i < 3; i++) {
            Path file = inbox.resolve("t" + i + TraceFormat.EXTENSION);
            Files.write(file, new byte[700 * 1024]);
            Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(
                    System.currentTimeMillis() - (3 - i) * 60_000L));
        }
        TraceStore store = new TraceStore(root, NOPLogger.NOP_LOGGER);
        store.enforceCaps(1, 0);
        store.close(5000L);
        assertFalse(Files.exists(inbox.resolve("t0" + TraceFormat.EXTENSION)));
        assertFalse(Files.exists(inbox.resolve("t1" + TraceFormat.EXTENSION)));
        assertTrue(Files.exists(inbox.resolve("t2" + TraceFormat.EXTENSION)));
    }
}
