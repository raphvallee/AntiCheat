package me.raph.anticheat.replay;

import me.raph.anticheat.capture.TraceCodec;
import me.raph.anticheat.capture.TraceEntry;
import me.raph.anticheat.server.Answer;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.Probes;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.server.ServerView;
import me.raph.anticheat.server.Step;
import me.raph.anticheat.server.TraceSink;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The {@link ServerView} of a replay: the clock of the current recorded step, and every answer served back from the
 * trace instead of asking Bukkit (the live supplier never runs).
 *
 * <p>Live, things happen while the server computes an answer: a setback teleport fires a Bukkit event that exempts
 * the player, a flag is reported. Those were recorded before the answer, so they are applied (events) or collected
 * (outcomes) here, in the same order, before the answer is returned.
 *
 * <p>{@linkplain ReplayHarness.Mode#STRICT Strict}: the pipeline must ask exactly what was recorded, in order, or the
 * replay fails. {@linkplain ReplayHarness.Mode#LENIENT Lenient}, for traces recorded by another build: an answer is
 * looked for among the answers recorded for the same input, and a question with none gets the last answer to it,
 * or a neutral value; each such case is counted.
 *
 * <p>The warm-up of a window that starts at a keyframe is always lenient, and not counted: the data built by the
 * keyframe is not the live one yet (a fresh movement tracker resyncs on the first move instead of checking it), so it
 * does not ask exactly what the live data asked.
 */
final class ReplayServerView implements ServerView {

    private final TraceCursor cursor;
    private final TraceSink sink;
    private final boolean lenient;
    private boolean warmup;
    private final Map<String, Object> lastAnswers = new HashMap<>();
    private Consumer<ServerEvent> events = event -> {
        throw new ReplayFailure(ReplayFailure.Kind.DESYNC, "an event came before the player's data existed");
    };
    private Consumer<Outcome> recorded = outcome -> {
    };
    private long millis;
    private long nanos;
    private int tick;
    private @Nullable ReplayFailure failure;
    private int reordered;
    private int filled;

    ReplayServerView(TraceCursor cursor, TraceSink sink, boolean lenient) {
        this.cursor = cursor;
        this.sink = sink;
        this.lenient = lenient;
    }

    /**
     * Where recorded events go (applied to the player's data) and where recorded outcomes go (the expected ones).
     */
    void route(Consumer<ServerEvent> events, Consumer<Outcome> recorded) {
        this.events = events;
        this.recorded = recorded;
    }

    /**
     * Whether the replay is in the warm-up of a window: lenient, and not counted.
     */
    void warmup(boolean warmup) {
        this.warmup = warmup;
    }

    void clock(TraceEntry.StepEntry step) {
        millis = step.millis();
        nanos = step.nanos();
        tick = step.tick();
    }

    @Override
    public long millis() {
        return millis;
    }

    @Override
    public long nanos() {
        return nanos;
    }

    @Override
    public int tick() {
        return tick;
    }

    /**
     * The clock comes from the recorded step, set by the harness.
     */
    @Override
    public void step(Step step) {
    }

    @Override
    public <T> T answer(Answer<T> question, @Nullable String argument, Supplier<T> live) {
        if (failure != null) {
            throw failure;
        }
        while (true) {
            TraceEntry entry = cursor.peek();
            switch (entry) {
                case TraceEntry.EventEntry event -> {
                    cursor.next();
                    events.accept(event.event());
                }
                case TraceEntry.OutcomeEntry outcome -> {
                    cursor.next();
                    recorded.accept(outcome.outcome());
                }
                case TraceEntry.Note ignored -> cursor.next();
                case TraceEntry.AnswerEntry answer when matches(answer, question, argument) -> {
                    cursor.next();
                    return served(question, argument, answer);
                }
                case null, default -> {
                    if (!lenient && !warmup) {
                        throw fail(ReplayFailure.Kind.DESYNC, "the replay asked " + describe(question, argument)
                                + ", the trace has " + describeEntry(entry) + " next (entry " + cursor.index() + ")");
                    }
                    return approximate(question, argument);
                }
            }
        }
    }

    private static boolean matches(TraceEntry.AnswerEntry answer, Answer<?> question, @Nullable String argument) {
        return answer.question() == question && Objects.equals(answer.argument(), argument);
    }

    private <T> T served(Answer<T> question, @Nullable String argument, TraceEntry.AnswerEntry answer) {
        if (answer.value() instanceof TraceCodec.Unreplayable unreplayable) {
            throw fail(ReplayFailure.Kind.UNREPLAYABLE, "the pipeline needs " + unreplayable.what()
                    + ", which only a server can give");
        }
        lastAnswers.put(key(question, argument), answer.value());
        return question.type().cast(answer.value());
    }

    /**
     * Lenient: the answer recorded a little further for the same input, else the last answer to the question, else
     * a neutral value.
     */
    private <T> T approximate(Answer<T> question, @Nullable String argument) {
        for (int offset = 1; ; offset++) {
            TraceEntry ahead = cursor.peek(offset);
            if (ahead == null || ahead instanceof TraceEntry.InputEntry || ahead instanceof TraceEntry.StepEntry
                    || ahead instanceof TraceEntry.End) {
                break;
            }
            if (ahead instanceof TraceEntry.AnswerEntry answer && matches(answer, question, argument)) {
                cursor.take(offset);
                if (!warmup) {
                    reordered++;
                }
                return served(question, argument, answer);
            }
        }
        String key = key(question, argument);
        if (!warmup) {
            filled++;
        }
        if (lastAnswers.containsKey(key)) {
            return question.type().cast(lastAnswers.get(key));
        }
        Object neutral = neutral(question);
        if (neutral == null && question.type() == Boolean.class) {
            neutral = false;
        }
        if (neutral == null && question == Answers.JOIN) {
            throw fail(ReplayFailure.Kind.DESYNC, "the trace has no join answer");
        }
        return question.type().cast(neutral);
    }

    private static @Nullable Object neutral(Answer<?> question) {
        if (question == Answers.LIVE) {
            return Probes.LiveState.NONE;
        }
        if (question == Answers.SETBACK) {
            return true;
        }
        if (question == Answers.ATTRIBUTE) {
            return 0.0;
        }
        return null;
    }

    private static String key(Answer<?> question, @Nullable String argument) {
        return question.id() + ":" + argument;
    }

    private static String describe(Answer<?> question, @Nullable String argument) {
        return question.name() + (argument == null ? "" : "(" + argument + ")");
    }

    private static String describeEntry(@Nullable TraceEntry entry) {
        return switch (entry) {
            case null -> "nothing (the trace ended)";
            case TraceEntry.AnswerEntry answer -> "the answer " + describe(answer.question(), answer.argument());
            default -> entry.getClass().getSimpleName();
        };
    }

    /**
     * Keeps the first failure and returns it, to be thrown.
     */
    ReplayFailure fail(ReplayFailure.Kind kind, String message) {
        if (failure == null) {
            failure = new ReplayFailure(kind, message);
        }
        return failure;
    }

    @Nullable ReplayFailure failure() {
        return failure;
    }

    /**
     * Lenient: answers taken further ahead than the next entry.
     */
    int reordered() {
        return reordered;
    }

    /**
     * Lenient: questions the trace had no answer for.
     */
    int filled() {
        return filled;
    }

    @Override
    public TraceSink sink() {
        return sink;
    }
}
