package me.raph.anticheat.line;

import java.util.EnumSet;
import java.util.Set;

/**
 * What the agent does each client tick (section 4.4): find where it stands on the Line, stand still on a pad for
 * {@link Line#STILL_TICKS}, then play the segment after it with the lane's style and the segment's program, until it
 * reaches the next pad (by walking, or because the stage teleported it there). It only presses keys: the game's own
 * code moves the player and sends the packets.
 *
 * <p>No message ever comes from the server: the lane says the style, the pad says the segment. Keys are reconciled
 * every tick, so a key the game released on its own (a lost window focus, a screen) is pressed again.
 */
public final class Driver {

    /**
     * The game, as the driver sees it.
     */
    public interface Body {

        double x();

        double y();

        double z();

        boolean onGround();

        /**
         * Sets a key as the keyboard or mouse would: {@code click} counts a new press (what clicks, hotbar keys and
         * toggles react to).
         */
        void key(Key key, boolean down, boolean click);

        /**
         * Whether the game sees the key down (for a toggle key, whether it is toggled on).
         */
        boolean isDown(Key key);

        /**
         * Sets the client options of a pass.
         */
        void options(boolean autoJump, boolean toggleSprint);

        /**
         * Sends the canary rotation (pitch 95), which no vanilla client sends.
         */
        void canary();
    }

    private static final double MOVED = 1.0E-4;

    private final Line line;
    private final Set<Key> held = EnumSet.noneOf(Key.class);
    private final Set<Key> taps = EnumSet.noneOf(Key.class);
    private final Set<Key> pressed = EnumSet.noneOf(Key.class);
    private Style style;
    private boolean toggleSprint;
    private int pad = -1;
    private int still;
    private int running = -1;
    private int ticks;
    private boolean[] fired = new boolean[0];
    private double lastX = Double.NaN;
    private double lastY = Double.NaN;
    private double lastZ = Double.NaN;

    public Driver(Line line) {
        this.line = line;
    }

    /**
     * The segment being played, or -1 (on a pad, or off the Line).
     */
    public int running() {
        return running;
    }

    /**
     * The lane the driver is on, or {@code null} before it reached one.
     */
    public Style style() {
        return style;
    }

    public void tick(Body body) {
        double x = body.x();
        double y = body.y();
        double z = body.z();
        Line.Where where = line.locate(x, z);
        if (where == null) {
            stop();
        } else {
            if (where.style() != style) {
                lane(where.style(), body);
            }
            if (running >= 0 && where.index() != running) {
                // The next pad (or any other place the stage put the player): the segment is over.
                stop();
            }
            if (running < 0) {
                wait(where, body, x, y, z);
            }
            if (running >= 0) {
                play(body, x);
            }
        }
        reconcile(body);
        lastX = x;
        lastY = y;
        lastZ = z;
    }

    private void lane(Style next, Body body) {
        stop();
        reconcile(body);
        style = next;
        toggleSprint = next.toggleSprint();
        body.options(next.autoJump(), next.toggleSprint());
        pad = -1;
    }

    private void stop() {
        running = -1;
        held.clear();
        taps.clear();
    }

    private void wait(Line.Where where, Body body, double x, double y, double z) {
        if (!where.onPad()) {
            // In a segment without having started it (joined there, or pushed back): wait for the stage.
            pad = -1;
            return;
        }
        if (where.index() != pad) {
            pad = where.index();
            still = 0;
        }
        boolean moved = Double.isNaN(lastX) || Math.abs(x - lastX) > MOVED || Math.abs(y - lastY) > MOVED
                || Math.abs(z - lastZ) > MOVED;
        still = moved || !body.onGround() ? 0 : still + 1;
        if (still >= Line.STILL_TICKS && pad < line.size()) {
            start(pad);
        }
    }

    private void start(int index) {
        Segment segment = line.segment(index);
        running = index;
        ticks = 0;
        fired = new boolean[segment.actions().size()];
        held.clear();
        if (!segment.ownProgram()) {
            held.addAll(style.keys());
        }
    }

    private void play(Body body, double x) {
        Segment segment = line.segment(running);
        double start = line.segmentStart(running);
        for (int i = 0; i < fired.length; i++) {
            Action action = segment.actions().get(i);
            boolean due;
            if (action.timed()) {
                due = ticks >= action.ticks();
            } else if (action.kind() == Action.Kind.EDGE) {
                // Where the player will be next tick, at the speed of the last one.
                double next = Double.isNaN(lastX) ? x : x + (x - lastX);
                due = next >= start + action.dx() || x >= start + action.dx();
            } else {
                due = x >= start + action.dx();
            }
            if (fired[i] || !due) {
                continue;
            }
            fired[i] = true;
            switch (action.kind()) {
                case HOLD -> held.add(action.key());
                case RELEASE -> held.remove(action.key());
                case TAP, EDGE -> taps.add(action.key());
                case CANARY -> body.canary();
            }
        }
        ticks++;
    }

    /**
     * Presses and releases keys so the game sees exactly the held keys and this tick's taps. A tap is released the
     * next tick.
     */
    private void reconcile(Body body) {
        Set<Key> wanted = EnumSet.noneOf(Key.class);
        wanted.addAll(held);
        wanted.addAll(taps);
        for (Key key : Key.values()) {
            boolean want = wanted.contains(key);
            if (key == Key.SPRINT && toggleSprint) {
                // A toggle key: one press turns it on, the next one off; releasing does nothing.
                if (body.isDown(key) != want) {
                    body.key(key, true, true);
                    body.key(key, false, false);
                }
            } else if (want) {
                body.key(key, true, !pressed.contains(key));
            } else if (pressed.contains(key) || body.isDown(key)) {
                body.key(key, false, false);
            }
        }
        pressed.clear();
        pressed.addAll(wanted);
        taps.clear();
    }
}
