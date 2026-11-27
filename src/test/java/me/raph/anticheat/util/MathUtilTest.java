package me.raph.anticheat.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class MathUtilTest {

    @Test
    void hypot() {
        assertEquals(5.0, MathUtil.hypot(3, 4), 1e-9);
        assertEquals(0.0, MathUtil.hypot(0, 0), 1e-9);
    }

    @Test
    void length() {
        assertEquals(3.0, MathUtil.length(1, 2, 2), 1e-9);
    }

    @Test
    void clamp() {
        assertEquals(1.0, MathUtil.clamp(5, 0, 1), 1e-9);
        assertEquals(0.0, MathUtil.clamp(-5, 0, 1), 1e-9);
        assertEquals(0.5, MathUtil.clamp(0.5, 0, 1), 1e-9);
    }

    @Test
    void distanceToBoxIsZeroInside() {
        assertEquals(0.0, MathUtil.distanceToBox(0.5, 0.5, 0.5, 0, 0, 0, 1, 1, 1), 1e-9);
    }

    @Test
    void distanceToBoxAlongOneAxis() {
        assertEquals(2.0, MathUtil.distanceToBox(3, 0.5, 0.5, 0, 0, 0, 1, 1, 1), 1e-9);
    }

    @Test
    void distanceToBoxFromCorner() {
        // Closest point is the corner (1, 1, 1).
        assertEquals(Math.sqrt(3), MathUtil.distanceToBox(2, 2, 2, 0, 0, 0, 1, 1, 1), 1e-9);
    }
}
