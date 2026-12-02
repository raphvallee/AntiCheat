package me.raph.anticheat.update;

import org.bukkit.Location;

/**
 * Immutable 3D point. Used in update records instead of the mutable Bukkit {@link Location}.
 */
public record Vec3(double x, double y, double z) {

    public static Vec3 of(Location location) {
        return new Vec3(location.getX(), location.getY(), location.getZ());
    }

    public Vec3 add(double dx, double dy, double dz) {
        return new Vec3(x + dx, y + dy, z + dz);
    }

    public Vec3 subtract(Vec3 other) {
        return new Vec3(x - other.x, y - other.y, z - other.z);
    }

    public double distance(Vec3 other) {
        return Math.sqrt(distanceSquared(other));
    }

    public double distanceSquared(Vec3 other) {
        double dx = x - other.x;
        double dy = y - other.y;
        double dz = z - other.z;
        return dx * dx + dy * dy + dz * dz;
    }

    public double length() {
        return Math.sqrt(x * x + y * y + z * z);
    }

    public double horizontalLength() {
        return Math.sqrt(x * x + z * z);
    }

    /**
     * Whether every component is a finite number (not NaN, not infinite).
     */
    public boolean isFinite() {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
    }
}
