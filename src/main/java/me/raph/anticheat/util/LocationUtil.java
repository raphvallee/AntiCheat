package me.raph.anticheat.util;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.util.BoundingBox;

/**
 * World queries used by the trackers. Main thread only: these read blocks.
 */
public final class LocationUtil {

    /**
     * How far below the feet the ground probe reaches.
     */
    private static final double GROUND_PROBE = 0.03;
    /**
     * Shrinks probes horizontally so blocks the player is only touching from the side do not count.
     */
    private static final double SKIN = 0.001;
    /**
     * Horizontal reach of the body scan (liquids, climbables, cobwebs, honey).
     */
    private static final double BODY_EXPAND = 0.1;
    /**
     * Horizontal reach of the stairs and slab scan.
     */
    private static final double STEP_EXPAND = 0.3;

    private LocationUtil() {
    }

    /**
     * Server side ground check: is there block or hard entity (boat, shulker) collision right under the
     * player's feet? Does not trust the client and does not load chunks.
     */
    public static boolean isOnGround(World world, Location at, double width) {
        double half = width / 2.0 - SKIN;
        BoundingBox probe = new BoundingBox(
                at.getX() - half, at.getY() - GROUND_PROBE, at.getZ() - half,
                at.getX() + half, at.getY(), at.getZ() + half);
        return world.hasCollisionsIn(probe);
    }

    /**
     * Is there collision right above the player's head?
     */
    public static boolean isHeadBlocked(World world, Location at, double width, double height) {
        double half = width / 2.0 - SKIN;
        double top = at.getY() + height;
        BoundingBox probe = new BoundingBox(
                at.getX() - half, top, at.getZ() - half,
                at.getX() + half, top + GROUND_PROBE, at.getZ() + half);
        return world.hasCollisionsIn(probe);
    }

    /**
     * Scans the blocks around the player. Unloaded chunks are skipped.
     */
    public static Surroundings scan(World world, Location at, double width, double height) {
        double x = at.getX();
        double y = at.getY();
        double z = at.getZ();
        double half = width / 2.0;

        // Row of blocks the player stands on (also catches slabs and beds, whose top is below y).
        int feetY = floor(y - 0.5);
        int bodyMinY = floor(y);
        int bodyMaxY = floor(y + height - SKIN);

        boolean ice = false;
        boolean soulSand = false;
        boolean step = false;
        boolean liquid = false;
        boolean climbable = false;
        boolean web = false;
        boolean bounce = false;

        for (int bx = floor(x - half - STEP_EXPAND); bx <= floor(x + half + STEP_EXPAND); bx++) {
            for (int bz = floor(z - half - STEP_EXPAND); bz <= floor(z + half + STEP_EXPAND); bz++) {
                if (!world.isChunkLoaded(bx >> 4, bz >> 4)) {
                    continue;
                }
                boolean underFeet = overlaps(bx, x - half + SKIN, x + half - SKIN)
                        && overlaps(bz, z - half + SKIN, z + half - SKIN);
                boolean nearBody = overlaps(bx, x - half - BODY_EXPAND, x + half + BODY_EXPAND)
                        && overlaps(bz, z - half - BODY_EXPAND, z + half + BODY_EXPAND);

                for (int by = feetY; by <= bodyMaxY; by++) {
                    Material type = world.getType(bx, by, bz);
                    // Cached with the other kinds, so the scan never calls Material.isAir() per block.
                    int kinds = BlockKinds.flags(type);
                    if (BlockKinds.has(kinds, BlockKinds.AIR)) {
                        continue;
                    }
                    // When standing on a slab or bed the feet row is also the lowest body row.
                    boolean feetRow = by == feetY;
                    boolean inBody = by >= bodyMinY;

                    if (BlockKinds.has(kinds, BlockKinds.STEP)) {
                        step = true;
                    }
                    if (feetRow && underFeet) {
                        ice |= BlockKinds.has(kinds, BlockKinds.ICE);
                        soulSand |= BlockKinds.has(kinds, BlockKinds.SOUL);
                        bounce |= BlockKinds.has(kinds, BlockKinds.BOUNCE);
                    }
                    if (!nearBody) {
                        continue;
                    }
                    if (inBody && isLiquid(world, bx, by, bz, kinds)) {
                        liquid = true;
                    }
                    if ((inBody || underFeet) && BlockKinds.has(kinds, BlockKinds.CLIMBABLE)) {
                        climbable = true;
                    }
                    if ((inBody || underFeet) && BlockKinds.has(kinds, BlockKinds.WEB)) {
                        web = true;
                    }
                }
            }
        }
        return new Surroundings(ice, soulSand, step, liquid, climbable, web, bounce);
    }

    /**
     * Is the block a liquid: a liquid material, or a waterlogged block. Waterlogging is a block state, so the block
     * data is read only when the material is not a liquid already.
     */
    private static boolean isLiquid(World world, int x, int y, int z, int kinds) {
        if (BlockKinds.has(kinds, BlockKinds.LIQUID)) {
            return true;
        }
        return world.getBlockData(x, y, z) instanceof Waterlogged waterlogged && waterlogged.isWaterlogged();
    }

    /**
     * Does the block cell {@code [cell, cell + 1)} overlap {@code [min, max]}?
     */
    private static boolean overlaps(int cell, double min, double max) {
        return cell + 1 > min && cell <= max;
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }

    /**
     * Blocks that change movement physics around a player standing at {@code at}.
     *
     * @param ice       ice of any kind under the feet
     * @param soulSand  soul sand or soul soil under the feet
     * @param step      stairs or slabs under or next to the player
     * @param liquid    water, lava, bubble column or a waterlogged block in the body
     * @param climbable ladder, vine, scaffolding or other climbable in the body or under the feet
     * @param web       cobweb, powder snow, sweet berry bush or honey block in or next to the body or under the feet
     * @param bounce    slime block or bed under the feet
     */
    public record Surroundings(boolean ice, boolean soulSand, boolean step, boolean liquid,
                               boolean climbable, boolean web, boolean bounce) {
    }
}
