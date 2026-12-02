package me.raph.anticheat.update;

/**
 * Immutable block position.
 */
public record BlockPos(int x, int y, int z) {

    /**
     * Center of the block.
     */
    public Vec3 center() {
        return new Vec3(x + 0.5, y + 0.5, z + 0.5);
    }

    /**
     * Distance from {@code point} to the closest point of this block.
     */
    public double distanceTo(Vec3 point) {
        double dx = Math.max(Math.max(x - point.x(), 0.0), point.x() - (x + 1.0));
        double dy = Math.max(Math.max(y - point.y(), 0.0), point.y() - (y + 1.0));
        double dz = Math.max(Math.max(z - point.z(), 0.0), point.z() - (z + 1.0));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
