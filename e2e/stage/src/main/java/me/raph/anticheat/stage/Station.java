package me.raph.anticheat.stage;

import org.jspecify.annotations.Nullable;

/**
 * A named part of a zone, such as one jump of the parkour course: it tells where a flag happened. With a start and a
 * goal it is also a run: a tester completes it by going from the start to the goal without leaving {@code area}.
 *
 * @param id    unique within the zone
 * @param name  shown to testers and noted in the trace
 * @param area  the whole station, in zone coordinates
 * @param start where a run starts (restarts while the tester stays there), or {@code null}
 * @param goal  reaching it from the start completes the run, or {@code null}
 */
public record Station(String id, String name, Box area, @Nullable Box start, @Nullable Box goal) {

    public static Station area(String id, String name, Box area) {
        return new Station(id, name, area, null, null);
    }

    public static Station run(String id, String name, Box area, Box start, Box goal) {
        return new Station(id, name, area, start, goal);
    }

    public boolean isRun() {
        return start != null && goal != null;
    }
}
