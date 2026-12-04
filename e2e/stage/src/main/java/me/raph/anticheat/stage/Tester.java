package me.raph.anticheat.stage;

import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What the stage knows about one tester's session: where they are, what they did, what flagged. Main thread.
 */
public final class Tester {

    final UUID id;
    final String name;
    final long joinedMillis;
    boolean recorded;
    @Nullable Path trace;

    @Nullable Zone zone;
    @Nullable Station station;
    final Set<String> visited = new LinkedHashSet<>();
    /**
     * Items counted per task, by {@code zone/task}.
     */
    final Map<String, Set<String>> progress = new HashMap<>();
    /**
     * Completed tasks, {@code zone/task}, in order.
     */
    final Set<String> done = new LinkedHashSet<>();
    final List<Flag> flags = new ArrayList<>();
    /**
     * Runs in progress, by station.
     */
    final Map<Station, Run> runs = new LinkedHashMap<>();
    /**
     * Scratch state of zones (timers, counters), by key.
     */
    private final Map<String, Object> scratch = new HashMap<>();

    double lastX;
    double lastZ;
    boolean hasLast;
    long lastPadMillis;
    long lastResetMillis;
    boolean boardDirty = true;

    Tester(UUID id, String name, long joinedMillis) {
        this.id = id;
        this.name = name;
        this.joinedMillis = joinedMillis;
    }

    /**
     * A run in progress through a station.
     */
    public static final class Run {
        int ticks;
        int moving;
        int sprinting;
        int sneaking;
        int jumps;
    }

    /**
     * Something the anticheat held against the tester.
     */
    static final class Flag {
        final long millis;
        final String kind;
        final String check;
        final double value;
        final String where;
        boolean bookmarked;

        Flag(long millis, String kind, String check, double value, String where) {
            this.millis = millis;
            this.kind = kind;
            this.check = check;
            this.value = value;
            this.where = where;
        }
    }

    public String name() {
        return name;
    }

    public @Nullable Zone zone() {
        return zone;
    }

    /**
     * Where the tester is, for flags and notes: {@code Parkour > 4-block gap}.
     */
    public String where() {
        if (zone == null) {
            return "outside the zones";
        }
        return station == null ? zone.name() : zone.name() + " > " + station.name();
    }

    @SuppressWarnings("unchecked")
    public <T> T scratch(String key, java.util.function.Supplier<T> initial) {
        return (T) scratch.computeIfAbsent(key, k -> initial.get());
    }

    public void clearScratch(String key) {
        scratch.remove(key);
    }

    boolean isDone(Zone zone, Task task) {
        return done.contains(zone.id() + "/" + task.id());
    }

    int count(Zone zone, Task task) {
        Set<String> items = progress.get(zone.id() + "/" + task.id());
        return items == null ? 0 : Math.min(task.goal(), items.size());
    }
}
