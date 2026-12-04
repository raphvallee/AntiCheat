package me.raph.anticheat.stage;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;

/**
 * Places blocks in zone coordinates. Without block updates by default, so the map is exactly what the code says
 * (water does not flow, sand does not fall) unless {@link #updated} is used.
 */
public final class Build {

    private final World world;
    private final int ox;
    private final int oy;
    private final int oz;

    public Build(World world, int ox, int oy, int oz) {
        this.world = world;
        this.ox = ox;
        this.oy = oy;
        this.oz = oz;
    }

    public World world() {
        return world;
    }

    public Block block(int x, int y, int z) {
        return world.getBlockAt(ox + x, oy + y, oz + z);
    }

    public Location at(double x, double y, double z) {
        return new Location(world, ox + x, oy + y, oz + z);
    }

    public void set(int x, int y, int z, Material material) {
        block(x, y, z).setType(material, false);
    }

    /**
     * @param data block data as in commands, such as {@code oak_stairs[facing=east]}
     */
    public void set(int x, int y, int z, String data) {
        block(x, y, z).setBlockData(data(data), false);
    }

    /**
     * Places a block with block updates (water flows, pistons react).
     */
    public void updated(int x, int y, int z, Material material) {
        block(x, y, z).setType(material, true);
    }

    public void fill(int x1, int y1, int z1, int x2, int y2, int z2, Material material) {
        for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++) {
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++) {
                for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) {
                    set(x, y, z, material);
                }
            }
        }
    }

    public void fill(int x1, int y1, int z1, int x2, int y2, int z2, String data) {
        BlockData parsed = data(data);
        for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++) {
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++) {
                for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) {
                    block(x, y, z).setBlockData(parsed, false);
                }
            }
        }
    }

    public void clear(Box box) {
        fill(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ(), Material.AIR);
    }

    /**
     * A standing sign whose text faces {@code facing}, with up to four short lines.
     */
    public void sign(int x, int y, int z, BlockFace facing, String... lines) {
        int rotation = switch (facing) {
            case SOUTH -> 0;
            case WEST -> 4;
            case NORTH -> 8;
            case EAST -> 12;
            default -> throw new IllegalArgumentException("Signs face north, south, east or west: " + facing);
        };
        Block block = block(x, y, z);
        block.setBlockData(data("oak_sign[rotation=" + rotation + "]"), false);
        if (block.getState() instanceof Sign sign) {
            SignSide side = sign.getSide(Side.FRONT);
            for (int i = 0; i < Math.min(4, lines.length); i++) {
                side.line(i, Component.text(lines[i]));
            }
            sign.setWaxed(true);
            sign.update(true, false);
        }
    }

    private static BlockData data(String data) {
        return Bukkit.createBlockData(data.contains(":") ? data : "minecraft:" + data);
    }
}
