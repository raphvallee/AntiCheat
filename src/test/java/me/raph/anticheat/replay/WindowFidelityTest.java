package me.raph.anticheat.replay;

import me.raph.anticheat.capture.Keyframes;
import me.raph.anticheat.capture.RollingBuffer;
import me.raph.anticheat.capture.TraceFormat;
import me.raph.anticheat.capture.TraceHeader;
import me.raph.anticheat.capture.TraceStore;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.ServerEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.helpers.NOPLogger;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The fidelity rule for windows (plan 2.4): a window saved from a rolling buffer starts at a keyframe, mid-session,
 * and replays with the live outcome once its warm-up is over.
 */
class WindowFidelityTest {

    private static final int TICKS = 600;
    private static final long KEYFRAME_MILLIS = 3_000L;

    @TempDir
    Path root;

    @BeforeAll
    static void packetEvents() {
        OfflinePacketEvents.install();
    }

    /**
     * Plays the scripted session into a rolling buffer that keeps everything, a keyframe every 3 seconds.
     */
    private static RollingBuffer buffered() throws Exception {
        return buffered(60_000L, 64L * 1024 * 1024);
    }

    private static RollingBuffer buffered(long keepMillis, long maxBytes) throws Exception {
        AtomicReference<ScriptedSession.Rig> rig = new AtomicReference<>();
        RollingBuffer buffer = new RollingBuffer(new UUID(3, 4), "Scripted", true, keepMillis, KEYFRAME_MILLIS,
                maxBytes, new RollingBuffer.KeyframeSource() {
            @Override
            public byte[] keyframe() throws IOException {
                ScriptedSession.Rig live = rig.get();
                return new Keyframes(live.manager, live.dispatcher).build(live.data);
            }

            @Override
            public List<ServerEvent> resync() {
                return rig.get().data.vlResync();
            }
        }, () -> ScriptedSession.CONFIG, NOPLogger.NOP_LOGGER, ended -> {
        });
        rig.set(ScriptedSession.join(buffer));
        ScriptedSession.play(rig.get(), TICKS);
        return buffer;
    }

    private Path save(RollingBuffer.Snapshot snapshot, long flagMillis) throws Exception {
        TraceHeader.Window window = new TraceHeader.Window(snapshot.startMillis(), snapshot.warmupMillis(),
                TraceHeader.Window.VOUCH, "staff", "test window", flagMillis, null);
        TraceHeader header = new TraceHeader(TraceFormat.VERSION, "test", "test", "26.3", 775, 775,
                new UUID(3, 4), "Scripted", "vanilla", TraceHeader.SOURCE_WATCH,
                List.of(TraceHeader.LABEL_BOT, TraceHeader.LABEL_VOUCHED), null, "flags-and-near-misses", true,
                snapshot.config(), false, TraceHeader.DEFAULT_REDACTIONS, snapshot.startMillis(),
                snapshot.endMillis(), window.reason(), Map.of(), List.of(), window);
        TraceStore store = new TraceStore(root, NOPLogger.NOP_LOGGER);
        try {
            return store.saveWindow("window-" + snapshot.startMillis(), header, snapshot.blobs())
                        .get(10, TimeUnit.SECONDS);
        } finally {
            store.close(5000L);
        }
    }

    @Test
    void aWindowFromAKeyframeReplaysWithTheLiveOutcomeAfterItsWarmup() throws Exception {
        RollingBuffer buffer = buffered();
        long from = ScriptedSession.START + 15_000L;

        RollingBuffer.Snapshot snapshot = buffer.snapshot(from);

        assertNotNull(snapshot);
        assertTrue(snapshot.startMillis() > ScriptedSession.START, "the window starts at a keyframe");
        assertTrue(snapshot.startMillis() + snapshot.warmupMillis() <= from,
                "the warm-up is over where the window was asked to start");
        assertTrue(snapshot.warmupMillis() >= Keyframes.WARMUP_MS);
        assertEquals(ScriptedSession.START + TICKS * 50L, snapshot.endMillis());

        ReplayResult result = ReplayHarness.replay(save(snapshot, ScriptedSession.START + 20_000L));

        assertNull(result.failure(), () -> String.valueOf(result.failure()));
        assertTrue(result.faithful(), result::difference);
        long warmupEnd = snapshot.startMillis() + snapshot.warmupMillis();
        assertTrue(result.recorded().stream().anyMatch(o -> o.kind() == Outcome.Kind.FLAG
                        && o.millis() >= warmupEnd),
                () -> "the second burst flags after the warm-up: " + result.recordedSignatures());
        assertFalse(result.recordedSignatures().isEmpty());
    }

