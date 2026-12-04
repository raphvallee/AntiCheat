package me.raph.anticheat.stage;

/**
 * A box of whole blocks, both corners included, in a zone's own coordinates (relative to its origin).
 */
public record Box(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

    /**
     * The box between two corners, in any order.
     */
    public static Box of(int x1, int y1, int z1, int x2, int y2, int z2) {
        return new Box(Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2), Math.max(x1, x2), Math.max(y1, y2),
                Math.max(z1, z2));
    }

    /**
     * Whether a point (a player's feet) is inside the blocks of this box.
     */
    public boolean contains(double x, double y, double z) {
        return x >= minX && x < maxX + 1 && y >= minY && y < maxY + 1 && z >= minZ && z < maxZ + 1;
    }

    public boolean containsBlock(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    public Box grow(int by) {
        return new Box(minX - by, minY - by, minZ - by, maxX + by, maxY + by, maxZ + by);
    }
}
