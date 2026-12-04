package me.raph.anticheat.capture;

import com.github.retrooper.packetevents.PacketEvents;
import me.raph.anticheat.api.AntiCheatApi;
import me.raph.anticheat.config.CaptureConfig;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.server.BukkitServerView;
import me.raph.anticheat.server.TraceSink;
import me.raph.anticheat.util.MainThread;
import me.raph.anticheat.violation.AlertManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * The flight recorder: decides who is recorded as they join, and what happens to the recording when they leave.
 *
 * <p>With {@code capture.sessions} on (a test server), bots named in {@code capture.bots} are recorded at once, real
 * players only after they confirmed the consent dialog ({@link ConsentListener}). A recording is kept only if
 * something was held against the player (see {@link me.raph.anticheat.server.Outcome.Kind#isTrigger()}); staff with
 * alerts on are told about each kept one.
 */
public final class CaptureManager implements PlayerDataManager.JoinHook {

    /**
     * How long a consent answer waits for its join (the player may disconnect in between).
     */
    static final long CONSENT_VALID_MS = 5L * 60L * 1000L;

    private final Plugin plugin;
    private final Logger logger;
    private final Supplier<PluginConfig> config;
    private final Supplier<String> configYaml;
    private final PlayerDataManager dataManager;
    private final AlertManager alerts;
    private final TraceStore store;
    private final Map<UUID, Consent> consents = new ConcurrentHashMap<>();
    /**
     * Running recordings by player. Main thread only.
     */
    private final Map<UUID, Recording> active = new ConcurrentHashMap<>();

    public CaptureManager(Plugin plugin, Supplier<PluginConfig> config, Supplier<String> configYaml,
                          PlayerDataManager dataManager, AlertManager alerts, Path root) {
        this.plugin = plugin;
        this.logger = plugin.getSLF4JLogger();
        this.config = config;
        this.configYaml = configYaml;
        this.dataManager = dataManager;
        this.alerts = alerts;
        this.store = new TraceStore(root, logger);
    }

    /**
     * What a real player answered in the consent dialog.
     *
     * @param accepted whether they agreed to be recorded
     * @param millis   when they answered
     * @param text     the text they were shown
     * @param brand    the client brand reported at that time
     */
    public record Consent(boolean accepted, long millis, String text, @Nullable String brand) {
    }

    /**
     * Recovers traces left by a crash and applies the storage caps. Call before any player is recorded.
     */
    public void start() {
        CaptureConfig capture = config.get().capture();
        store.recover(capture.trimAfterSeconds() * 1000L).thenAccept(kept -> {
            for (Path file : kept) {
                logger.warn("Recovered the trace {} left by a crash: it holds a trigger", file.getFileName());
            }
            CaptureConfig now = config.get().capture();
            store.enforceCaps(now.maxTotalMegabytes(), now.maxAgeDays());
        });
    }

    /**
     * Stores a consent answer until the player's join. Any thread.
     */
    public void consent(UUID player, Consent consent) {
        long now = System.currentTimeMillis();
        consents.values().removeIf(old -> now - old.millis() > CONSENT_VALID_MS);
        consents.put(player, consent);
    }

    // ---------------------------------------------------------------- join

    @Override
    public @Nullable TraceSink sinkFor(Player player) {
        UUID uuid = player.getUniqueId();
        Recording previous = active.get(uuid);
        if (previous != null) {
            previous.end("rejoined");
        }
        Consent consent = consents.remove(uuid);
        CaptureConfig capture = config.get().capture();
        if (!capture.sessions()) {
            return null;
        }
        String name = player.getName();
        String brand = player.getClientBrandName();
        String source;
        List<String> labels = new ArrayList<>();
        TraceHeader.Attestation attestation = null;
        if (capture.isBot(name)) {
            source = TraceHeader.SOURCE_BOT;
            labels.add(TraceHeader.LABEL_BOT);
        } else {
            if (consent == null || System.currentTimeMillis() - consent.millis() > CONSENT_VALID_MS) {
                player.sendMessage(Component.text("You are not recorded: you were not asked for consent this time"
                        + " (rejoin to be asked).", NamedTextColor.GRAY));
                return null;
            }
            if (!consent.accepted()) {
                player.sendMessage(Component.text("You are not recorded. Rejoin to be asked again.",
                        NamedTextColor.GRAY));
                return null;
            }
            boolean vanilla = isVanilla(brand);
            if (!vanilla && !capture.allowNonVanillaBrand()) {
                player.sendMessage(Component.text("You are not recorded: this server only records vanilla clients,"
                        + " and yours reported '" + brand + "'.", NamedTextColor.GRAY));
                return null;
            }
            source = TraceHeader.SOURCE_SESSION;
            labels.add(vanilla ? TraceHeader.LABEL_VANILLA : TraceHeader.LABEL_MODDED);
            attestation = new TraceHeader.Attestation(consent.millis(), consent.text(), consent.brand());
        }

        long now = System.currentTimeMillis();
        boolean nearMisses = capture.keepOn() == CaptureConfig.KeepOn.FLAGS_AND_NEAR_MISSES;
        TraceHeader header = new TraceHeader(TraceFormat.VERSION, plugin.getPluginMeta().getVersion(),
                plugin.getServer().getVersion(), plugin.getServer().getMinecraftVersion(), serverProtocol(),
                clientProtocol(player), uuid, name, brand, source, labels, attestation,
                capture.keepOn().name().toLowerCase(Locale.ROOT).replace('_', '-'), nearMisses, configYaml.get(),
                dataManager.isPredictionAvailable(), TraceHeader.DEFAULT_REDACTIONS, now, 0L, null, Map.of(),
                List.of());
        String baseName = TraceStore.baseName(now, name, UUID.randomUUID().toString().substring(0, 8));
        Recording recording = new Recording(store, logger, baseName, header, nearMisses,
                capture.trimAfterSeconds() * 1000L, this::ended);
        active.put(uuid, recording);
        if (!capture.isBot(name)) {
            player.sendMessage(Component.text("You are being recorded to find anticheat false positives. Play"
                    + " normally.", NamedTextColor.YELLOW));
        }
        logger.info("Recording {} ({})", name, String.join(", ", labels));
        return recording;
    }

    static boolean isVanilla(@Nullable String brand) {
        return brand != null && brand.equalsIgnoreCase("vanilla");
    }

    private static int serverProtocol() {
        try {
            return PacketEvents.getAPI().getServerManager().getVersion().getProtocolVersion();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static int clientProtocol(Player player) {
        try {
            return PacketEvents.getAPI().getPlayerManager().getClientVersion(player).getProtocolVersion();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    // ---------------------------------------------------------------- end

    /**
     * Ends the recording of a player early, with the same keep rule as a quit. Main thread.
     *
     * @return false when the player was not recorded
     */
    public boolean stop(UUID player) {
        Recording recording = active.get(player);
        if (recording == null) {
            return false;
        }
        PlayerData data = dataManager.get(player);
        if (data != null && data.server() instanceof BukkitServerView view && view.sink() == recording) {
            view.setSink(null);
        }
        recording.end("stopped");
        return true;
    }

    private void ended(Recording recording) {
        active.remove(recording.player(), recording);
        TraceStore.Finish finish = recording.finish();
        store.finish(finish).whenComplete((result, error) -> {
            if (error != null) {
                logger.error("Could not finish the trace of {}", recording.playerName(), error);
                return;
            }
            if (result.kept() == null) {
                if (result.error() == null) {
                    logger.info("Recording of {} ended ({}): nothing flagged, deleted", recording.playerName(),
                            finish.header().endReason());
                }
                return;
            }
            String file = result.kept().getFileName().toString();
            logger.info("Kept the trace {} of {}: {}", file, recording.playerName(),
                    describe(finish.header().outcomes()));
            CaptureConfig capture = config.get().capture();
            store.enforceCaps(capture.maxTotalMegabytes(), capture.maxAgeDays());
            MainThread.run(plugin, () -> alerts.notifyStaff(Component.text("[AC] ", NamedTextColor.DARK_RED)
                    .append(Component.text("Kept a trace of " + recording.playerName() + ": ", NamedTextColor.GOLD))
                    .append(Component.text(describe(finish.header().outcomes()), NamedTextColor.GRAY))
                    .append(Component.text(" " + file, NamedTextColor.DARK_GRAY))
                    .hoverEvent(HoverEvent.showText(Component.text("Click to list kept traces")))
                    .clickEvent(ClickEvent.runCommand("/ac traces"))));
        });
    }

    /**
     * {@code FLAG SpeedA x2, SETBACK x1}: the triggers of a header's outcome counts.
     */
    static String describe(Map<String, Integer> outcomes) {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : outcomes.entrySet()) {
            if (!entry.getKey().startsWith("SUPPRESSED")) {
                parts.add(entry.getKey() + " x" + entry.getValue());
            }
        }
        return parts.isEmpty() ? "no trigger" : String.join(", ", parts);
    }

    /**
     * Ends every recording still running (each with the keep rule), then writes everything queued. Main thread, at
     * shutdown, after the player data was cleared.
     */
    public void close() {
        for (Recording recording : List.copyOf(active.values())) {
            recording.end("shutdown");
        }
        store.close(10_000L);
    }

    // ---------------------------------------------------------------- notes, labels, witnesses

    /**
     * Writes a note into the recording of {@code player}. Main thread.
     *
     * @return false when the player is not recorded
     */
    public boolean note(UUID player, String kind, String text) {
        Recording recording = active.get(player);
        return recording != null && recording.note(kind, text, System.currentTimeMillis());
    }

    /**
     * Adds a label to the recording of {@code player}. Main thread.
     *
     * @return false when the player is not recorded
     */
    public boolean label(UUID player, String label) {
        Recording recording = active.get(player);
        return recording != null && recording.label(label);
    }

    /**
     * Another anticheat flagged {@code player}: noted at most once a second per check, and the recording labelled
     * so it is never taken for proof of vanilla play. Main thread.
     */
    public void witness(UUID player, String anticheat, String check, double vl, String verbose) {
        Recording recording = active.get(player);
        if (recording == null) {
            return;
        }
        if (anticheat.equalsIgnoreCase("grim")) {
            recording.label(AntiCheatApi.LABEL_GRIM_FLAGGED);
        }
        String text = String.format(Locale.ROOT, "%s %s vl=%.2f %s", anticheat, check, vl, verbose).strip();
        recording.noteThrottled(anticheat + "/" + check, 1000L, AntiCheatApi.NOTE_WITNESS,
                text, System.currentTimeMillis());
    }

    /**
     * Where the recording of {@code player} is kept if it ends with a trigger; {@code null} when not recorded.
     */
    public @Nullable Path keptTrace(UUID player) {
        Recording recording = active.get(player);
        return recording == null ? null : store.inboxFor(recording.baseName());
    }

    // ---------------------------------------------------------------- queries

    public Collection<Recording> recordings() {
        return Collections.unmodifiableCollection(active.values());
    }

    public @Nullable Recording recording(UUID player) {
        return active.get(player);
    }

    public TraceStore store() {
        return store;
    }
}