    @Test
    void aWindowThatReachesTheJoinHasNoWarmup() throws Exception {
        RollingBuffer buffer = buffered();

        RollingBuffer.Snapshot snapshot = buffer.snapshot(ScriptedSession.START + 1_000L);

        assertNotNull(snapshot);
        assertEquals(ScriptedSession.START, snapshot.startMillis());
        assertEquals(0L, snapshot.warmupMillis());

        ReplayResult result = ReplayHarness.replay(save(snapshot, ScriptedSession.START + 5_000L));

        assertNull(result.failure(), () -> String.valueOf(result.failure()));
        assertTrue(result.faithful(), result::difference);
        assertEquals(TICKS, result.ticks());
        assertTrue(result.recorded().stream().anyMatch(o -> o.kind() == Outcome.Kind.FLAG
                && o.millis() < ScriptedSession.START + 10_000L), "the first burst counts");
    }

    @Test
    void everyKeyframeOfTheSessionReplaysFaithfully() throws Exception {
        RollingBuffer buffer = buffered();

        for (long from = ScriptedSession.START + 8_000L; from < ScriptedSession.START + TICKS * 50L;
             from += KEYFRAME_MILLIS) {
            RollingBuffer.Snapshot snapshot = buffer.snapshot(from);
            assertNotNull(snapshot);
            ReplayResult result = ReplayHarness.replay(save(snapshot, from));
            long start = snapshot.startMillis() - ScriptedSession.START;
            assertNull(result.failure(), () -> "keyframe at " + start + " ms: " + result.failure());
            assertTrue(result.faithful(), () -> "keyframe at " + start + " ms: " + result.difference());
        }
    }

    @Test
    void aWindowStillInItsWarmupComparesNothing() throws Exception {
        RollingBuffer buffer = buffered();

        // The newest keyframe: the session ended before its resync, so the whole window is warm-up.
        RollingBuffer.Snapshot last = buffer.snapshot(Long.MAX_VALUE);

        assertNotNull(last);
        assertTrue(last.startMillis() > ScriptedSession.START);
        assertTrue(last.startMillis() + last.warmupMillis() > last.endMillis());
        ReplayResult result = ReplayHarness.replay(save(last, last.endMillis()));
        assertNull(result.failure(), () -> String.valueOf(result.failure()));
        assertTrue(result.faithful(), result::difference);
        assertTrue(result.recordedSignatures().isEmpty());
        assertTrue(result.triggers().isEmpty());
    }

    @Test
    void theBufferKeepsWhatAWindowOfTheKeptDurationNeedsAndNoMore() throws Exception {
        RollingBuffer buffer = buffered(10_000L, 64L * 1024 * 1024);
        long end = ScriptedSession.START + TICKS * 50L;

        RollingBuffer.Snapshot snapshot = buffer.snapshot(end - 10_000L);

        assertNotNull(snapshot);
        assertTrue(snapshot.startMillis() + snapshot.warmupMillis() <= end - 10_000L,
                "a window of the kept duration starts after a warm-up");
        assertTrue(buffer.oldestMillis() >= end - 10_000L - Keyframes.WARMUP_MS - 2 * KEYFRAME_MILLIS,
                () -> "older segments are gone, the oldest starts at " + (buffer.oldestMillis() - end));
        assertTrue(buffer.outcomes().stream().allMatch(o -> o.millis() >= buffer.oldestMillis()));
        ReplayResult result = ReplayHarness.replay(save(snapshot, end - 5_000L));
        assertNull(result.failure(), () -> String.valueOf(result.failure()));
        assertTrue(result.faithful(), result::difference);
    }

    @Test
    void theMemoryCapDropsTheOldestSegments() throws Exception {
        RollingBuffer uncapped = buffered();
        long cap = uncapped.bytes() / 3;

        RollingBuffer capped = buffered(60_000L, cap);

        assertTrue(capped.bytes() <= cap, () -> capped.bytes() + " bytes held, the cap is " + cap);
        assertTrue(capped.oldestMillis() > uncapped.oldestMillis());
        RollingBuffer.Snapshot snapshot = capped.snapshot(ScriptedSession.START);
        assertNotNull(snapshot, "what is left still makes a window");
        ReplayResult result = ReplayHarness.replay(save(snapshot, snapshot.endMillis()));
        assertNull(result.failure(), () -> String.valueOf(result.failure()));
        assertTrue(result.faithful(), result::difference);
    }
}
