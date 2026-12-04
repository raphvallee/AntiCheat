package me.raph.anticheat.line;

import java.util.List;

/**
 * One edge case of the Line: a stretch of lane after a reset pad. The stage builds its blocks and applies its
 * conditions from the id; the agent plays its program.
 *
 * @param id             catalog id, such as {@code blue-ice}
 * @param group          catalog group, such as {@code ice}
 * @param length         blocks from the segment start to the next pad
 * @param startHeight    blocks above the lane where the player starts: the pad before the segment carries a
 *                       platform at that height (drops, gliding)
 * @param pitch          pitch the stage sets with the teleport that starts the segment
 * @param ownProgram     whether the program replaces the pass style (boats, gaps): the player then faces east
 * @param actions        the program, on top of the style's keys unless {@code ownProgram}
 * @param evidence       what proves the segment happened
 * @param amount         threshold of the evidence, in blocks
 * @param timeoutSeconds the player must reach the next pad within this
 */
public record Segment(String id, String group, int length, int startHeight, float pitch, boolean ownProgram,
                      List<Action> actions, Evidence evidence, double amount, int timeoutSeconds) {

    public Segment {
        actions = List.copyOf(actions);
        if (length < 1) {
            throw new IllegalArgumentException("segment " + id + " has no length");
        }
    }

    /**
     * A flat segment played with the pass style.
     */
    public static Segment of(String id, String group, int length) {
        return new Segment(id, group, length, 0, 0f, false, List.of(), Evidence.NONE, 0.0, 20);
    }

    public Segment startingAt(int height) {
        return new Segment(id, group, length, height, pitch, ownProgram, actions, evidence, amount, timeoutSeconds);
    }

    public Segment pitch(float value) {
        return new Segment(id, group, length, startHeight, value, ownProgram, actions, evidence, amount,
                timeoutSeconds);
    }

    /**
     * Adds actions to the style's keys.
     */
    public Segment with(Action... more) {
        return new Segment(id, group, length, startHeight, pitch, ownProgram, concat(more), evidence, amount,
                timeoutSeconds);
    }

    /**
     * Replaces the style with this program.
     */
    public Segment program(Action... program) {
        return new Segment(id, group, length, startHeight, pitch, true, concat(program), evidence, amount,
                timeoutSeconds);
    }

    public Segment proof(Evidence kind, double threshold) {
        return new Segment(id, group, length, startHeight, pitch, ownProgram, actions, kind, threshold,
                timeoutSeconds);
    }

    public Segment timeout(int seconds) {
        return new Segment(id, group, length, startHeight, pitch, ownProgram, actions, evidence, amount, seconds);
    }

    private List<Action> concat(Action[] more) {
        List<Action> all = new java.util.ArrayList<>(actions);
        all.addAll(List.of(more));
        return all;
    }

    /**
     * Yaw the stage sets for this segment in a pass of {@code style}.
     */
    public float yaw(Style style) {
        return ownProgram ? Line.EAST : style.yaw();
    }
}
