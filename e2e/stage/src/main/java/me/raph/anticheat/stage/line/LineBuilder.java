package me.raph.anticheat.stage.line;

import me.raph.anticheat.line.Line;
import me.raph.anticheat.line.Segment;
import me.raph.anticheat.line.Segments;
import me.raph.anticheat.line.Style;
import me.raph.anticheat.stage.Build;
import org.bukkit.Material;
import org.bukkit.World;

/**
 * Builds the Line (section 4.4) from its layout: one lane per style, each a row of pads and segments east from
 * x = 0. Block coordinates are the Line's own: the floor is at {@code GROUND_Y - 1}, lanes are glass-walled, pads are
 * lime. Each segment is built from its id, with the distances its program uses ({@link Segments}).
 */
final class LineBuilder {

    static final Material PAD = Material.LIME_CONCRETE;
    static final Material FLOOR = Material.STONE;
    static final Material WALL = Material.GLASS;
    static final String HALF = "smooth_stone_slab[type=bottom]";
    /**
     * Marks where the stage acts on the player in a segment (jump pad, teleport, hunger).
     */
    static final Material TRIGGER = Material.EMERALD_BLOCK;

    private static final int FLOOR_Y = Line.GROUND_Y - 1;
    private static final int FEET_Y = Line.GROUND_Y;

    private final Line line;
    private final Build build;

    LineBuilder(Line line, World world) {
        this.line = line;
        this.build = new Build(world, 0, 0, 0);
    }

    void buildAll() {
        for (Style style : Style.values()) {
            lane(style);
        }
    }

    private void lane(Style style) {
        int z = Line.laneZ(style);
        int end = line.end();
        build.fill(0, FLOOR_Y, z - Line.HALF_WIDTH, end - 1, FLOOR_Y, z + Line.HALF_WIDTH, FLOOR);
        build.fill(0, FEET_Y, z - Line.HALF_WIDTH - 1, end - 1, FEET_Y + 1, z - Line.HALF_WIDTH - 1, WALL);
        build.fill(0, FEET_Y, z + Line.HALF_WIDTH + 1, end - 1, FEET_Y + 1, z + Line.HALF_WIDTH + 1, WALL);
        for (int i = 0; i <= line.size(); i++) {
            int x = line.padStart(i);
            build.fill(x, FLOOR_Y, z - Line.HALF_WIDTH, x + Line.PAD_LENGTH - 1, FLOOR_Y, z + Line.HALF_WIDTH, PAD);
            if (i < line.size()) {
                int height = line.segment(i).startHeight();
                if (height > 0) {
                    // From the pad's second block: an agent arriving at lane level enters the pad (and is
                    // teleported) before it runs into a low platform.
                    build.fill(x + 1, FLOOR_Y + height, z - Line.HALF_WIDTH, x + Line.PAD_LENGTH - 1, FLOOR_Y + height,
                            z + Line.HALF_WIDTH, PAD);
                }
                segment(line.segment(i), line.segmentStart(i), z);
            }
        }
    }

    /**
     * Fills rows {@code from} to {@code to} (dx from the segment start) across the lane, at height {@code y}.
     */
    private void rows(int x0, int z, int from, int to, int y, Material material) {
        build.fill(x0 + from, y, z - Line.HALF_WIDTH, x0 + to, y, z + Line.HALF_WIDTH, material);
    }

    private void rows(int x0, int z, int from, int to, int y, String data) {
        build.fill(x0 + from, y, z - Line.HALF_WIDTH, x0 + to, y, z + Line.HALF_WIDTH, data);
    }

