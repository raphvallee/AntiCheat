package me.raph.anticheat.update;

import org.bukkit.util.BoundingBox;

/**
 * Immutable axis aligned box. Used in update records instead of the mutable Bukkit {@link BoundingBox}.
 */
public record Box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {

    public static Box of(BoundingBox box) {
        return new Box(box.getMinX(), box.getMinY(), box.getMinZ(), box.getMaxX(), box.getMaxY(), box.getMaxZ());
    }

    /**
     * A copy grown by {@code amount} on every side.
     */
    public Box expand(double amount) {
        return new Box(minX - amount, minY - amount, minZ - amount, maxX + amount, maxY + amount, maxZ + amount);
    }
}
