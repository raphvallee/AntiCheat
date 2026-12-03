package me.raph.anticheat.integration.grim;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;

/**
 * The GrimAC releases the bridge supports. Grim's internals change without notice, even between builds of one
 * version, so the bridge reads them only from an official release it was written and tested against: the version
 * must match and the jar must be byte for byte the one Grim published (its SHA-512 on Modrinth). Any other build,
 * including Grim's dev builds ({@code 2.3.75-f319e16}) and self compiled jars, leaves the movement data off.
 *
 * <p>Names no Grim type: safe to load without Grim. To support a new release, compile against it
 * ({@code grimac} in {@code gradle/libs.versions.toml}), check every field {@code GrimInternals} reads, test it,
 * then add its version and SHA-512 here.
 */
final class GrimBuild {

    /**
     * Version (from Grim's {@code plugin.yml}) to the SHA-512 of the official jar.
     *
     * <p>Older releases cannot be added: tested on 2026-12-02, GrimAC 2.3.73 and 2.3.72 do not run on a 26.3 server
     * (their bundled PacketEvents fails to load, so Grim handles no packet), and every earlier release predates
     * 26.3 further. They also lack the typed event channels the bridge subscribes through (2.3.74 added them).
     */
    static final Map<String, String> SUPPORTED = Map.of(
            // grimac-bukkit-2.3.74.jar, https://modrinth.com/plugin/grimac/version/baDrVvfo
            "2.3.74", "3ac8793dccccc05b6ed671cdaea0fdc3309240ceb9fd6d6dee1c35a6aa8ea58be95e0e929278e56a604a6ce3dd1db4ac"
                    + "882510d473b09a91e9635fdb934b424a");

    private GrimBuild() {
    }

    /**
     * Whether {@code version} is supported and {@code jar} is its official build.
     *
     * @return why it is not supported, or {@code null} when it is
     */
    static @Nullable String unsupportedReason(String version, Path jar) {
        String expected = SUPPORTED.get(version);
        if (expected == null) {
            return "GrimAC " + version + " is not a supported release (supported: "
                    + String.join(", ", SUPPORTED.keySet()) + ")";
        }
        String actual;
        try {
            actual = sha512(jar);
        } catch (IOException e) {
            return "Could not read the GrimAC jar " + jar + ": " + e.getMessage();
        }
        if (!expected.equalsIgnoreCase(actual)) {
            return "The GrimAC " + version + " jar is not the official build (SHA-512 differs)";
        }
        return null;
    }

    static String sha512(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-512");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every JVM provides SHA-512", e);
        }
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[1 << 16];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
