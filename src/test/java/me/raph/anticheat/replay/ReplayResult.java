package me.raph.anticheat.replay;

import me.raph.anticheat.capture.TraceHeader;
import me.raph.anticheat.server.Outcome;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What a replay produced, next to what was recorded live.
 *
 * @param header         the trace header
 * @param recorded       outcomes recorded live, in order
 * @param replayed       outcomes the replay produced, in order
 * @param failure        why the replay stopped early, {@code null} when it reached the end
 * @param inputs         inputs replayed
 * @param ticks          server ticks replayed
 * @param cutOff         whether the trace ended without its end entry
 * @param approximations what a lenient replay had to adjust, all 0 for a strict one
 */
public record ReplayResult(TraceHeader header, List<Outcome> recorded, List<Outcome> replayed,
                           @Nullable ReplayFailure failure, int inputs, int ticks, boolean cutOff,
                           Approximations approximations) {

    /**
     * What a lenient replay adjusted because this build reads the server differently from the one that recorded.
     *
     * @param reordered answers found a little further than where they were asked
     * @param filled    questions the trace had no answer for: given the last answer to them, or a neutral value
     * @param unused    recorded answers this build never asked
     */
    public record Approximations(int reordered, int filled, int unused) {

        public boolean none() {
            return reordered == 0 && filled == 0 && unused == 0;
        }

        @Override
        public String toString() {
            return none() ? "exact" : reordered + " reordered, " + filled + " filled, " + unused + " unused answers";
        }
    }

    public ReplayResult {
        recorded = List.copyOf(recorded);
        replayed = List.copyOf(replayed);
    }

    /**
     * Whether an outcome takes part in the fidelity comparison. Kicks come from outside the replayed code (timers,
     * the packet limiter): a replay never makes them. A window saved from a rolling buffer starts at a keyframe:
     * what happens in its warm-up does not count, the checks are still rebuilding what they remember.
     */
    boolean compared(Outcome outcome) {
        return outcome.kind() != Outcome.Kind.KICK && outcome.millis() >= header.warmupEndMillis();
    }

    public List<String> recordedSignatures() {
        return recorded.stream().filter(this::compared).map(Outcome::signature).toList();
    }

    public List<String> replayedSignatures() {
        return replayed.stream().filter(this::compared).map(Outcome::signature).toList();
    }

    /**
     * The fidelity rule: the replay reached the end and reproduced every live outcome, in order, with the same VL.
     * Only meaningful with the build that recorded the trace.
     */
    public boolean faithful() {
        return failure == null && recordedSignatures().equals(replayedSignatures());
    }

    /**
     * Triggers the replay produced: flags, setbacks, check failures, and near misses when the trace looked for them.
     */
    public List<Outcome> triggers() {
        return replayed.stream()
                       .filter(outcome -> outcome.kind().isTrigger() && compared(outcome))
                       .filter(outcome -> header.nearMisses() || outcome.kind() != Outcome.Kind.NEAR_MISS)
                       .toList();
    }

    public List<Outcome> flags() {
        return replayed.stream()
                       .filter(outcome -> outcome.kind() == Outcome.Kind.FLAG && compared(outcome))
                       .toList();
    }

    /**
     * Count per check of the triggers, recorded and replayed: {@code check -> [recorded, replayed]}.
     */
    public Map<String, int[]> triggersPerCheck() {
        Map<String, int[]> counts = new TreeMap<>();
        for (Outcome outcome : recorded) {
            if (outcome.kind().isTrigger() && compared(outcome)) {
                counts.computeIfAbsent(key(outcome), k -> new int[2])[0]++;
            }
        }
        for (Outcome outcome : triggers()) {
            counts.computeIfAbsent(key(outcome), k -> new int[2])[1]++;
        }
        return counts;
    }

    private static String key(Outcome outcome) {
        return outcome.checkId().isEmpty() ? outcome.kind().name() : outcome.kind().name() + " " + outcome.checkId();
    }

    /**
     * Where the replayed outcomes first differ from the recorded ones, for humans. Empty when they match.
     */
    public String difference() {
        List<String> live = recordedSignatures();
        List<String> replay = replayedSignatures();
        int size = Math.max(live.size(), replay.size());
        for (int i = 0; i < size; i++) {
            String a = i < live.size() ? live.get(i) : "(nothing)";
            String b = i < replay.size() ? replay.get(i) : "(nothing)";
            if (!a.equals(b)) {
                return "outcome " + i + ": live " + a + ", replay " + b + " (" + live.size() + " live, "
                        + replay.size() + " replayed)";
            }
        }
        return "";
    }
}
