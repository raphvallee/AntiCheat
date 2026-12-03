package me.raph.anticheat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ServerReloadTest {

    @AfterEach
    void clear() {
        System.clearProperty(ServerReload.PROPERTY);
    }

    @Test
    void firstEnableIsNotAReloadButEveryLaterOneIs() {
        System.clearProperty(ServerReload.PROPERTY);
        assertFalse(ServerReload.detect(), "server start");
        assertTrue(ServerReload.detect(), "first reload");
        assertTrue(ServerReload.detect(), "second reload");
    }
}