    private void segment(Segment segment, int x, int z) {
        int last = segment.length() - 1;
        switch (segment.id()) {
            case "slabs" -> {
                rows(x, z, 2, 4, FEET_Y, "smooth_stone_slab[type=bottom]");
                rows(x, z, 5, 7, FEET_Y, Material.STONE);
                rows(x, z, 8, 9, FEET_Y, "smooth_stone_slab[type=bottom]");
            }
            case "stairs" -> {
                rows(x, z, 2, 2, FEET_Y, "stone_stairs[facing=east]");
                rows(x, z, 3, 6, FEET_Y, Material.STONE);
                rows(x, z, 3, 3, FEET_Y + 1, "stone_stairs[facing=east]");
                rows(x, z, 4, 5, FEET_Y + 1, Material.STONE);
                rows(x, z, 6, 6, FEET_Y + 1, "stone_stairs[facing=west]");
                rows(x, z, 7, 7, FEET_Y, "stone_stairs[facing=west]");
            }
            case "snow-carpet" -> {
                rows(x, z, 2, 3, FEET_Y, "snow[layers=2]");
                rows(x, z, 4, 5, FEET_Y, Material.WHITE_CARPET);
                rows(x, z, 6, 7, FEET_Y, "snow[layers=4]");
                rows(x, z, 8, 9, FEET_Y, Material.WHITE_CARPET);
            }
            case "block-jump" -> {
                rows(x, z, Segments.BLOCK_ROW, Segments.BLOCK_ROW, FEET_Y, Material.STONE);
                descend(x, z, Segments.BLOCK_ROW + 1, 1);
            }
            case "ice" -> rows(x, z, 0, last, FLOOR_Y, Material.ICE);
            case "packed-ice" -> rows(x, z, 0, last, FLOOR_Y, Material.PACKED_ICE);
            case "blue-ice" -> rows(x, z, 0, last, FLOOR_Y, Material.BLUE_ICE);
            case "ice-ceiling" -> {
                rows(x, z, 0, last, FLOOR_Y, Material.PACKED_ICE);
                rows(x, z, 2, last - 2, FEET_Y + 2, Material.STONE);
            }
            case "soul-sand" -> rows(x, z, 2, 9, FLOOR_Y, Material.SOUL_SAND);
            case "honey" -> rows(x, z, 2, 7, FLOOR_Y, Material.HONEY_BLOCK);
            case "cobweb" -> {
                rows(x, z, 3, 6, FEET_Y, Material.COBWEB);
                rows(x, z, 3, 6, FEET_Y + 1, Material.COBWEB);
            }
            case "powder-snow" -> {
                // Half steps in and out: to a sneaking player the snow has no collision, so it sinks in, and a
                // full block edge would stop it (sneaking does not walk off a ledge).
                rows(x, z, 3, 7, FLOOR_Y - 1, Material.STONE);
                rows(x, z, 3, 7, FLOOR_Y, Material.POWDER_SNOW);
                rows(x, z, 2, 2, FLOOR_Y, HALF);
                rows(x, z, 8, 8, FLOOR_Y, HALF);
            }
            case "slime" -> rows(x, z, 2, 9, FLOOR_Y, Material.SLIME_BLOCK);
            case "beds" -> {
                for (int dx = 2; dx <= 8; dx += 2) {
                    rows(x, z, dx, dx, FEET_Y, "red_bed[facing=east,part=foot]");
                    rows(x, z, dx + 1, dx + 1, FEET_Y, "red_bed[facing=east,part=head]");
                }
            }
            case "magma" -> rows(x, z, 2, 7, FLOOR_Y, Material.MAGMA_BLOCK);
            case "gap-1", "gap-2", "gap-3", "gap-4" -> {
                int blocks = Integer.parseInt(segment.id().substring(4));
                int from = Segments.GAP_EDGE;
                int to = Segments.GAP_EDGE + blocks - 1;
                // A pit two blocks deep: a missed jump is caught (and seen) without fall damage.
                rows(x, z, from, to, FLOOR_Y, Material.AIR);
                rows(x, z, from, to, FLOOR_Y - 2, Material.STONE);
                // A raised start (gap-4): the run-up is level with the pad's platform.
                for (int y = 1; y <= segment.startHeight(); y++) {
                    rows(x, z, 0, from - 1, FLOOR_Y + y, Material.STONE);
                }
            }
            case "step-ups" -> {
                int[] steps = Segments.STEPS;
                for (int i = 0; i < steps.length; i++) {
                    int to = i + 1 < steps.length ? steps[i + 1] - 1 : steps[i] + 2;
                    for (int y = 0; y <= i; y++) {
                        rows(x, z, steps[i], to, FEET_Y + y, Material.STONE);
                    }
                }
                descend(x, z, steps[steps.length - 1] + 3, steps.length);
            }
            case "head-hitter" -> rows(x, z, 2, 9, FEET_Y + 2, Material.STONE);
            case "ladder" -> {
                // A 4 block wall with ladders on its west face, then half steps down.
                for (int y = 0; y < 4; y++) {
                    rows(x, z, 2, 2, FEET_Y + y, "ladder[facing=west]");
                    rows(x, z, 3, 6, FEET_Y + y, Material.STONE);
                }
                descend(x, z, 7, 4);
            }
            case "scaffolding" -> {
                rows(x, z, 3, 6, FEET_Y, "scaffolding[distance=0,bottom=false]");
                rows(x, z, 3, 6, FEET_Y + 1, "scaffolding[distance=0,bottom=false]");
            }
            case "wading" -> rows(x, z, 2, 9, FEET_Y, Material.WATER);
            case "deep-water" -> pool(x, z, 2, 11, Material.WATER);
            case "lava" -> rows(x, z, 2, 7, FEET_Y, Material.LAVA);
            case "drop-10-water" -> rows(x, z, 0, 5, FEET_Y, Material.WATER);
            case "drop-20-hay" -> rows(x, z, 0, 4, FLOOR_Y, Material.HAY_BLOCK);
            case "drop-10-slime" -> rows(x, z, 0, 4, FLOOR_Y, Material.SLIME_BLOCK);
            case "jump-pad" -> rows(x, z, Segments.JUMP_PAD_AT, Segments.JUMP_PAD_AT, FLOOR_Y, TRIGGER);
            case "mid-teleport" -> {
                rows(x, z, Segments.TELEPORT_AT, Segments.TELEPORT_AT, FLOOR_Y, TRIGGER);
                rows(x, z, Segments.TELEPORT_AT + Segments.TELEPORT_BY, Segments.TELEPORT_AT + Segments.TELEPORT_BY,
                        FLOOR_Y, Material.PURPLE_CONCRETE);
            }
            case "hunger" -> rows(x, z, Segments.HUNGER_AT, Segments.HUNGER_AT, FLOOR_Y, TRIGGER);
            // Only a small player fits under: one block of headroom.
            case "scale-small" -> rows(x, z, 3, 8, FEET_Y + 1, Material.STONE);
            // A one block rise the player steps up without jumping.
            case "step-height" -> rows(x, z, 5, 8, FEET_Y, Material.STONE);
            case "boat" -> rows(x, z, 0, last, FLOOR_Y, Material.BLUE_ICE);
            default -> {
                // canary, stone, drop-3, speed-2, jump-boost-2, slowness, elytra: the plain floor.
            }
        }
    }

