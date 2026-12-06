package me.raph.anticheat.profile;

import me.raph.anticheat.network.PacketInput;
import me.raph.anticheat.server.Answer;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.server.Step;
import me.raph.anticheat.server.TraceSink;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * A TraceSink that times every call of the sink it wraps as the RECORD section of a Profiler.
 */
public final class TimedSink implements TraceSink {

    private final TraceSink delegate;
    private final Profiler profiler;

    /**
     * Wraps {@code delegate}, timing its calls with {@code profiler}.
     */
    public TimedSink(TraceSink delegate, Profiler profiler) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.profiler = Objects.requireNonNull(profiler, "profiler");
    }

    /**
     * The sink this one wraps.
     */
    public TraceSink delegate() {
        return delegate;
    }

    @Override
    public void step(Step step, long millis, long nanos, int tick) {
        long begin = profiler.begin();
        delegate.step(step, millis, nanos, tick);
        profiler.end(Profiler.RECORD, begin);
    }

    @Override
    public void input(PacketInput input, long nanos) {
        long begin = profiler.begin();
        delegate.input(input, nanos);
        profiler.end(Profiler.RECORD, begin);
    }

    @Override
    public <T> void answer(Answer<T> question, @Nullable String argument, @Nullable T value) {
        long begin = profiler.begin();
        delegate.answer(question, argument, value);
        profiler.end(Profiler.RECORD, begin);
    }

    @Override
    public void event(ServerEvent event) {
        long begin = profiler.begin();
        delegate.event(event);
        profiler.end(Profiler.RECORD, begin);
    }

    @Override
    public void outcome(Outcome outcome) {
        long begin = profiler.begin();
        delegate.outcome(outcome);
        profiler.end(Profiler.RECORD, begin);
    }

    @Override
    public boolean wantsNearMisses() {
        return delegate.wantsNearMisses();
    }

    @Override
    public void end(String reason) {
        long begin = profiler.begin();
        delegate.end(reason);
        profiler.end(Profiler.RECORD, begin);
    }
}
