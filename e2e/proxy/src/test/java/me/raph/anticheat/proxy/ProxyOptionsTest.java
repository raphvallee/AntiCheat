package me.raph.anticheat.proxy;

import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class ProxyOptionsTest {

    @Test
    void defaultsSuitATesterInFrontOfTheProvingGround() {
        ProxyOptions options = ProxyOptions.parse(new String[0], 9);
        assertEquals(NetworkProfile.AVERAGE, options.profile());
        assertEquals(25568, options.listenPort());
        assertEquals(new InetSocketAddress("127.0.0.1", 25566), options.upstream());
        assertEquals(9, options.seed());
        assertTrue(options.idleTimeout().isZero());
        assertTrue(options.startupTimeout().isZero());
    }

    @Test
    void theLineCommandLine() {
        ProxyOptions options = ProxyOptions.parse(new String[]{"--profile", "poor", "--listen", "25568",
                "--upstream", "127.0.0.1:25567", "--idle-timeout", "30", "--startup-timeout", "900", "--seed", "-4"},
                9);
        assertEquals(NetworkProfile.POOR, options.profile());
        assertEquals(new InetSocketAddress("127.0.0.1", 25567), options.upstream());
        assertEquals(-4, options.seed());
        assertEquals(Duration.ofSeconds(30), options.idleTimeout());
        assertEquals(Duration.ofMinutes(15), options.startupTimeout());
    }

    @Test
    void badCommandLinesAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> parse("--profile", "dialup"));
        assertThrows(IllegalArgumentException.class, () -> parse("--listen", "25565"));
        assertThrows(IllegalArgumentException.class, () -> parse("--listen", "70000"));
        assertThrows(IllegalArgumentException.class, () -> parse("--upstream", "nohost"));
        assertThrows(IllegalArgumentException.class, () -> parse("--seed"));
        assertThrows(IllegalArgumentException.class, () -> parse("--speed", "1"));
        assertNull(parse("--help"));
    }

    private static ProxyOptions parse(String... args) {
        return ProxyOptions.parse(args, 0);
    }
}
