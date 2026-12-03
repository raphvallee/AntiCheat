package me.raph.anticheat.integration.grim;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class GrimBuildTest {

    @TempDir
    Path dir;

    private Path file(String content) throws IOException {
        return Files.writeString(dir.resolve("grim.jar"), content, StandardCharsets.UTF_8);
    }

    @Test
    void devBuildsAreNotSupported() throws IOException {
        String reason = GrimBuild.unsupportedReason("2.3.75-f319e16", file("anything"));
        assertNotNull(reason);
        assertTrue(reason.contains("2.3.74"), reason);
    }

    @Test
    void supportedVersionWithAnotherJarIsNotSupported() throws IOException {
        String reason = GrimBuild.unsupportedReason("2.3.74", file("a self compiled 2.3.74"));
        assertNotNull(reason);
        assertTrue(reason.contains("SHA-512"), reason);
    }

    @Test
    void missingJarIsReportedNotThrown() {
        assertNotNull(GrimBuild.unsupportedReason("2.3.74", dir.resolve("missing.jar")));
    }

    @Test
    void sha512MatchesTheStandardTestVector() throws IOException {
        // FIPS 180-2 test vector for "abc".
        assertEquals("ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd"
                + "454d4423643ce80e2a9ac94fa54ca49f", GrimBuild.sha512(file("abc")));
    }

    @Test
    void everySupportedHashIsAFullSha512() {
        GrimBuild.SUPPORTED.values().forEach(hash -> assertTrue(hash.matches("[0-9a-f]{128}"), hash));
    }
}
