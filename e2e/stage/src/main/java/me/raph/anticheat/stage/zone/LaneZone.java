package me.raph.anticheat.stage.zone;

import me.raph.anticheat.stage.Box;
import me.raph.anticheat.stage.Build;
import me.raph.anticheat.stage.Station;
import me.raph.anticheat.stage.Zone;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import java.util.ArrayList;
import java.util.List;

/**
 * A zone of parallel lanes running east, each one surface, with a walkway along their starts and their ends. A
 * run goes from the first two blocks of a lane to its last two without leaving it.
 */
abstract class LaneZone extends Zone {

    static final int FIRST_Z = -10;
    static final int LANE_WIDTH = 3;
    static final int LANE_PITCH = 4;
    static final int START_X = 6;

    /**
     * Builds one column of a lane, at {@code x}, across its width from {@code z0}.
     */
    @FunctionalInterface
    interface Column {
        void build(Build build, int x, int z0, int index);
    }

    record Lane(String id, String name, Column column) {
    }

    final List<Lane> lanes = new ArrayList<>();

    LaneZone(String id, String name) {
        super(id, name);
    }

    abstract int length();

    void lane(String id, String name, Column column) {
        int z0 = FIRST_Z + lanes.size() * LANE_PITCH;
        int end = START_X + length() - 1;
        lanes.add(new Lane(id, name, column));
        stations.add(Station.run(id, name, Box.of(START_X, -3, z0, end, 4, z0 + LANE_WIDTH - 1),
                Box.of(START_X, -3, z0, START_X + 1, 4, z0 + LANE_WIDTH - 1),
                Box.of(end - 1, -3, z0, end, 4, z0 + LANE_WIDTH - 1)));
    }

    int z0(int lane) {
        return FIRST_Z + lane * LANE_PITCH;
    }

    int lastZ() {
        return z0(lanes.size() - 1) + LANE_WIDTH;
    }

    /**
     * Blocks past the end of the lanes to slow down in.
     */
    int runOut() {
        return 4;
    }

    @Override
    public Box bounds() {
        return Box.of(-6, -4, FIRST_Z - 3, START_X + length() + runOut() + 2, 6, lastZ() + 3);
    }

    @Override
    protected void build(Build build) {
        int end = START_X + length() - 1;
        build.fill(3, -1, FIRST_Z - 2, 5, -1, lastZ() + 1, Material.STONE_BRICKS);
        build.fill(end + 1, -1, FIRST_Z - 2, end + runOut(), -1, lastZ() + 1, Material.STONE_BRICKS);
        for (int i = 0; i < lanes.size(); i++) {
            Lane lane = lanes.get(i);
            int z0 = z0(i);
            build.fill(START_X, -1, z0 + LANE_WIDTH, end, -1, z0 + LANE_WIDTH, Material.POLISHED_ANDESITE);
            build.fill(START_X, -1, z0, end, -1, z0 + LANE_WIDTH - 1, Material.STONE);
            for (int x = START_X; x <= end; x++) {
                lane.column().build(build, x, z0, x - START_X);
            }
            build.sign(5, 0, z0, BlockFace.WEST, lane.name().split("\n"));
        }
    }
}
