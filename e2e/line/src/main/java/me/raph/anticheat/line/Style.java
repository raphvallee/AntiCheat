package me.raph.anticheat.line;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * An input style: one pass over the Line is played with one style (section 4.4, passes). Each pass has its own lane,
 * so the agent knows the style from where it stands, without any message from the server.
 */
public enum Style {
    WALK(Line.EAST, false, false, Key.FORWARD),
    SPRINT(Line.EAST, false, false, Key.FORWARD, Key.SPRINT),
    SPRINT_JUMP(Line.EAST, false, false, Key.FORWARD, Key.SPRINT, Key.JUMP),
    SNEAK(Line.EAST, false, false, Key.FORWARD, Key.SNEAK),
    JUMP_SPAM(Line.EAST, false, false, Key.FORWARD, Key.JUMP),
    /**
     * Forward and left, facing 45 degrees right of east: the player moves east.
     */
    DIAGONAL(Line.EAST + 45f, false, false, Key.FORWARD, Key.LEFT),
    AUTO_JUMP(Line.EAST, true, false, Key.FORWARD),
    /**
     * Sprint toggled on with one tap, as the toggle sprint option does.
     */
    TOGGLE_SPRINT(Line.EAST, false, true, Key.FORWARD, Key.SPRINT);

    private final float yaw;
    private final boolean autoJump;
    private final boolean toggleSprint;
    private final Set<Key> keys;

    Style(float yaw, boolean autoJump, boolean toggleSprint, Key... keys) {
        this.yaw = yaw;
        this.autoJump = autoJump;
        this.toggleSprint = toggleSprint;
        this.keys = Set.copyOf(EnumSet.of(keys[0], keys));
    }

    /**
     * Where the stage turns the player before a segment: input keys then move the player east.
     */
    public float yaw() {
        return yaw;
    }

    /**
     * The client option {@code autoJump} during this pass.
     */
    public boolean autoJump() {
        return autoJump;
    }

    /**
     * The client option {@code toggleSprint} during this pass.
     */
    public boolean toggleSprint() {
        return toggleSprint;
    }

    /**
     * Keys held through a segment that has no program of its own.
     */
    public Set<Key> keys() {
        return keys;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /**
     * The style of an id such as {@code sprint-jump}.
     *
     * @throws IllegalArgumentException for an unknown id
     */
    public static Style of(String id) {
        return valueOf(id.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
    }
}
