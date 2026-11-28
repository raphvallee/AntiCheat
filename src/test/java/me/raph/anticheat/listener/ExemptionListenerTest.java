package me.raph.anticheat.listener;

import org.junit.jupiter.api.Test;

import static me.raph.anticheat.listener.ExemptionListener.VELOCITY_MAX_MS;
import static me.raph.anticheat.listener.ExemptionListener.VELOCITY_MIN_MS;
import static me.raph.anticheat.listener.ExemptionListener.velocityExemptMillis;
import static org.junit.jupiter.api.Assertions.*;

class ExemptionListenerTest {

    @Test
    void tinyVelocityGetsTheMinimum() {
        assertEquals(VELOCITY_MIN_MS, velocityExemptMillis(0, 0, 0, 0));
    }

    @Test
    void normalKnockbackIsWellUnderASecondPlusPing() {
        long millis = velocityExemptMillis(0.4, 0.36, 0.0, 0);
        assertTrue(millis > VELOCITY_MIN_MS && millis < 1000, String.valueOf(millis));
        assertEquals(millis + 100, velocityExemptMillis(0.4, 0.36, 0.0, 100), "latency is added");
    }

    @Test
    void biggerVelocityLastsLonger() {
        assertTrue(velocityExemptMillis(0.0, 1.5, 0.0, 0) > velocityExemptMillis(0.0, 0.4, 0.0, 0));
        assertTrue(velocityExemptMillis(2.0, 0.0, 0.0, 0) > velocityExemptMillis(0.4, 0.0, 0.0, 0));
    }

    @Test
    void hugeVelocityAndPingAreCapped() {
        assertEquals(VELOCITY_MAX_MS, velocityExemptMillis(50, 50, 50, 10_000));
    }

    @Test
    void negativePingIsIgnored() {
        assertEquals(velocityExemptMillis(0.4, 0.36, 0, 0), velocityExemptMillis(0.4, 0.36, 0, -1));
    }
}
