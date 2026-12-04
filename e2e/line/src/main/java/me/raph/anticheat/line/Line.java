package me.raph.anticheat.line;

import java.util.List;
import java.util.Objects;

/**
 * The Line's geometry (section 4.4): lanes running east from x = 0, one per pass style, {@link #LANE_SPACING}
 * blocks apart along z. A lane is a row of reset pads and segments: pad 0, segment 0, pad 1, segment 1, ... and a
 * last pad. Coordinates are block coordinates of the Line world; the lane surface is at {@link #GROUND_Y}.
 */
public final class Line {

    /**
     * Facing east.
     */
    public static final float EAST = -90f;
    public static final int PAD_LENGTH = 4;
    /**
     * A lane is 5 blocks wide: z from center - 2 to center + 2.
     */
    public static final int HALF_WIDTH = 2;
    public static final int LANE_SPACING = 24;
    /**
     * Where the player's feet are on the lane (the floor block is one below).
     */
    public static final int GROUND_Y = 64;
    /**
     * Client ticks the agent stands still on a pad before starting the segment.
     */
    public static final int STILL_TICKS = 10;

    private final List<Segment> segments;
    private final int[] padStarts;

    public Line(List<Segment> segments) {
        this.segments = List.copyOf(segments);
        this.padStarts = new int[this.segments.size() + 1];
        int x = 0;
        for (int i = 0; i < this.segments.size(); i++) {
            padStarts[i] = x;
            x += PAD_LENGTH + this.segments.get(i).length();
        }
        padStarts[this.segments.size()] = x;
    }

    /**
     * The Line every run plays.
     */
    public static Line standard() {
        return new Line(Segments.ALL);
    }

    public List<Segment> segments() {
        return segments;
    }

    public Segment segment(int index) {
        return segments.get(index);
    }

    public int size() {
        return segments.size();
    }

    /**
     * First x of pad {@code index} (the pad before segment {@code index}; {@code size()} is the last pad).
     */
    public int padStart(int index) {
        return padStarts[index];
    }

    /**
     * First x of segment {@code index}.
     */
    public int segmentStart(int index) {
        return padStarts[index] + PAD_LENGTH;
    }

    /**
     * Last x of the lane, past the last pad.
     */
    public int end() {
        return padStarts[segments.size()] + PAD_LENGTH;
    }

    /**
     * Center z (block) of the lane of {@code style}.
     */
    public static int laneZ(Style style) {
        return style.ordinal() * LANE_SPACING;
    }

    /**
     * Where the player stands on pad {@code index}: its center, at the start height of the segment after it.
     */
    public double[] padCenter(int index, Style style) {
        int height = index < segments.size() ? segments.get(index).startHeight() : 0;
        return new double[]{padStarts[index] + PAD_LENGTH / 2.0, GROUND_Y + height, laneZ(style) + 0.5};
    }

    /**
     * A place on the Line.
     *
     * @param style the lane, by style
     * @param index the pad or segment index
     * @param onPad whether on pad {@code index} rather than in segment {@code index}
     */
    public record Where(Style style, int index, boolean onPad) {
    }

    /**
     * Where a player at ({@code x}, {@code z}) is, or {@code null} off the Line.
     */
    public Where locate(double x, double z) {
        Style[] styles = Style.values();
        int lane = (int) Math.floor((z + LANE_SPACING / 2.0) / LANE_SPACING);
        if (lane < 0 || lane >= styles.length || x < 0 || x >= end()) {
            return null;
        }
        int index = segments.size();
        for (int i = 0; i < segments.size(); i++) {
            if (x < padStarts[i + 1]) {
                index = i;
                break;
            }
        }
        boolean onPad = index == segments.size() || x < segmentStart(index);
        return new Where(styles[lane], index, onPad);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Line line && line.segments.equals(segments);
    }

    @Override
    public int hashCode() {
        return Objects.hash(segments);
    }
}