    /**
     * Half block steps down from {@code height} blocks above the lane to the lane, from {@code from} on
     * ({@code 2 * height - 1} rows). Never a full block down: a sneaking player does not walk off a ledge higher than
     * its step height.
     */
    private void descend(int x, int z, int from, int height) {
        for (int k = 1; k < 2 * height; k++) {
            int halves = 2 * height - k;
            int dx = from + k - 1;
            for (int y = 0; y < halves / 2; y++) {
                rows(x, z, dx, dx, FEET_Y + y, Material.STONE);
            }
            if (halves % 2 == 1) {
                rows(x, z, dx, dx, FEET_Y + halves / 2, HALF);
            }
        }
    }

    /**
     * A pool five blocks deep, walled under the lane, its surface at the lane level.
     */
    private void pool(int x, int z, int from, int to, Material fluid) {
        int bottom = FLOOR_Y - 4;
        build.fill(x + from, bottom, z - Line.HALF_WIDTH - 1, x + to, FLOOR_Y, z - Line.HALF_WIDTH - 1, WALL);
        build.fill(x + from, bottom, z + Line.HALF_WIDTH + 1, x + to, FLOOR_Y, z + Line.HALF_WIDTH + 1, WALL);
        rows(x, z, from, to, bottom - 1, Material.STONE);
        for (int y = bottom; y <= FEET_Y; y++) {
            rows(x, z, from, to, y, fluid);
        }
    }
}
