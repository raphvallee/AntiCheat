package me.raph.anticheat.capture;

import me.raph.anticheat.server.Outcome;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What a recording holds so far: outcome counts, triggers, time span. Filled live by a {@link Recording}, or by
 * scanning a file after a crash. Not thread safe.
 */
final class TraceStats {

    private final Map<String, Integer> outcomes = new TreeMap<>();
    private final List<TraceHeader.Trigger> triggers = new ArrayList<>();
    private final boolean nearMissesTrigger;
    private int triggerCount;
    private long lastTriggerMillis;
    private long lastStepMillis;
    private long inputs;
    private long ticks;

    /**
     * @param nearMissesTrigger whether near misses make the recording worth keeping
     */
    TraceStats(boolean nearMissesTrigger) {
        this.nearMissesTrigger = nearMissesTrigger;
    }

    void outcome(Outcome outcome) {
        outcomes.merge(outcome.summaryKey(), 1, Integer::sum);
        if (isTrigger(outcome)) {
            triggerCount++;
            lastTriggerMillis = Math.max(lastTriggerMillis, outcome.millis());
            if (triggers.size() < TraceHeader.MAX_TRIGGERS) {
                triggers.add(TraceHeader.Trigger.of(outcome));
            }
        }
    }

    boolean isTrigger(Outcome outcome) {
        return outcome.kind().isTrigger() && (nearMissesTrigger || outcome.kind() != Outcome.Kind.NEAR_MISS);
    }

    void step(long millis, boolean tick) {
        lastStepMillis = Math.max(lastStepMillis, millis);
        if (tick) {
            ticks++;
        }
    }

    void input() {
        inputs++;
    }

    Map<String, Integer> outcomes() {
        return outcomes;
    }

    List<TraceHeader.Trigger> triggers() {
        return triggers;
    }

    int triggerCount() {
        return triggerCount;
    }

    long lastTriggerMillis() {
        return lastTriggerMillis;
    }

    long lastStepMillis() {
        return lastStepMillis;
    }

    long inputs() {
        return inputs;
    }

    long ticks() {
        return ticks;
    }

    /**
     * Where a kept recording is cut: {@code trimAfterMillis} after the last trigger.
     */
    long cutoff(long trimAfterMillis) {
        return trimAfterMillis <= 0L ? Long.MAX_VALUE : lastTriggerMillis + trimAfterMillis;
    }
}
