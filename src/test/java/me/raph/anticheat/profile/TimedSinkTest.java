package me.raph.anticheat.profile;

import me.raph.anticheat.api.PerformanceProfile;
import me.raph.anticheat.network.PacketInput;
import me.raph.anticheat.network.ServerPacket;
import me.raph.anticheat.server.Answer;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.BukkitServerView;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.server.Step;
import me.raph.anticheat.server.TraceSink;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimedSinkTest {

    @Test
    void timesEveryCallAndPassesItOnToTheDelegate() {
        Profiler profiler = new Profiler();
        profiler.start();
        CollectingSink delegate = new CollectingSink();
        TimedSink sink = new TimedSink(delegate, profiler);
        ServerPacket.Transaction input = new ServerPacket.Transaction(5);
        ServerEvent event = new ServerEvent.Decay(0.5);
        Outcome outcome = new Outcome(Outcome.Kind.KICK, "", 0.0, "transaction timeout", 42L);

        sink.step(Step.TICK, 1_000L, 2_000L, 7);
        sink.input(input, 3_000L);
        sink.answer(Answers.USABLE_ITEM, "MAIN_HAND", true);
        sink.event(event);
        sink.outcome(outcome);
        sink.end("stopped");

        assertEquals(List.of(
                List.of(Step.TICK, 1_000L, 2_000L, 7),
                List.of(input, 3_000L),
                Arrays.asList(Answers.USABLE_ITEM, "MAIN_HAND", true),
                event,
                outcome,
                "stopped"), delegate.received);
        PerformanceProfile profile = profiler.snapshot();
        assertNotNull(profile);
        assertEquals(6L, profile.sections().get(Profiler.RECORD).calls());
    }

    @Test
    void wantsNearMissesComesFromTheDelegateAndIsNotTimed() {
        Profiler profiler = new Profiler();
        profiler.start();
        CollectingSink delegate = new CollectingSink();
        TimedSink sink = new TimedSink(delegate, profiler);

        delegate.nearMisses = true;
        assertTrue(sink.wantsNearMisses());
        delegate.nearMisses = false;
        assertFalse(sink.wantsNearMisses());
        assertSame(delegate, sink.delegate());

        PerformanceProfile profile = profiler.snapshot();
        assertNotNull(profile);
        assertNull(profile.sections().get(Profiler.RECORD));
    }

    @Test
    void passesCallsOnWithoutMeasuringWhenTheProfilerNeverStarted() {
        Profiler profiler = new Profiler();
        CollectingSink delegate = new CollectingSink();
        TimedSink sink = new TimedSink(delegate, profiler);

        sink.step(Step.DRAIN, 1L, 2L, 3);
        sink.end("quit");

        assertNull(profiler.snapshot());
        assertEquals(List.of(List.of(Step.DRAIN, 1L, 2L, 3), "quit"), delegate.received);
    }

    @Test
    void theViewTimesItsReadsAndItsSinkAsRecord() {
        Profiler profiler = new Profiler();
        profiler.start();
        BukkitServerView view = new BukkitServerView();
        view.setProfiler(profiler);
        CollectingSink delegate = new CollectingSink();
        view.setSink(delegate);

        assertTrue(view.answer(Answers.USABLE_ITEM, "MAIN_HAND", () -> true));
        view.step(Step.TICK);

        PerformanceProfile profile = profiler.snapshot();
        assertNotNull(profile);
        assertEquals(1L, profile.sections().get(Profiler.SERVER_READS).calls());
        assertEquals(2L, profile.sections().get(Profiler.RECORD).calls());
        assertEquals(2, delegate.received.size());
    }

    @Test
    void theViewWrapsItsSinkOnceAndRecognisesTheSinkItWasGiven() {
        BukkitServerView view = new BukkitServerView();
        view.setProfiler(new Profiler());
        CollectingSink delegate = new CollectingSink();
        view.setSink(delegate);
        TraceSink stored = view.sink();
        assertTrue(stored instanceof TimedSink);
        assertTrue(view.isSink(delegate));
        assertFalse(view.isSink(new CollectingSink()));

        view.setSink(stored);
        assertSame(stored, view.sink());
        view.setSink(null);
        assertNull(view.sink());
        assertFalse(view.isSink(delegate));
    }

    /**
     * Keeps every call with its arguments, in order.
     */
    private static final class CollectingSink implements TraceSink {

        private final List<Object> received = new ArrayList<>();
        private boolean nearMisses = true;

        @Override
        public void step(Step step, long millis, long nanos, int tick) {
            received.add(List.of(step, millis, nanos, tick));
        }

        @Override
        public void input(PacketInput input, long nanos) {
            received.add(List.of(input, nanos));
        }

        @Override
        public <T> void answer(Answer<T> question, @Nullable String argument, @Nullable T value) {
            received.add(Arrays.asList(question, argument, value));
        }

        @Override
        public void event(ServerEvent event) {
            received.add(event);
        }

        @Override
        public void outcome(Outcome outcome) {
            received.add(outcome);
        }

        @Override
        public boolean wantsNearMisses() {
            return nearMisses;
        }

        @Override
        public void end(String reason) {
            received.add(reason);
        }
    }
}
