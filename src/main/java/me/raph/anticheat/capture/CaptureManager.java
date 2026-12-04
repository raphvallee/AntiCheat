package me.raph.anticheat.capture;

import com.github.retrooper.packetevents.PacketEvents;
import me.raph.anticheat.Permissions;
import me.raph.anticheat.api.AntiCheatApi;
import me.raph.anticheat.api.WitnessEvent;
import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.config.CaptureConfig;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.ExemptType;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.server.BukkitServerView;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.server.TraceSink;
import me.raph.anticheat.util.MainThread;
import me.raph.anticheat.violation.AlertManager;
import me.raph.anticheat.violation.Violation;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * The flight recorder: decides who is recorded as they join, and what happens to the recording when they leave.
 *
 * <p>With {@code capture.sessions} on (a test server), bots named in {@code capture.bots} are recorded at once, real
 * players only after they confirmed the consent dialog ({@link ConsentListener}). A recording is kept only if
 * something was held against the player (see {@link me.raph.anticheat.server.Outcome.Kind#isTrigger()}); staff with
 * alerts on are told about each kept one.
 *
 * <p>Outside sessions, players can have a {@link RollingBuffer} instead: staff watching them ({@code /ac watch}), or
 * everyone with {@code capture.buffers.background-seconds}. A buffer is saved only on demand: a vouch, the
 * {@code [FP]} button on an alert, a punishment.
 */
public final class CaptureManager implements PlayerDataManager.JoinHook {

    /**
     * How long a consent answer waits for its join (the player may disconnect in between).
     */
    static final long CONSENT_VALID_MS = 5L * 60L * 1000L;
    /**
     * How much play before a flag the {@code [FP]} button saves.
     */
    static final long FALSE_POSITIVE_CONTEXT_MS = 30_000L;
    private static final long MB = 1024L * 1024L;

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
    /**
     * Rolling buffers by player. Main thread only.
     */
    private final Map<UUID, RollingBuffer> buffers = new ConcurrentHashMap<>();
    /**
     * When a punishment last saved a window, per player: several commands of one threshold save once.
     */
    private final Map<UUID, Long> lastPunishSave = new ConcurrentHashMap<>();
    private volatile @Nullable Keyframes keyframes;
    private long lastBufferCapWarning;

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
        if (plugin.isEnabled()) {
            plugin.getServer().getScheduler().runTaskTimer(plugin, this::enforceBufferCap, 100L, 100L);
        }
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
        RollingBuffer previousBuffer = buffers.get(uuid);
        if (previousBuffer != null) {
            previousBuffer.end("rejoined");
        }
        Consent consent = consents.remove(uuid);
        CaptureConfig capture = config.get().capture();
        if (!capture.sessions()) {
            return backgroundBuffer(player, capture);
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
                List.of(), null);
        String baseName = TraceStore.baseName(now, name, UUID.randomUUID().toString().substring(0, 8));
        Recording recording = new Recording(store, logger, baseName, header, nearMisses,
                capture.trimAfterSeconds() * 1000L, this::ended);
        active.put(uuid, recording);
        if (capture.isBot(name) && capture.keepBotSessions()) {
            recording.keepWhole();
        }
        if (!capture.isBot(name)) {
            player.sendMessage(Component.text("You are being recorded to find anticheat false positives. Play"
                    + " normally.", NamedTextColor.YELLOW));
        }
        logger.info("Recording {} ({})", name, String.join(", ", labels));
        return recording;
    }

    /**
     * {@code 4m05s}: a short duration for messages.
     */
    static String duration(long millis) {
        long seconds = Math.max(0L, millis) / 1000L;
        return String.format(Locale.ROOT, "%dm%02ds", seconds / 60L, seconds % 60L);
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
        for (RollingBuffer buffer : List.copyOf(buffers.values())) {
            buffer.end("shutdown");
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
        if (recording != null) {
            return recording.note(kind, text, System.currentTimeMillis());
        }
        RollingBuffer buffer = buffers.get(player);
        return buffer != null && buffer.note(kind, text, System.currentTimeMillis());
    }

    /**
     * The largest offset Grim's prediction gave a player since the last call, -1 for none. Main thread.
     */
    public double takePredictionOffset(UUID player) {
        PlayerData data = dataManager.get(player);
        return data == null ? -1.0 : data.takeMaxPredictionOffset();
    }

    /**
     * The exemptions running for a player right now, by name; empty when they have no data. Main thread.
     */
    public Set<String> exemptions(UUID player) {
        PlayerData data = dataManager.get(player);
        if (data == null) {
            return Set.of();
        }
        Set<String> names = new TreeSet<>();
        for (ExemptType type : data.exemptions().active()) {
            names.add(type.name());
        }
        return names;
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
        boolean grim = anticheat.equalsIgnoreCase("grim");
        String text = String.format(Locale.ROOT, "%s %s vl=%.2f %s", anticheat, check, vl, verbose).strip();
        long now = System.currentTimeMillis();
        Player online = plugin.getServer().getPlayer(player);
        if (online != null) {
            plugin.getServer().getPluginManager().callEvent(new WitnessEvent(online, anticheat, check, vl));
        }
        RollingBuffer buffer = buffers.get(player);
        if (buffer != null) {
            buffer.witness(anticheat + "/" + check, grim, check, text, now);
        }
        Recording recording = active.get(player);
        if (recording == null) {
            return;
        }
        if (grim) {
            recording.label(AntiCheatApi.LABEL_GRIM_FLAGGED);
        }
        recording.noteThrottled(anticheat + "/" + check, 1000L, AntiCheatApi.NOTE_WITNESS, text, now);
    }

    /**
     * Where the recording of {@code player} is kept if it ends with a trigger; {@code null} when not recorded.
     */
    public @Nullable Path keptTrace(UUID player) {
        Recording recording = active.get(player);
        return recording == null ? null : store.inboxFor(recording.baseName());
    }

    // ---------------------------------------------------------------- rolling buffers

    /**
     * Set once the packet dispatcher exists: buffers need it for their keyframes, so none starts before.
     */
    public void setKeyframes(Keyframes keyframes) {
        this.keyframes = keyframes;
    }

    private @Nullable RollingBuffer backgroundBuffer(Player player, CaptureConfig capture) {
        int seconds = capture.buffers().backgroundSeconds();
        if (seconds <= 0 || keyframes == null) {
            return null;
        }
        return newBuffer(player.getUniqueId(), player.getName(), seconds * 1000L, capture);
    }

    private RollingBuffer newBuffer(UUID uuid, String name, long keepMillis, CaptureConfig capture) {
        CaptureConfig.Buffers settings = capture.buffers();
        boolean nearMisses = capture.keepOn() == CaptureConfig.KeepOn.FLAGS_AND_NEAR_MISSES;
        RollingBuffer buffer = new RollingBuffer(uuid, name, nearMisses, keepMillis,
                settings.keyframeSeconds() * 1000L, settings.maxPlayerMegabytes() * MB, keyframeSource(uuid),
                configYaml, logger, ended -> buffers.remove(ended.player(), ended));
        buffers.put(uuid, buffer);
        return buffer;
    }

    private RollingBuffer.KeyframeSource keyframeSource(UUID uuid) {
        return new RollingBuffer.KeyframeSource() {
            @Override
            public byte[] keyframe() throws IOException {
                PlayerData data = dataManager.get(uuid);
                Keyframes builder = keyframes;
                if (data == null || builder == null) {
                    throw new IOException("the player has no data");
                }
                return builder.build(data);
            }

            @Override
            public List<ServerEvent> resync() {
                PlayerData data = dataManager.get(uuid);
                if (data == null) {
                    throw new IllegalStateException("the player has no data");
                }
                return data.vlResync();
            }
        };
    }

    private long backgroundMillis() {
        return config.get().capture().buffers().backgroundSeconds() * 1000L;
    }

    /**
     * What {@link #watch} did.
     */
    public enum WatchResult {
        /**
         * A buffer started: windows can reach back to now, then as far as asked.
         */
        STARTED,
        /**
         * The player already had a buffer: it now keeps at least as long as asked.
         */
        EXTENDED,
        /**
         * The player has no data (not online, or not tracked).
         */
        NOT_TRACKED,
        /**
         * The player is recorded from the join (session mode): there is nothing to add.
         */
        RECORDED,
        /**
         * Buffers cannot start yet (the plugin is still enabling).
         */
        UNAVAILABLE
    }

    /**
     * Keeps the last {@code minutes} of a player in memory, so a vouch can save them. Main thread.
     */
    public WatchResult watch(UUID player, int minutes) {
        PlayerData data = dataManager.get(player);
        if (data == null || !(data.server() instanceof BukkitServerView view)) {
            return WatchResult.NOT_TRACKED;
        }
        if (active.containsKey(player)) {
            return WatchResult.RECORDED;
        }
        if (keyframes == null) {
            return WatchResult.UNAVAILABLE;
        }
        long keep = Math.max(minutes * 60_000L, backgroundMillis());
        RollingBuffer buffer = buffers.get(player);
        if (buffer != null) {
            buffer.setWatched(true);
            buffer.keep(Math.max(keep, buffer.keepMillis()));
            return WatchResult.EXTENDED;
        }
        buffer = newBuffer(player, data.name(), keep, config.get().capture());
        buffer.setWatched(true);
        view.setSink(buffer);
        logger.info("Watching {}: their last {} minutes are kept in memory", data.name(), minutes);
        return WatchResult.STARTED;
    }

    /**
     * Stops watching a player: their buffer goes, or shrinks back to {@code background-seconds}. Main thread.
     *
     * @return false when they were not watched
     */
    public boolean unwatch(UUID player) {
        RollingBuffer buffer = buffers.get(player);
        if (buffer == null || !buffer.isWatched()) {
            return false;
        }
        buffer.setWatched(false);
        long background = backgroundMillis();
        if (background > 0L) {
            buffer.keep(background);
            return true;
        }
        PlayerData data = dataManager.get(player);
        if (data != null && data.server() instanceof BukkitServerView view && view.sink() == buffer) {
            view.setSink(null);
        }
        buffer.end("unwatched");
        return true;
    }

    /**
     * What a save did.
     *
     * @param saved   whether a window is being written
     * @param message for whoever asked
     * @param file    the window's file once written, {@code null} when nothing is saved
     */
    public record SaveResult(boolean saved, String message, @Nullable CompletableFuture<Path> file) {

        static SaveResult refused(String message) {
            return new SaveResult(false, message, null);
        }
    }

    /**
     * Staff vouch that a player plays legit: if something triggered in their last {@code minutes}, the window is
     * saved as {@code staff-vouched}, with who vouched and their note. Refused automatically (saved as
     * {@code suspect}) when Grim or a protocol check flagged in it. Main thread.
     */
    public SaveResult vouch(UUID player, int minutes, @Nullable String note, String by) {
        RollingBuffer buffer = buffers.get(player);
        if (buffer == null) {
            return SaveResult.refused(noBuffer(player));
        }
        long now = System.currentTimeMillis();
        long from = now - minutes * 60_000L;
        TraceStats stats = new TraceStats(buffer.nearMisses());
        long first = Long.MAX_VALUE;
        for (Outcome outcome : buffer.outcomes()) {
            if (outcome.millis() >= from && stats.isTrigger(outcome)) {
                stats.outcome(outcome);
                first = Math.min(first, outcome.millis());
            }
        }
        if (stats.triggerCount() == 0) {
            return SaveResult.refused("Nothing flagged " + buffer.playerName() + " in the last " + minutes
                    + " minutes: nothing saved.");
        }
        RollingBuffer.Snapshot snapshot = buffer.snapshot(Math.min(from, first));
        if (snapshot == null) {
            return SaveResult.refused(noBuffer(player));
        }
        String rejected = rejection(player, snapshot);
        TraceHeader.Window window = new TraceHeader.Window(snapshot.startMillis(), snapshot.warmupMillis(),
                TraceHeader.Window.VOUCH, by, note, 0L, rejected);
        return save(buffer, snapshot, window, rejected == null ? TraceHeader.LABEL_VOUCHED : TraceHeader.LABEL_SUSPECT);
    }

    /**
     * The {@code [FP]} button of an alert: saves the window around that flag as {@code reported-fp}, whatever else
     * it holds. Main thread.
     */
    public SaveResult reportFalsePositive(UUID player, String check, long flagMillis, String by) {
        RollingBuffer buffer = buffers.get(player);
        if (buffer == null) {
            return SaveResult.refused(noBuffer(player));
        }
        if (flagMillis < buffer.oldestMillis()) {
            return SaveResult.refused("That flag is no longer in the buffer of " + buffer.playerName() + ".");
        }
        RollingBuffer.Snapshot snapshot = buffer.snapshot(flagMillis - FALSE_POSITIVE_CONTEXT_MS);
        if (snapshot == null) {
            return SaveResult.refused(noBuffer(player));
        }
        TraceHeader.Window window = new TraceHeader.Window(snapshot.startMillis(), snapshot.warmupMillis(),
                TraceHeader.Window.FALSE_POSITIVE, by, check, flagMillis, null);
        return save(buffer, snapshot, window, TraceHeader.LABEL_REPORTED_FP);
    }

    /**
     * Staff suspect a false positive somewhere in a player's last {@code minutes}: the window is saved as
     * {@code reported-fp} if something triggered in it. Main thread.
     */
    public SaveResult reportWindow(UUID player, int minutes, String by) {
        RollingBuffer buffer = buffers.get(player);
        if (buffer == null) {
            return SaveResult.refused(noBuffer(player));
        }
        long from = System.currentTimeMillis() - minutes * 60_000L;
        TraceStats stats = new TraceStats(buffer.nearMisses());
        long first = Long.MAX_VALUE;
        for (Outcome outcome : buffer.outcomes()) {
            if (outcome.millis() >= from && stats.isTrigger(outcome)) {
                first = Math.min(first, outcome.millis());
            }
        }
        if (first == Long.MAX_VALUE) {
            return SaveResult.refused("Nothing flagged " + buffer.playerName() + " in the last " + minutes
                    + " minutes: nothing saved.");
        }
        RollingBuffer.Snapshot snapshot = buffer.snapshot(Math.min(from, first));
        if (snapshot == null) {
            return SaveResult.refused(noBuffer(player));
        }
        TraceHeader.Window window = new TraceHeader.Window(snapshot.startMillis(), snapshot.warmupMillis(),
                TraceHeader.Window.FALSE_POSITIVE, by, null, 0L, null);
        return save(buffer, snapshot, window, TraceHeader.LABEL_REPORTED_FP);
    }

    /**
     * The {@code [FP]} button after an alert, for a player with a rolling buffer; {@code null} otherwise. One click
     * saves the window around that flag, for staff with {@code anticheat.vouch}.
     */
    public @Nullable Component falsePositiveButton(Violation violation) {
        if (!buffers.containsKey(violation.playerId())) {
            return null;
        }
        UUID player = violation.playerId();
        String check = violation.checkId();
        long millis = violation.timestamp();
        return Component.text(" [FP]", NamedTextColor.AQUA)
                        .hoverEvent(HoverEvent.showText(Component.text("Save the play around this flag as a"
                                + " suspected false positive")))
                        .clickEvent(ClickEvent.callback(audience -> {
                            if (!(audience instanceof Player staff) || !staff.hasPermission(Permissions.VOUCH)) {
                                audience.sendMessage(Component.text("You need " + Permissions.VOUCH + ".",
                                        NamedTextColor.RED));
                                return;
                            }
                            SaveResult result = reportFalsePositive(player, check, millis, staff.getName());
                            staff.sendMessage(Component.text(result.message(),
                                    result.saved() ? NamedTextColor.GREEN : NamedTextColor.RED));
                        }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(30)).build()));
    }

    /**
     * A punishment command is about to run for {@code violation}: the last {@code punish-seconds} are saved as
     * {@code auto-punish}, so a wrongful kick can be checked. Main thread, before the commands run.
     */
    public void punished(Violation violation) {
        int seconds = config.get().capture().buffers().punishSeconds();
        RollingBuffer buffer = buffers.get(violation.playerId());
        if (seconds <= 0 || buffer == null) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = lastPunishSave.get(violation.playerId());
        if (last != null && now - last < seconds * 1000L) {
            return;
        }
        RollingBuffer.Snapshot snapshot = buffer.snapshot(now - seconds * 1000L);
        if (snapshot == null) {
            return;
        }
        lastPunishSave.put(violation.playerId(), now);
        String note = String.format(Locale.ROOT, "%s vl %.1f", violation.checkId(), violation.vl());
        TraceHeader.Window window = new TraceHeader.Window(snapshot.startMillis(), snapshot.warmupMillis(),
                TraceHeader.Window.PUNISH, null, note, violation.timestamp(), null);
        save(buffer, snapshot, window, TraceHeader.LABEL_AUTO_PUNISH);
    }

    private String noBuffer(UUID player) {
        if (active.containsKey(player)) {
            return "That player is recorded from the join: their session is kept at the quit if anything flagged.";
        }
        return "That player has no rolling buffer: /ac watch them first, or set capture.buffers.background-seconds.";
    }

    /**
     * Why a vouch cannot stand: Grim flagged the player, or a protocol check did (a vanilla client never sends what
     * they catch). {@code null} when nothing speaks against it.
     */
    private @Nullable String rejection(UUID player, RollingBuffer.Snapshot snapshot) {
        if (!snapshot.grimChecks().isEmpty()) {
            return "Grim flagged " + String.join(", ", snapshot.grimChecks());
        }
        PlayerData data = dataManager.get(player);
        Set<String> protocol = new TreeSet<>();
        for (Outcome outcome : snapshot.outcomes()) {
            if (outcome.kind() != Outcome.Kind.FLAG || data == null) {
                continue;
            }
            Check check = data.check(outcome.checkId());
            if (check != null && check.info().category() == CheckCategory.PACKET) {
                protocol.add(outcome.checkId());
            }
        }
        if (!protocol.isEmpty()) {
            return String.join(", ", protocol) + " flagged, and a vanilla client never sends what "
                    + (protocol.size() == 1 ? "it catches" : "they catch");
        }
        return null;
    }

    private SaveResult save(RollingBuffer buffer, RollingBuffer.Snapshot snapshot, TraceHeader.Window window,
                            String label) {
        PlayerData data = dataManager.get(buffer.player());
        Player player = data == null ? null : data.player();
        List<String> labels = new ArrayList<>(List.of(label));
        if (!snapshot.grimChecks().isEmpty()) {
            labels.add(AntiCheatApi.LABEL_GRIM_FLAGGED);
        }
        TraceStats stats = new TraceStats(buffer.nearMisses());
        int afterWarmup = 0;
        for (Outcome outcome : snapshot.outcomes()) {
            stats.outcome(outcome);
            if (stats.isTrigger(outcome) && outcome.millis() >= window.warmupEndMillis()) {
                afterWarmup++;
            }
        }
        CaptureConfig capture = config.get().capture();
        TraceHeader header = new TraceHeader(TraceFormat.VERSION, plugin.getPluginMeta().getVersion(),
                plugin.getServer().getVersion(), plugin.getServer().getMinecraftVersion(), serverProtocol(),
                player == null ? -1 : clientProtocol(player), buffer.player(), buffer.playerName(),
                player == null ? null : player.getClientBrandName(),
                buffer.isWatched() ? TraceHeader.SOURCE_WATCH : TraceHeader.SOURCE_BACKGROUND, labels, null,
                capture.keepOn().name().toLowerCase(Locale.ROOT).replace('_', '-'), buffer.nearMisses(),
                snapshot.config(), data != null && data.hasPrediction(), TraceHeader.DEFAULT_REDACTIONS,
                snapshot.startMillis(), snapshot.endMillis(), window.reason(), stats.outcomes(), stats.triggers(),
                window);
        String baseName = TraceStore.baseName(snapshot.startMillis(), buffer.playerName(),
                UUID.randomUUID().toString().substring(0, 8));
        CompletableFuture<Path> file = store.saveWindow(baseName, header, snapshot.blobs());
        String what = label + " window of " + buffer.playerName();
        file.whenComplete((path, error) -> {
            if (error != null) {
                logger.error("Could not save the {}", what, error);
                return;
            }
            logger.info("Saved the {} ({}): {}", what, path.getFileName(), describe(stats.outcomes()));
            store.enforceCaps(capture.maxTotalMegabytes(), capture.maxAgeDays());
            MainThread.run(plugin, () -> alerts.notifyStaff(Component.text("[AC] ", NamedTextColor.DARK_RED)
                    .append(Component.text("Saved a " + what + ": ", NamedTextColor.GOLD))
                    .append(Component.text(describe(stats.outcomes()), NamedTextColor.GRAY))
                    .append(Component.text(" " + path.getFileName(), NamedTextColor.DARK_GRAY))
                    .hoverEvent(HoverEvent.showText(Component.text("Click to list kept traces")))
                    .clickEvent(ClickEvent.runCommand("/ac traces"))));
        });
        StringBuilder message = new StringBuilder();
        if (window.rejected() != null) {
            message.append("Vouch refused: ").append(window.rejected()).append(". Saved as suspect instead, ");
        } else {
            message.append("Saving the ").append(what).append(": ");
        }
        message.append(duration(snapshot.endMillis() - snapshot.startMillis())).append(", ")
               .append(stats.triggerCount()).append(stats.triggerCount() == 1 ? " trigger" : " triggers");
        if (afterWarmup < stats.triggerCount()) {
            message.append(" (").append(stats.triggerCount() - afterWarmup)
                   .append(" in the warm-up, which a replay does not compare)");
        }
        message.append('.');
        return new SaveResult(true, message.toString(), file);
    }

    /**
     * Keeps all buffers together under {@code capture.buffers.max-total-mb}: the oldest segments go first.
     */
    private void enforceBufferCap() {
        long cap = config.get().capture().buffers().maxTotalMegabytes() * MB;
        long total = 0L;
        for (RollingBuffer buffer : buffers.values()) {
            total += buffer.bytes();
        }
        if (total <= cap) {
            return;
        }
        List<RollingBuffer> byAge = new ArrayList<>(buffers.values());
        byAge.sort(Comparator.comparingLong(RollingBuffer::oldestMillis));
        boolean dropped = true;
        while (total > cap && dropped) {
            dropped = false;
            for (RollingBuffer buffer : byAge) {
                long before = buffer.bytes();
                if (buffer.dropOldest()) {
                    total -= before - buffer.bytes();
                    dropped = true;
                    break;
                }
            }
            byAge.sort(Comparator.comparingLong(RollingBuffer::oldestMillis));
        }
        long now = System.currentTimeMillis();
        if (now - lastBufferCapWarning > 60_000L) {
            lastBufferCapWarning = now;
            logger.warn("Rolling buffers reached capture.buffers.max-total-mb: their oldest parts were dropped");
        }
    }

    public @Nullable RollingBuffer buffer(UUID player) {
        return buffers.get(player);
    }

    public Collection<RollingBuffer> buffers() {
        return Collections.unmodifiableCollection(buffers.values());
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
