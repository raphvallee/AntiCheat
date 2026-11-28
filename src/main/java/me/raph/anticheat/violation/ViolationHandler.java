package me.raph.anticheat.violation;

import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.util.MainThread;
import org.bukkit.plugin.Plugin;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * Single entry point for every violation: alert, then punish (both on the main thread),
 * then append a line to {@code violations.log} on a background thread.
 *
 * <p>Safe to call from any thread.
 */
public final class ViolationHandler {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(ZoneId.systemDefault());
    private static final long SHUTDOWN_TIMEOUT_MS = 2000L;

    private final Plugin plugin;
    private final Supplier<PluginConfig> config;
    private final AlertManager alerts;
    private final PunishmentManager punishments;
    private final ViolationLog log;

    public ViolationHandler(Plugin plugin, Supplier<PluginConfig> config,
                            AlertManager alerts, PunishmentManager punishments) {
        this.plugin = plugin;
        this.config = config;
        this.alerts = alerts;
        this.punishments = punishments;
        this.log = new ViolationLog(plugin.getDataFolder().toPath().resolve("violations.log"), plugin.getSLF4JLogger());
    }

    static String format(Violation v) {
        return String.format(Locale.ROOT, "%s %s (%s) %s%s vl=%.2f %s%n",
                TIME.format(Instant.ofEpochMilli(v.timestamp())),
                v.playerName(),
                v.playerId(),
                v.checkId(),
                v.experimental() ? " [experimental]" : "",
                v.vl(),
                v.debug().replace('\n', ' ').replace('\r', ' '));
    }

    public void handle(Violation violation) {
        MainThread.run(plugin, () -> alerts.alert(violation));
        MainThread.runNextTick(plugin, () -> punishments.handle(violation));
        if (config.get().logToFile()) {
            log.append(format(violation));
        }
    }

    /**
     * Flushes pending log lines. Call from {@code onDisable}.
     */
    public void shutdown() {
        log.close(SHUTDOWN_TIMEOUT_MS);
    }
}
