package me.raph.anticheat.util;

/**
 * Small pure math helpers. No Bukkit types, so everything here is unit tested.
 */
public final class MathUtil {

    private MathUtil() {
    }

    /**
     * Length of the horizontal vector {@code (x, z)}.
     */
    public static double hypot(double x, double z) {
        return Math.sqrt(x * x + z * z);
    }

    /**
     * Length of the vector {@code (x, y, z)}.
     */
    public static double length(double x, double y, double z) {
        return Math.sqrt(x * x + y * y + z * z);
    }

    public static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    /**
     * Distance from point {@code p} to the closest point of the box. 0 when the point is inside the box.
     */
    public static double distanceToBox(double px, double py, double pz,
                                       double minX, double minY, double minZ,
                                       double maxX, double maxY, double maxZ) {
        double dx = px - clamp(px, minX, maxX);
        double dy = py - clamp(py, minY, maxY);
        double dz = pz - clamp(pz, minZ, maxZ);
        return length(dx, dy, dz);
    }

    /**
     * Greatest common divisor of two positive decimals, within {@code 1e-4}. Used to recover the mouse
     * sensitivity step from rotation changes.
     */
    public static double gcd(double a, double b) {
        double x = Math.abs(a);
        double y = Math.abs(b);
        if (x < y) {
            double swap = x;
            x = y;
            y = swap;
        }
        // Bounded: decimals never reach exactly zero, the tolerance ends the loop.
        for (int i = 0; i < 64 && y > 1.0E-4; i++) {
            double remainder = x % y;
            x = y;
            y = remainder;
        }
        return x;
    }

    /**
     * Wraps an angle in degrees to -180 (inclusive) to 180 (exclusive).
     */
    public static float wrapDegrees(float degrees) {
        float wrapped = degrees % 360f;
        if (wrapped >= 180f) {
            wrapped -= 360f;
        } else if (wrapped < -180f) {
            wrapped += 360f;
        }
        return wrapped;
    }
}
