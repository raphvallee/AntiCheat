package me.raph.anticheat.violation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.helpers.NOPLogger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ViolationLogTest {

    @TempDir
    Path dir;

    @Test
    void writesLinesInOrderAndFlushesOnClose() throws IOException {
        Path file = dir.resolve("violations.log");
        ViolationLog log = new ViolationLog(file, NOPLogger.NOP_LOGGER);
        log.append("a\n");
        log.append("b\n");
        log.close(5000);
        assertEquals(List.of("a", "b"), Files.readAllLines(file));
    }

    @Test
    void appendAfterCloseIsIgnored() throws IOException {
        Path file = dir.resolve("violations.log");
        ViolationLog log = new ViolationLog(file, NOPLogger.NOP_LOGGER);
        log.append("a\n");
        log.close(5000);
        log.append("late\n");
        assertEquals(List.of("a"), Files.readAllLines(file));
    }

    @Test
    void rotatesWhenTheFileGetsTooBig() throws IOException {
        Path file = dir.resolve("violations.log");
        ViolationLog log = new ViolationLog(file, NOPLogger.NOP_LOGGER, 10);
        for (int i = 0; i < 5; i++) {
            log.append("line-" + i + "\n");
        }
        log.close(5000);
        assertEquals(List.of("line-4"), Files.readAllLines(file));
        assertEquals(List.of("line-2", "line-3"), Files.readAllLines(dir.resolve("violations.log.1")));
        assertEquals(List.of("line-0", "line-1"), Files.readAllLines(dir.resolve("violations.log.2")));
        assertFalse(Files.exists(dir.resolve("violations.log.4")));
    }

    @Test
    void keepsAtMostTheConfiguredNumberOfOldFiles() throws IOException {
        Path file = dir.resolve("violations.log");
        ViolationLog log = new ViolationLog(file, NOPLogger.NOP_LOGGER, 1);
        for (int i = 0; i < ViolationLog.KEPT_FILES + 3; i++) {
            log.append("x" + i + "\n");
        }
        log.close(5000);
        assertTrue(Files.exists(dir.resolve("violations.log." + ViolationLog.KEPT_FILES)));
        assertFalse(Files.exists(dir.resolve("violations.log." + (ViolationLog.KEPT_FILES + 1))));
    }

    @Test
    void formatKeepsOneLinePerViolation() {
        Violation v = new Violation(java.util.UUID.randomUUID(), "Steve", "SpeedA",
                me.raph.anticheat.check.CheckCategory.MOVEMENT, true, 1, 2, "a\nb\rc", 0L);
        String line = ViolationHandler.format(v);
        assertTrue(line.endsWith(System.lineSeparator()));
        assertEquals(1, line.strip().lines().count());
        assertTrue(line.contains("SpeedA [experimental] vl=2.00 a b c"));
    }
}
