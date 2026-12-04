package me.raph.anticheat.stage.line;

import me.raph.anticheat.api.AntiCheatApi;
import me.raph.anticheat.api.OutcomeEvent;
import me.raph.anticheat.api.WitnessEvent;
import me.raph.anticheat.line.Evidence;
import me.raph.anticheat.line.Line;
import me.raph.anticheat.line.Segment;
import me.raph.anticheat.line.SegmentRun;
import me.raph.anticheat.line.Segments;
import me.raph.anticheat.line.Style;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.stage.Worlds;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Line's sequencer (section 4.4), server side: builds the Line, waits for the agent, then runs every pass. Each
 * segment starts with a teleport to the pad before it (rotation, height, conditions and kit set there) and ends when
 * the agent reaches the next pad, by itself or not. Everything AntiCheat, Grim and the server did in between belongs
 * to the segment ({@link SegmentRun}); the verdicts go to the results file, and the run ends with a kick ("line
 * finished") and, by default, a server shutdown.
 *
 * <p>The agent gets no message: the lane and the pad tell it what to play.
 */
public final class LineMode implements Listener {

    /**
     * The agent must leave the pad within this, or the segment is {@code NEVER_STARTED}.
     */
    static final long START_TIMEOUT_MS = 20_000L;
    /**
     * Horizontal distance from the pad center from which the agent has left the pad.
     */
    static final double LEFT_PAD = 0.15;
    /**
     * Below this the player fell off the Line.
     */
    static final double LOWEST_Y = Line.GROUND_Y - 20;
    /**
     * Velocity of the jump pad: up and on east.
     */
    static final Vector JUMP_PAD = new Vector(0.4, 1.0, 0.0);
    static final long SHUTDOWN_DELAY_TICKS = 60L;
    /**
     * From the join to the first pad: past AntiCheat's join exemption, with a second to spare.
     */
    static final long FIRST_PAD_DELAY_TICKS = 80L;
    /**
     * A player's base scale and step height.
     */
    static final double DEFAULT_SCALE = 1.0;
    static final double DEFAULT_STEP_HEIGHT = 0.6;

    private final JavaPlugin plugin;
    private final AntiCheatApi api;
    private final LineSettings settings;
    private final Line line = Line.standard();
    private final LineResults results;
    private final Logger logger;
    private final List<SegmentRun> runs = new ArrayList<>();
    private @Nullable World world;
    private @Nullable Player bot;
    private @Nullable Path trace;
    private int pass;
    private int index;
    private @Nullable SegmentRun run;
    private @Nullable Location pad;
    private boolean triggered;
    private boolean finished;
    private final long startedMillis = System.currentTimeMillis();

    public LineMode(JavaPlugin plugin, AntiCheatApi api, LineSettings settings) {
        this.plugin = plugin;
        this.api = api;
        this.settings = settings;
        this.logger = plugin.getSLF4JLogger();
        this.results = new LineResults(plugin.getDataFolder().toPath().resolve("line"), logger);
    }

    /**
     * Creates and builds the Line world, then waits for the agent.
     */
    public void start() {
        World created = Worlds.testWorld(plugin.getServer(), settings.world());
        world = created;
        long begin = System.nanoTime();
        new LineBuilder(line, created).buildAll();
        logger.info("Built the Line ({} segments, {} lanes, {} blocks long) in {} ms; waiting for {}, passes: {}",
                line.size(), Style.values().length, line.end(), (System.nanoTime() - begin) / 1_000_000L,
                settings.bot(), settings.passes().stream().map(Style::id).toList());
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    private boolean isBot(Player player) {
        return bot != null && bot.getUniqueId().equals(player.getUniqueId());
    }

    private Style style() {
        return settings.passes().get(pass);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (finished || !player.getName().equalsIgnoreCase(settings.bot())) {
            if (!player.getName().equalsIgnoreCase(settings.bot())) {
                player.sendMessage(Component.text("This server runs The Line for its agent: watch, but do not walk"
                        + " the lanes."));
            }
            return;
        }
        if (bot != null) {
            abort("the agent joined twice");
            return;
        }
        bot = player;
        trace = api.keptTrace(player);
        if (!api.isRecorded(player)) {
            logger.warn("{} is not recorded: the Line runs, but there will be no trace to replay. Is it in"
                    + " capture.bots?", player.getName());
        }
        api.label(player, "line");
        player.setGameMode(GameMode.SURVIVAL);
        // The first pad once AntiCheat's join exemption is over (3 s), or the first segment would play exempt.
        plugin.getServer().getScheduler().runTaskLater(plugin, this::arrive, FIRST_PAD_DELAY_TICKS);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        if (isBot(event.getPlayer()) && !finished) {
            abort("the agent left");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onOutcome(OutcomeEvent event) {
        SegmentRun current = run;
        if (current != null && isBot(event.getPlayer())) {
            Outcome outcome = event.outcome();
            current.hit(new SegmentRun.Hit(outcome.kind().name(), outcome.checkId(), outcome.value(),
                    outcome.millis()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWitness(WitnessEvent event) {
        SegmentRun current = run;
        if (current != null && isBot(event.getPlayer())) {
            current.witness(event.anticheat() + " " + event.check());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        SegmentRun current = run;
        // The server's own corrections ("moved wrongly", "moved too quickly") have no cause.
        if (current != null && isBot(event.getPlayer())
                && event.getCause() == PlayerTeleportEvent.TeleportCause.UNKNOWN) {
            current.corrected();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent event) {
        SegmentRun current = run;
        if (current != null && isBot(event.getPlayer())) {
            current.velocity();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        SegmentRun current = run;
        if (current != null && isBot(event.getPlayer())) {
            current.end(SegmentRun.End.DIED, System.currentTimeMillis());
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        if (isBot(event.getPlayer()) && pad != null) {
            event.setRespawnLocation(pad);
        }
    }

    private void tick() {
        if (finished) {
            return;
        }
        Player player = bot;
        if (player == null) {
            if (System.currentTimeMillis() - startedMillis > settings.joinTimeoutSeconds() * 1000L) {
                abort("the agent never joined");
            }
            return;
        }
        SegmentRun current = run;
        if (current == null || !player.isOnline() || player.isDead()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (current.end() != null) {
            next(current.end());
            return;
        }
        Location location = player.getLocation();
        if (!current.isStarted()) {
            // Offsets of the pad (the teleport, standing still) are not the segment's.
            api.takePredictionOffset(player);
            Location center = pad;
            if (center != null && horizontal(location, center) > LEFT_PAD) {
                current.started(now, center.getY());
            } else if (now - current.arrivedMillis() > START_TIMEOUT_MS) {
                next(SegmentRun.End.NEVER_STARTED);
                return;
            } else {
                return;
            }
        }
        current.tick(location.getY(), player.isGliding(), player.isInsideVehicle(),
                api.exemptions(player), api.takePredictionOffset(player));
        trigger(player, location, current);
        Line.Where where = location.getWorld().equals(world) ? line.locate(location.getX(), location.getZ())
                : null;
        if (where == null || where.style() != style() || location.getY() < LOWEST_Y) {
            next(SegmentRun.End.LEFT_LANE);
        } else if (where.index() > index) {
            next(SegmentRun.End.REACHED);
        } else if (now - current.startedMillis() > current.segment().timeoutSeconds() * 1000L) {
            next(SegmentRun.End.TIMEOUT);
        }
    }

    private static double horizontal(Location a, Location b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /**
     * What the stage does to the player in the middle of a segment, once, when it gets there.
     */
    private void trigger(Player player, Location location, SegmentRun current) {
        if (triggered) {
            return;
        }
        double dx = location.getX() - line.segmentStart(index);
        switch (current.segment().id()) {
            case "jump-pad" -> {
                if (dx >= Segments.JUMP_PAD_AT && dx < Segments.JUMP_PAD_AT + 1.5) {
                    triggered = true;
                    player.setVelocity(JUMP_PAD);
                }
            }
            case "mid-teleport" -> {
                if (dx >= Segments.TELEPORT_AT) {
                    triggered = true;
                    player.teleport(location.clone().add(Segments.TELEPORT_BY, 0.0, 0.0));
                    current.teleported();
                }
            }
            case "hunger" -> {
                if (dx >= Segments.HUNGER_AT) {
                    triggered = true;
                    player.setFoodLevel(6);
                    player.setSaturation(0f);
                }
            }
            default -> triggered = true;
        }
    }

    /**
     * Ends the current segment, judges it and moves the agent to the next pad (or the next pass).
     */
    private void next(SegmentRun.End how) {
        SegmentRun current = run;
        if (current == null) {
            return;
        }
        long now = System.currentTimeMillis();
        current.end(how, now);
        record(current);
        run = null;
        if (current.segment().evidence() == Evidence.CANARY && !current.canaryFlagged()) {
            abort(SegmentRun.CANARY_CHECK + " did not flag the canary: AntiCheat is not running as it should, so"
                    + " no verdict of this run would mean anything");
            return;
        }
        index++;
        if (index >= line.size()) {
            index = 0;
            pass++;
            if (pass >= settings.passes().size()) {
                complete();
                return;
            }
        }
        arrive();
    }

    private void record(SegmentRun current) {
        current.judge();
        runs.add(current);
        String text = String.format(Locale.ROOT, "%s/%s %s%s", current.style().id(), current.segment().id(),
                current.verdict(), current.reasons().isEmpty() ? "" : ": " + String.join("; ", current.reasons()));
        logger.info("[Line] {}", text);
        Player player = bot;
        if (player != null && player.isOnline()) {
            api.note(player, "line", text);
        }
    }

    /**
     * Puts the agent on the pad before segment {@link #index} of pass {@link #pass}, ready for it.
     */
    private void arrive() {
        Player player = bot;
        World lineWorld = world;
        if (player == null || lineWorld == null) {
            return;
        }
        Style style = style();
        Segment segment = line.segment(index);
        cleanUp(player, lineWorld);
        double[] center = line.padCenter(index, style);
        Location location = new Location(lineWorld, center[0], center[1], center[2], segment.yaw(style),
                segment.pitch());
        pad = location;
        player.teleport(location);
        prepare(player, segment);
        triggered = false;
        run = new SegmentRun(style, segment, System.currentTimeMillis());
        if (index == 0) {
            api.note(player, AntiCheatApi.NOTE_ZONE, "line/" + style.id());
        }
        api.note(player, AntiCheatApi.NOTE_STATION, "line/" + style.id() + "/" + segment.id());
    }

    /**
     * Removes what the last segment left: boats on the lane, a vehicle under the player.
     */
    private void cleanUp(Player player, World lineWorld) {
        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }
        BoundingBox all = new BoundingBox(0, Line.GROUND_Y - 30, -Line.LANE_SPACING, line.end(),
                Line.GROUND_Y + 40, Style.values().length * Line.LANE_SPACING);
        for (Entity entity : lineWorld.getNearbyEntities(all, entity -> entity instanceof Boat)) {
            entity.remove();
        }
    }

    /**
     * Every segment starts from the same state: full health and food, no effects, default attributes, an empty
     * inventory with the hotbar on its last slot. Then the segment's kit and conditions.
     */
    private static void prepare(Player player, Segment segment) {
        for (PotionEffect effect : player.getActivePotionEffects()) {
            player.removePotionEffect(effect.getType());
        }
        base(player, Attribute.SCALE, DEFAULT_SCALE);
        base(player, Attribute.STEP_HEIGHT, DEFAULT_STEP_HEIGHT);
        AttributeInstance health = player.getAttribute(Attribute.MAX_HEALTH);
        player.setHealth(health != null ? health.getValue() : 20.0);
        player.setFoodLevel(20);
        player.setSaturation(5f);
        player.setExhaustion(0f);
        player.setFireTicks(0);
        player.setFallDistance(0f);
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        inventory.setHeldItemSlot(8);
        switch (segment.id()) {
            case "powder-snow" -> inventory.setBoots(new ItemStack(Material.LEATHER_BOOTS));
            case "lava" -> effect(player, PotionEffectType.FIRE_RESISTANCE, 0);
            case "speed-2" -> effect(player, PotionEffectType.SPEED, 1);
            case "jump-boost-2" -> effect(player, PotionEffectType.JUMP_BOOST, 1);
            case "slowness" -> effect(player, PotionEffectType.SLOWNESS, 0);
            case "scale-small" -> base(player, Attribute.SCALE, 0.5);
            case "step-height" -> base(player, Attribute.STEP_HEIGHT, 1.0);
            case "boat" -> inventory.setItem(0, new ItemStack(Material.OAK_BOAT));
            case "elytra" -> {
                inventory.setChestplate(new ItemStack(Material.ELYTRA));
                inventory.setItem(0, new ItemStack(Material.FIREWORK_ROCKET, 3));
            }
            default -> {
            }
        }
    }

    private static void effect(Player player, PotionEffectType type, int amplifier) {
        player.addPotionEffect(new PotionEffect(type, PotionEffect.INFINITE_DURATION, amplifier, false, false));
    }

    private static void base(Player player, Attribute attribute, double value) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance != null && instance.getBaseValue() != value) {
            instance.setBaseValue(value);
        }
    }

    private void complete() {
        finish(null);
    }

    private void abort(String reason) {
        logger.error("[Line] Aborted: {}", reason);
        SegmentRun current = run;
        if (current != null) {
            current.end(SegmentRun.End.ABORTED, System.currentTimeMillis());
            record(current);
            run = null;
        }
        finish(reason);
    }

    private void finish(@Nullable String aborted) {
        if (finished) {
            return;
        }
        finished = true;
        boolean grim = plugin.getServer().getPluginManager().getPlugin("GrimAC") != null;
        results.write(new LineResults.Run(startedMillis, System.currentTimeMillis(), aborted, settings.bot(),
                settings.passes(), line.size(), trace, grim, runs));
        Player player = bot;
        if (player != null && player.isOnline()) {
            player.kick(Component.text(aborted == null ? "line finished" : "line aborted: " + aborted));
        }
        if (settings.shutdown()) {
            logger.info("[Line] Stopping the server");
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> plugin.getServer().shutdown(),
                    SHUTDOWN_DELAY_TICKS);
        }
    }
}
