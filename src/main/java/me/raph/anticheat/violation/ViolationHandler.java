package me.raph.anticheat.violation;

import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.util.MainThread;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Single entry point for every violation: alert, then punish (both on the main thread),
 * then append a line to {@code violations.log} on a background thread.
 *
 * <p>Safe to call from any thread.
 */
public final class ViolationHandler {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(ZoneId.systemDefault());

    private final Plugin plugin;
    private final Supplier<PluginConfig> config;
    private final AlertManager alerts;
    private final PunishmentManager punishments;
    private final Path logFile;
    // One thread, so log lines keep their order.
    private final ExecutorService logWriter = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "AntiCheat-ViolationLog");
        thread.setDaemon(true);
        return thread;
    });

    public ViolationHandler(Plugin plugin, Supplier<PluginConfig> config,
                            AlertManager alerts, PunishmentManager punishments) {
        this.plugin = plugin;
        this.config = config;
        this.alerts = alerts;
        this.punishments = punishments;
        this.logFile = plugin.getDataFolder().toPath().resolve("violations.log");
    }

    public void handle(Violation violation) {
        MainThread.run(plugin, () -> {
            alerts.alert(violation);
            punishments.handle(violation);
        });
        if (config.get().logToFile()) {
            try {
                logWriter.execute(() -> append(violation));
            } catch (RejectedExecutionException ignored) {
                // Shutting down.
            }
        }
    }

    /**
     * Flushes pending log lines. Call from {@code onDisable}.
     */
    public void shutdown() {
        logWriter.shutdown();
        try {
            if (!logWriter.awaitTermination(5, TimeUnit.SECONDS)) {
                plugin.getSLF4JLogger().warn("Some violation log lines were not written before shutdown");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void append(Violation v) {
        String line = String.format(Locale.ROOT, "%s %s (%s) %s%s vl=%.2f %s%n",
                TIME.format(Instant.ofEpochMilli(v.timestamp())),
                v.playerName(),
                v.playerId(),
                v.checkId(),
                v.experimental() ? " [experimental]" : "",
                v.vl(),
                v.debug().replace('\n', ' ').replace('\r', ' '));
        try {
            Files.createDirectories(logFile.getParent());
            Files.writeString(logFile, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            plugin.getSLF4JLogger().error("Could not write to {}", logFile, e);
        }
    }
}
