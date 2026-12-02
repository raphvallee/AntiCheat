package me.raph.anticheat.data.tracker;

import me.raph.anticheat.update.RotationUpdate;
import me.raph.anticheat.util.MathUtil;

import java.util.HashMap;
import java.util.Map;

/**
 * Shared rotation state: turns rotation packets into {@link RotationUpdate}s and estimates the player's mouse
 * sensitivity, the base of most aim checks.
 *
 * <p>The vanilla client turns the mouse movement into rotation in fixed steps that depend on the sensitivity, so
 * every pitch change is a multiple of one small value. The greatest common divisor of consecutive pitch changes
 * recovers that step; the most frequent one over recent rotations is the estimate. Rotations made by a cheat
 * rarely respect it. Main thread only.
 */
public final class RotationTracker {

    /**
     * Rotations kept for the sensitivity estimate.
     */
    static final int SAMPLES = 40;
    /**
     * Rotations needed before an estimate is given.
     */
    static final int MIN_SAMPLES = 15;
    /**
     * Pitch changes this large come from something else than the mouse (teleports, snaps).
     */
    private static final double MAX_SAMPLE_DELTA = 30.0;
    private static final double MIN_SAMPLE_DELTA = 1.0E-4;
    private static final double ROUNDING = 1.0E5;

    private final long[] samples = new long[SAMPLES];
    private int sampleCount;
    private int sampleIndex;
    private double divisor;

    private boolean hasRotation;
    private boolean afterTeleport = true;
    private float yaw;
    private float pitch;
    private float lastDeltaYaw;
    private float lastDeltaPitch;

    /**
     * One rotation packet. The first one (and the first after a teleport) has zero deltas.
     */
    public RotationUpdate process(float newYaw, float newPitch) {
        float deltaYaw = hasRotation ? newYaw - yaw : 0f;
        float deltaPitch = hasRotation ? newPitch - pitch : 0f;
        boolean teleport = afterTeleport || !hasRotation;
        if (!teleport) {
            sample(deltaPitch, lastDeltaPitch);
        }
        RotationUpdate update = new RotationUpdate(newYaw, newPitch, deltaYaw, deltaPitch, lastDeltaYaw,
                lastDeltaPitch, divisor, teleport);
        yaw = newYaw;
        pitch = newPitch;
        lastDeltaYaw = deltaYaw;
        lastDeltaPitch = deltaPitch;
        hasRotation = true;
        afterTeleport = false;
        return update;
    }

    private void sample(double delta, double lastDelta) {
        double a = Math.abs(delta);
        double b = Math.abs(lastDelta);
        if (a < MIN_SAMPLE_DELTA || b < MIN_SAMPLE_DELTA || a > MAX_SAMPLE_DELTA || b > MAX_SAMPLE_DELTA) {
            return;
        }
        double gcd = MathUtil.gcd(a, b);
        if (gcd < MIN_SAMPLE_DELTA) {
            return;
        }
        samples[sampleIndex] = Math.round(gcd * ROUNDING);
        sampleIndex = (sampleIndex + 1) % SAMPLES;
        sampleCount = Math.min(SAMPLES, sampleCount + 1);
        if (sampleCount >= MIN_SAMPLES) {
            divisor = mode() / ROUNDING;
        }
    }

    private long mode() {
        Map<Long, Integer> counts = new HashMap<>();
        long best = 0L;
        int bestCount = 0;
        for (int i = 0; i < sampleCount; i++) {
            int count = counts.merge(samples[i], 1, Integer::sum);
            if (count > bestCount) {
                bestCount = count;
                best = samples[i];
            }
        }
        return best;
    }

    /**
     * The server moved the camera: the next rotation is not a mouse movement.
     */
    public void onTeleport() {
        afterTeleport = true;
    }

    /**
     * Estimated pitch step of the mouse, 0 until enough rotations were seen.
     */
    public double sensitivityDivisor() {
        return divisor;
    }

    public float yaw() {
        return yaw;
    }

    public float pitch() {
        return pitch;
    }
}
