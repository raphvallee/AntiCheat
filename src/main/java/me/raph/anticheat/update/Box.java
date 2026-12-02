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

    /**
     * Box of an entity standing at {@code feet}: {@code width} wide on X and Z, {@code height} tall.
     */
    public static Box around(Vec3 feet, double width, double height) {
        double half = width / 2.0;
        return new Box(feet.x() - half, feet.y(), feet.z() - half, feet.x() + half, feet.y() + height, feet.z() + half);
    }

    /**
     * Smallest box containing both boxes.
     */
    public Box union(Box other) {
        return new Box(Math.min(minX, other.minX), Math.min(minY, other.minY), Math.min(minZ, other.minZ),
                Math.max(maxX, other.maxX), Math.max(maxY, other.maxY), Math.max(maxZ, other.maxZ));
    }

    /**
     * Distance from {@code point} to the closest point of this box, 0 when inside.
     */
    public double distanceTo(Vec3 point) {
        double dx = Math.max(Math.max(minX - point.x(), 0.0), point.x() - maxX);
        double dy = Math.max(Math.max(minY - point.y(), 0.0), point.y() - maxY);
        double dz = Math.max(Math.max(minZ - point.z(), 0.0), point.z() - maxZ);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public boolean contains(Vec3 point) {
        return point.x() >= minX && point.x() <= maxX && point.y() >= minY && point.y() <= maxY
                && point.z() >= minZ && point.z() <= maxZ;
    }

    public boolean intersects(Box other) {
        return minX < other.maxX && maxX > other.minX && minY < other.maxY && maxY > other.minY
                && minZ < other.maxZ && maxZ > other.minZ;
    }

    public Vec3 center() {
        return new Vec3((minX + maxX) / 2.0, (minY + maxY) / 2.0, (minZ + maxZ) / 2.0);
    }
}
