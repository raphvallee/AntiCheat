package me.raph.anticheat.update;

import org.bukkit.Location;

/**
 * Immutable 3D point. Used in update records instead of the mutable Bukkit {@link Location}.
 */
public record Vec3(double x, double y, double z) {

    public static Vec3 of(Location location) {
        return new Vec3(location.getX(), location.getY(), location.getZ());
    }
}
