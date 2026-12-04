package me.raph.anticheat.stage.zone;

import me.raph.anticheat.stage.Box;
import me.raph.anticheat.stage.Build;
import me.raph.anticheat.stage.Station;
import me.raph.anticheat.stage.Style;
import me.raph.anticheat.stage.Task;
import me.raph.anticheat.stage.Zone;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Parkour course (catalog JV-01 to JV-09): one jump per station, in a line over a shallow pit. Each station starts
 * on a 3x3 platform (feet at 0) and ends on its landing; a ladder in the pit leads back to each start.
 */
public final class ParkourZone extends Zone {

    static final int PIT_FLOOR = -4;
    static final int COLUMN_BOTTOM = -3;

    private final List<Consumer<Build>> parts = new ArrayList<>();
    private int cursor = 6;

    public ParkourZone() {
        super("parkour", "Parkour");
    }

    @Override
    protected void define() {
        gap("gap-1", "1-block gap", 1, 0);
        gap("gap-2", "2-block gap", 2, 0);
        gap("gap-3", "3-block gap", 3, 0);
        gap("gap-4", "4-block gap", 4, 0);
        gap("up-1", "Up 1, gap 2", 2, 1);
        gap("up-1-far", "Up 1, gap 3", 3, 1);
        gap("down-1", "Down 1, gap 4", 4, -1);
        headHitter();
        neo();
        ladder();
        trapdoors();
        fence();
        int end = cursor;
        parts.add(b -> b.fill(end, -1, -1, end + 4, -1, 1, Material.STONE_BRICKS));

        tasks.add(Task.runs("gaps", "Clear the 1 to 4-block gaps", Style.ANY, "gap-1", "gap-2", "gap-3",
                "gap-4"));
        tasks.add(Task.runs("gaps-sprint-jump", "Sprint-jump the 3, 4 gaps", Style.SPRINT_JUMP, "gap-3",
                "gap-4"));
        tasks.add(Task.runs("up-down", "Make the up and down jumps", Style.ANY, "up-1", "up-1-far", "down-1"));
        tasks.add(Task.runs("head-hitter", "Clear the head hitter", Style.ANY, "head-hitter"));
        tasks.add(Task.runs("neo", "Jump around the wall", Style.ANY, "neo"));
        tasks.add(Task.runs("ladder", "Jump to the ladder, climb", Style.ANY, "ladder"));
        tasks.add(Task.runs("trapdoors", "Cross the trapdoor steps", Style.ANY, "trapdoors"));
        tasks.add(Task.runs("fence", "Jump onto the fence post", Style.ANY, "fence"));
    }

    @Override
    public Box bounds() {
        return Box.of(-6, PIT_FLOOR - 1, -6, cursor + 6, 9, 6);
    }

    @Override
    protected void build(Build build) {
        build.fill(5, PIT_FLOOR, -4, cursor + 4, PIT_FLOOR, 4, Material.STONE);
        build.fill(5, -1, -1, 5, -1, 1, Material.STONE_BRICKS);
        for (Consumer<Build> part : parts) {
            part.accept(build);
        }
    }

    // ---------------------------------------------------------------- pieces

    /**
     * A 3x3 platform whose top is at {@code feet - 1}, on a column from the pit.
     */
    private static void platform(Build build, int x0, int length, int feet, Material top) {
        build.fill(x0, COLUMN_BOTTOM, -1, x0 + length - 1, feet - 2, 1, Material.STONE);
        build.fill(x0, feet - 1, -1, x0 + length - 1, feet - 1, 1, top);
    }

    /**
     * The start platform of a station with its sign, and a ladder up from the pit.
     */
    private void start(int x0, String name) {
        parts.add(b -> {
            platform(b, x0, 3, 0, Material.GOLD_BLOCK);
            b.fill(x0 + 1, COLUMN_BOTTOM, -2, x0 + 1, -1, -2, "ladder[facing=north]");
            b.sign(x0, 0, -1, BlockFace.WEST, name.split("\n"));
        });
    }

    /**
     * The walkway from a landing (feet at {@code feet}) to the next start.
     */
    private void connector(int x0, int feet) {
        parts.add(b -> {
            b.fill(x0, COLUMN_BOTTOM, 0, x0 + 1, -2, 0, Material.STONE);
            b.fill(x0, -1, 0, x0 + 1, -1, 0, Material.STONE_BRICKS);
            if (feet < 0) {
                b.set(x0, -1, 0, "stone_brick_slab[type=bottom]");
            }
        });
        cursor = x0 + 2;
    }

