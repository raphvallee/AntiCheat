package me.raph.anticheat.stage;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * One line of a zone's checklist, taken from the catalog. Either a set of runs to complete in a given style, or a
 * goal the zone counts itself (from events).
 *
 * @param id       unique within the zone
 * @param text     shown on the sidebar
 * @param goal     how many distinct items complete it
 * @param style    for runs: how each run must be played; {@code null} for counted tasks
 * @param stations for runs: the stations to complete
 */
public record Task(String id, String text, int goal, @Nullable Style style, List<String> stations) {

    /**
     * Completed by running each station once in {@code style}.
     */
    public static Task runs(String id, String text, Style style, String... stations) {
        return new Task(id, text, stations.length, style, List.of(stations));
    }

    /**
     * Completed once the zone counted {@code goal} distinct items.
     */
    public static Task counted(String id, String text, int goal) {
        return new Task(id, text, goal, null, List.of());
    }

    public static Task once(String id, String text) {
        return counted(id, text, 1);
    }

    public boolean isRuns() {
        return style != null;
    }
}