    private void station(String id, String name, int x0, int x1, int zMin, int zMax, int top, Box goal) {
        stations.add(Station.run(id, name, Box.of(x0, -2, zMin, x1, top, zMax), Box.of(x0, 0, -1, x0 + 2, 1, 1),
                goal));
    }

    private void gap(String id, String name, int gap, int rise) {
        int s0 = cursor;
        int l0 = s0 + 3 + gap;
        start(s0, name);
        parts.add(b -> platform(b, l0, 3, rise, Material.EMERALD_BLOCK));
        station(id, name, s0, l0 + 2, -1, 1, 4 + Math.max(0, rise), Box.of(l0, rise, -1, l0 + 2, rise + 1, 1));
        connector(l0 + 3, rise);
    }

    /**
     * A 2-block gap under a ceiling 2 blocks above the feet: every jump hits the head at once.
     */
    private void headHitter() {
        int s0 = cursor;
        int l0 = s0 + 5;
        start(s0, "Head hitter");
        parts.add(b -> {
            platform(b, l0, 3, 0, Material.EMERALD_BLOCK);
            b.fill(s0, 2, -1, l0 + 2, 2, 1, Material.GLASS);
        });
        station("head-hitter", "Head hitter", s0, l0 + 2, -1, 1, 3, Box.of(l0, 0, -1, l0 + 2, 1, 1));
        connector(l0 + 3, 0);
    }

    /**
     * A wall straight ahead, 3 wide and 3 tall, with the landing right behind it: the way is around its south end,
     * over the pit.
     */
    private void neo() {
        int s0 = cursor;
        int l0 = s0 + 4;
        start(s0, "Neo");
        parts.add(b -> {
            b.fill(s0 + 3, COLUMN_BOTTOM, -1, s0 + 3, 2, 1, Material.STONE_BRICKS);
            platform(b, l0, 3, 0, Material.EMERALD_BLOCK);
        });
        station("neo", "Neo", s0, l0 + 2, -1, 3, 4, Box.of(l0, 0, -1, l0 + 2, 1, 1));
        connector(l0 + 3, 0);
    }

    /**
     * A 1-block gap to a ladder on a pillar, climbed to its top.
     */
    private void ladder() {
        int s0 = cursor;
        int pillar = s0 + 5;
        start(s0, "Ladder jump");
        parts.add(b -> {
            b.fill(pillar, COLUMN_BOTTOM, -1, pillar + 2, 3, 1, Material.STONE);
            b.fill(pillar - 1, COLUMN_BOTTOM, -1, pillar - 1, 3, 1, "ladder[facing=west]");
        });
        station("ladder", "Ladder jump", s0, pillar + 2, -1, 1, 6, Box.of(pillar, 4, -1, pillar + 2, 5, 1));
        connector(pillar + 3, 0);
    }

    /**
     * Single trapdoors (3/16 of a block thick) as stepping stones, 2 blocks apart.
     */
    private void trapdoors() {
        int s0 = cursor;
        int l0 = s0 + 14;
        start(s0, "Trapdoor\nsteps");
        parts.add(b -> {
            for (int x = s0 + 5; x < l0; x += 3) {
                b.set(x, -1, 0, "oak_trapdoor[half=top,open=false,facing=east]");
            }
            platform(b, l0, 3, 0, Material.EMERALD_BLOCK);
        });
        station("trapdoors", "Trapdoor steps", s0, l0 + 2, -1, 1, 4, Box.of(l0, 0, -1, l0 + 2, 1, 1));
        connector(l0 + 3, 0);
    }

    /**
     * Up a slab, onto a fence post (1.5 blocks high), then to a raised landing.
     */
    private void fence() {
        int s0 = cursor;
        int l0 = s0 + 7;
        start(s0, "Fence post");
        parts.add(b -> {
            b.fill(s0 + 3, COLUMN_BOTTOM, 0, s0 + 3, -1, 0, Material.STONE);
            b.set(s0 + 3, 0, 0, "stone_slab[type=bottom]");
            b.fill(s0 + 5, COLUMN_BOTTOM, 0, s0 + 5, -1, 0, Material.STONE);
            b.set(s0 + 5, 0, 0, "oak_fence");
            platform(b, l0, 3, 1, Material.EMERALD_BLOCK);
        });
        station("fence", "Fence post", s0, l0 + 2, -1, 1, 5, Box.of(l0, 1, -1, l0 + 2, 2, 1));
        connector(l0 + 3, 1);
    }
}
