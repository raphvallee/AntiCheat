package me.raph.anticheat.stage.line;

import me.raph.anticheat.api.AntiCheatApi;
import me.raph.anticheat.api.OutcomeEvent;
import me.raph.anticheat.api.WitnessEvent;
import me.raph.anticheat.line.Evidence;
import me.raph.anticheat.line.Line;
import me.raph.anticheat.line.LineLag;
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
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityExplodeEvent;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Line's sequencer (section 4.4), server side: builds the Line, waits for the agents, then runs their passes.
 * Several agents play at once, each its own passes in its own lanes. Each segment starts with a teleport to the pad
 * before it (rotation, height, conditions and kit set there) and ends when the agent reaches the next pad, by itself
 * or not. Everything AntiCheat, Grim and the server did in between belongs to the segment ({@link SegmentRun}); the
 * verdicts go to the results file. The run ends when every agent has played its passes, or when one of them aborts
 * it: each agent gets a kick ("line finished"), and by default the server shuts down.
 *
 * <p>The agents get no message: the lane and the pad tell them what to play.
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
    /**
     * The slime launcher fires once the player stands (or walks) on it, under this height above the lane: a player
     * higher in a jump would not be touched by the slime coming up.
     */
    static final double LAUNCH_MAX_HEIGHT = 0.6;
    /**
     * How long the pistons stay powered (longer than the 2 ticks they take to extend).
     */
    static final long PISTON_PULSE_TICKS = 6L;
    /**
     * Where the TNT goes from the player: a little ahead, 2 blocks north, at waist height. The blast then pushes the
     * player south more than up.
     */
    static final double TNT_AHEAD = 0.3;
    static final double TNT_NORTH = 2.0;
    static final double TNT_HEIGHT = 0.6;
    /**
     * Zombies of the gauntlet: they cannot walk, and hit for 1 (half a heart on easy).
     */
    static final double ZOMBIE_DAMAGE = 1.0;
    /**
     * A dispenser fires when the player will be level with it this many ticks later (at its speed over the last
     * tick): the time an arrow or a wind charge takes to reach the lane's center row.
     */
    static final double DISPENSER_LEAD_TICKS = 2.0;
    /**
     * The nudge the stage gives a still minecart once the agent is in it, as a powered rail against a block would.
     */
    static final Vector MINECART_KICK = new Vector(0.1, 0.0, 0.0);

    private final JavaPlugin plugin;
    private final AntiCheatApi api;
    private final LineSettings settings;
    private final Line line = Line.standard();
    private final LineResults results;
    private final Logger logger;
    private final List<SegmentRun> runs = new ArrayList<>();
    private final LineLag lag;
    private final List<AgentRun> agents;
    private @Nullable World world;
    private @Nullable LineBuilder builder;
    private boolean profiling;
    private boolean finished;
    private final long startedMillis = System.currentTimeMillis();

    public LineMode(JavaPlugin plugin, AntiCheatApi api, LineSettings settings) {
        this.plugin = plugin;
        this.api = api;
        this.settings = settings;
        this.logger = plugin.getSLF4JLogger();
        this.results = new LineResults(plugin.getDataFolder().toPath().resolve("line"), logger);
        this.lag = new LineLag(settings.lag(), settings.lagSeed());
        List<AgentRun> built = new ArrayList<>();
        for (int number = 0; number < settings.bots().size(); number++) {
            built.add(new AgentRun(settings.bots().get(number), settings.passesOf(number)));
        }
        this.agents = List.copyOf(built);
    }

    /**
     * Creates and builds the Line world, then waits for the agents.
     */
    public void start() {
        World created = Worlds.testWorld(plugin.getServer(), settings.world());
        world = created;
        long begin = System.nanoTime();
        LineBuilder lineBuilder = new LineBuilder(line, created);
        builder = lineBuilder;
        lineBuilder.buildAll();
        logger.info("Built the Line ({} segments, {} lanes, {} blocks long) in {} ms; waiting for {} {} ({}),"
                        + " passes: {}, server lag: {} (seed {})",
                line.size(), Style.values().length, line.end(), (System.nanoTime() - begin) / 1_000_000L,
                agents.size(), agents.size() == 1 ? "agent" : "agents", String.join(", ", settings.bots()),
                settings.passes().stream().map(Style::id).toList(), settings.lag().id(), settings.lagSeed());
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        if (settings.lag() != LineLag.Profile.NONE) {
            plugin.getServer().getScheduler().runTaskTimer(plugin, this::lag, 1L, 1L);
        }
    }

    /**
     * The agent whose player this is, or {@code null} when the player is not one.
     */
    private @Nullable AgentRun agentOf(Player player) {
        for (AgentRun agent : agents) {
            if (agent.is(player)) {
                return agent;
            }
        }
        return null;
    }

    /**
     * The agent with this name (case insensitive), or {@code null}.
     */
    private @Nullable AgentRun agentNamed(String name) {
        for (AgentRun agent : agents) {
            if (agent.name.equalsIgnoreCase(name)) {
                return agent;
            }
        }
        return null;
    }

    /**
     * The segment the agent of this player is playing, or {@code null}.
     */
    private @Nullable SegmentRun runOf(Player player) {
        AgentRun agent = agentOf(player);
        return agent == null ? null : agent.run;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        AgentRun agent = agentNamed(player.getName());
        // An agent that already played its passes only watches, like anyone else.
        if (agent == null || agent.done) {
            player.sendMessage(Component.text("This server runs The Line for its agents: watch, but do not walk"
                    + " the lanes."));
            return;
        }
        if (finished) {
            return;
        }
        if (agent.player != null) {
            abort(agent.name + " joined twice");
            return;
        }
        agent.player = player;
        agent.joined = true;
        agent.trace = api.keptTrace(player);
        if (!api.isRecorded(player)) {
            logger.warn("{} is not recorded: the Line runs, but there will be no trace to replay. Is it in"
                    + " capture.bots?", player.getName());
        }
        api.label(player, "line");
        if (!profiling) {
            // What AntiCheat costs over the run, from the join (its chunks and inventory) to the end. Starting it
            // again would reset the profile, so only the first agent to join starts it.
            profiling = true;
            api.startProfiling();
        }
        player.setGameMode(GameMode.SURVIVAL);
        // The first pad once AntiCheat's join exemption is over (3 s), or the first segment would play exempt.
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> arrive(agent), FIRST_PAD_DELAY_TICKS);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        AgentRun agent = agentOf(event.getPlayer());
        if (agent == null) {
            return;
        }
        if (!finished && !agent.done) {
            abort(agent.name + " left");
        }
        // After the check: an abort kicks the other agents, and a done agent that leaves is forgotten quietly.
        agent.player = null;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onOutcome(OutcomeEvent event) {
        SegmentRun current = runOf(event.getPlayer());
        if (current != null) {
            Outcome outcome = event.outcome();
            current.hit(new SegmentRun.Hit(outcome.kind().name(), outcome.checkId(), outcome.value(),
                    outcome.millis()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWitness(WitnessEvent event) {
        SegmentRun current = runOf(event.getPlayer());
        if (current != null) {
            current.witness(event.anticheat() + " " + event.check());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        SegmentRun current = runOf(event.getPlayer());
        // The server's own corrections ("moved wrongly", "moved too quickly") have no cause.
        if (current != null && event.getCause() == PlayerTeleportEvent.TeleportCause.UNKNOWN) {
            current.corrected();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent event) {
        SegmentRun current = runOf(event.getPlayer());
        if (current != null) {
            current.velocity();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        SegmentRun current = runOf(event.getPlayer());
        if (current != null) {
            current.end(SegmentRun.End.DIED, System.currentTimeMillis());
        }
    }

    /**
     * Blasts (the TNT, wind charges) push but never break the Line.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent event) {
        if (event.getEntity().getWorld().equals(world)) {
            event.blockList().clear();
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        AgentRun agent = agentOf(event.getPlayer());
        if (agent != null && agent.pad != null) {
            event.setRespawnLocation(agent.pad);
        }
    }

    private void tick() {
        if (finished) {
            return;
        }
        for (AgentRun agent : agents) {
            if (agent.done) {
                continue;
            }
            Player player = agent.player;
            if (player == null) {
                long waited = System.currentTimeMillis() - startedMillis;
                if (!agent.joined && waited > settings.joinTimeoutSeconds() * 1000L) {
                    abort(agent.name + " never joined");
                    return;
                }
                continue;
            }
            tickAgent(agent, player);
            if (finished) {
                return;
            }
        }
    }

    /**
     * Follows one agent through its segment: its start, its triggers, its end.
     */
    private void tickAgent(AgentRun agent, Player player) {
        SegmentRun current = agent.run;
        if (current == null || !player.isOnline() || player.isDead()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (current.end() != null) {
            next(agent, current.end());
            return;
        }
        Location location = player.getLocation();
        if (!current.isStarted()) {
            // Offsets of the pad (the teleport, standing still) are not the segment's.
            api.takePredictionOffset(player);
            Location center = agent.pad;
            if (center != null && horizontal(location, center) > LEFT_PAD) {
                current.started(now, center.getY());
            } else if (now - current.arrivedMillis() > START_TIMEOUT_MS) {
                next(agent, SegmentRun.End.NEVER_STARTED);
                return;
            } else {
                return;
            }
        }
        current.tick(location.getY(), player.isGliding(), player.isInsideVehicle(),
                api.exemptions(player), api.takePredictionOffset(player));
        current.lateral(Math.abs(location.getZ() - (Line.laneZ(agent.style()) + 0.5)));
        trigger(agent, player, location, current);
        agent.lastX = location.getX();
        Line.Where where = location.getWorld().equals(world) ? line.locate(location.getX(), location.getZ())
                : null;
        if (where == null || where.style() != agent.style() || location.getY() < LOWEST_Y) {
            next(agent, SegmentRun.End.LEFT_LANE);
        } else if (where.index() > agent.index) {
            next(agent, SegmentRun.End.REACHED);
        } else if (now - current.startedMillis() > current.segment().timeoutSeconds() * 1000L) {
            next(agent, SegmentRun.End.TIMEOUT);
        }
    }

    /**
     * Stalls the main thread when the lag profile says so, once an agent is on the Line and until its run is over.
     * The stall is one for the whole server, so every agent in a segment takes it.
     */
    private void lag() {
        if (finished || agents.stream().noneMatch(agent -> agent.pad != null && !agent.done)) {
            return;
        }
        long millis = lag.tick();
        if (millis <= 0L) {
            return;
        }
        for (AgentRun agent : agents) {
            SegmentRun current = agent.run;
            if (current != null) {
                current.stalled(millis);
            }
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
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
    private void trigger(AgentRun agent, Player player, Location location, SegmentRun current) {
        if (agent.triggered) {
            return;
        }
        double dx = location.getX() - line.segmentStart(agent.index);
        switch (current.segment().id()) {
            case "jump-pad" -> {
                // No upper bound: after a server stall the player can be well past the pad by the next tick.
                if (dx >= Segments.JUMP_PAD_AT) {
                    agent.triggered = true;
                    player.setVelocity(JUMP_PAD);
                }
            }
            case "mid-teleport" -> {
                if (dx >= Segments.TELEPORT_AT) {
                    agent.triggered = true;
                    player.teleport(location.clone().add(Segments.TELEPORT_BY, 0.0, 0.0));
                    current.teleported();
                }
            }
            case "hunger" -> {
                if (dx >= Segments.HUNGER_AT) {
                    agent.triggered = true;
                    player.setFoodLevel(6);
                    player.setSaturation(0f);
                }
            }
            case "slime-launcher" -> {
                if (dx >= Segments.LAUNCHER_FROM + 1.0 && dx < Segments.LAUNCHER_TO + 0.7
                        && location.getY() - Line.GROUND_Y < LAUNCH_MAX_HEIGHT) {
                    agent.triggered = true;
                    pulse(agent, current.segment());
                }
            }
            case "piston-shove" -> {
                if (dx >= Segments.SHOVE_FROM) {
                    agent.triggered = true;
                    pulse(agent, current.segment());
                }
            }
            case "arrows", "wind-charges" -> fire(agent, location, current);
            case "minecart" -> {
                if (player.getVehicle() instanceof Minecart cart && cart.getVelocity().lengthSquared() < 1.0E-4) {
                    agent.triggered = true;
                    cart.setVelocity(MINECART_KICK);
                }
            }
            case "tnt" -> {
                if (dx >= Segments.TNT_AT) {
                    agent.triggered = true;
                    Location at = new Location(location.getWorld(), location.getX() + TNT_AHEAD,
                            Line.GROUND_Y + TNT_HEIGHT, Line.laneZ(agent.style()) + 0.5 - TNT_NORTH);
                    location.getWorld().spawn(at, TNTPrimed.class, tnt -> tnt.setFuseTicks(1));
                }
            }
            default -> agent.triggered = true;
        }
    }

    /**
     * Fires each dispenser of the segment as the player comes level with it, until one has hit (the segment's
     * evidence is there): one hit proves the push, more would only hurt.
     */
    private void fire(AgentRun agent, Location location, SegmentRun current) {
        LineBuilder lineBuilder = builder;
        boolean hit = current.segment().evidence() == Evidence.VELOCITY ? current.velocityReceived()
                : current.lateral() >= current.segment().amount();
        if (lineBuilder == null || hit) {
            agent.triggered = hit;
            return;
        }
        int x0 = line.segmentStart(agent.index);
        int z = Line.laneZ(agent.style());
        double speed = Double.isNaN(agent.lastX) ? 0.0 : Math.max(0.0, location.getX() - agent.lastX);
        double ahead = location.getX() + DISPENSER_LEAD_TICKS * speed;
        for (int dx = Segments.DISPENSERS_FROM; dx <= Segments.DISPENSERS_TO; dx++) {
            int bit = 1 << dx;
            if ((agent.dispensed & bit) == 0 && ahead >= x0 + dx + 0.5) {
                agent.dispensed |= bit;
                lineBuilder.dispense(x0, z, dx);
            }
        }
    }

    /**
     * Powers the pistons of a segment for a moment.
     */
    private void pulse(AgentRun agent, Segment segment) {
        LineBuilder lineBuilder = builder;
        if (lineBuilder == null) {
            return;
        }
        int x = line.segmentStart(agent.index);
        int z = Line.laneZ(agent.style());
        lineBuilder.power(segment, x, z, true);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> lineBuilder.power(segment, x, z, false),
                PISTON_PULSE_TICKS);
    }

    /**
     * Ends the agent's current segment, judges it and moves the agent to the next pad (or the next pass, or the end
     * of its passes).
     */
    private void next(AgentRun agent, SegmentRun.End how) {
        SegmentRun current = agent.run;
        if (current == null) {
            return;
        }
        long now = System.currentTimeMillis();
        current.end(how, now);
        record(agent, current);
        agent.run = null;
        if (current.segment().evidence() == Evidence.CANARY && !current.canaryFlagged()) {
            abort(SegmentRun.CANARY_CHECK + " did not flag the canary: AntiCheat is not running as it should, so"
                    + " no verdict of this run would mean anything");
            return;
        }
        do {
            agent.index++;
        } while (agent.index < line.size() && !settings.plays(line.segment(agent.index)));
        if (agent.index >= line.size()) {
            agent.index = 0;
            agent.pass++;
            if (agent.pass >= agent.passes.size()) {
                // Set before the kick: the kick fires the quit, which must not count as a leave.
                agent.done = true;
                Player player = agent.player;
                if (player != null && player.isOnline()) {
                    player.kick(Component.text("line finished"));
                }
                logger.info("[Line] {} played all its passes", agent.name);
                if (agents.stream().allMatch(other -> other.done)) {
                    complete();
                }
                return;
            }
        }
        arrive(agent);
    }

    private void record(AgentRun agent, SegmentRun current) {
        current.judge();
        runs.add(current);
        String text = String.format(Locale.ROOT, "%s/%s %s%s", current.style().id(), current.segment().id(),
                current.verdict(), current.reasons().isEmpty() ? "" : ": " + String.join("; ", current.reasons()));
        // The agent's name tells the agents apart in the log, and only when there is more than one of them.
        String prefix = agents.size() > 1 ? agent.name + " " : "";
        logger.info("[Line] {}{}", prefix, text);
        Player player = agent.player;
        if (player != null && player.isOnline()) {
            api.note(player, "line", text);
        }
    }

    /**
     * Puts the agent on the pad before its segment, ready for it.
     */
    private void arrive(AgentRun agent) {
        Player player = agent.player;
        World lineWorld = world;
        if (finished || player == null || lineWorld == null) {
            return;
        }
        Style style = agent.style();
        Segment segment = line.segment(agent.index);
        cleanUp(agent, player, lineWorld);
        set(segment, lineWorld, line.segmentStart(agent.index), Line.laneZ(style));
        double[] center = line.padCenter(agent.index, style);
        Location location = new Location(lineWorld, center[0], center[1], center[2], segment.yaw(style),
                segment.pitch());
        agent.pad = location;
        player.teleport(location);
        prepare(player, segment);
        agent.triggered = false;
        agent.dispensed = 0;
        agent.lastX = Double.NaN;
        agent.run = new SegmentRun(style, segment, System.currentTimeMillis());
        if (agent.index == 0) {
            api.note(player, AntiCheatApi.NOTE_ZONE, "line/" + style.id());
        }
        api.note(player, AntiCheatApi.NOTE_STATION, "line/" + style.id() + "/" + segment.id());
    }

    /**
     * Removes what the agent's last segment left in its lane: boats, minecarts, zombies, arrows, a vehicle under the
     * player. Only the lane of the segment about to start: another agent's lane holds another agent's vehicles.
     */
    private void cleanUp(AgentRun agent, Player player, World lineWorld) {
        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }
        double z = Line.laneZ(agent.style());
        BoundingBox lane = new BoundingBox(0, Line.GROUND_Y - 30, z - Line.LANE_SPACING / 2.0, line.end(),
                Line.GROUND_Y + 40, z + Line.LANE_SPACING / 2.0);
        for (Entity entity : lineWorld.getNearbyEntities(lane, entity -> !(entity instanceof Player))) {
            entity.remove();
        }
    }

    /**
     * Sets up the segment about to be played: its mechanisms as built, its zombies.
     */
    private void set(Segment segment, World lineWorld, int x, int z) {
        LineBuilder lineBuilder = builder;
        if (lineBuilder != null) {
            lineBuilder.reset(segment, x, z);
        }
        if (segment.id().equals("zombies")) {
            for (double dx : Segments.ZOMBIES_NORTH) {
                zombie(lineWorld, x + dx, z - 0.5);
            }
            for (double dx : Segments.ZOMBIES_SOUTH) {
                zombie(lineWorld, x + dx, z + 1.5);
            }
        }
    }

    private static void zombie(World lineWorld, double x, double z) {
        lineWorld.spawn(new Location(lineWorld, x, Line.GROUND_Y, z, Line.EAST + 180f, 0f), Zombie.class, zombie -> {
            zombie.setAdult();
            zombie.setShouldBurnInDay(false);
            zombie.setPersistent(true);
            zombie.setCanPickupItems(false);
            zombie.getEquipment().clear();
            base(zombie, Attribute.MOVEMENT_SPEED, 0.0);
            base(zombie, Attribute.ATTACK_DAMAGE, ZOMBIE_DAMAGE);
            base(zombie, Attribute.KNOCKBACK_RESISTANCE, 1.0);
        });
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
            case "tnt" -> effect(player, PotionEffectType.RESISTANCE, 4);
            case "minecart" -> inventory.setItem(0, new ItemStack(Material.MINECART));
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

    private static void base(LivingEntity entity, Attribute attribute, double value) {
        AttributeInstance instance = entity.getAttribute(attribute);
        if (instance != null && instance.getBaseValue() != value) {
            instance.setBaseValue(value);
        }
    }

    /**
     * Every agent played its passes.
     */
    private void complete() {
        finish(null);
    }

    private void abort(String reason) {
        logger.error("[Line] Aborted: {}", reason);
        for (AgentRun agent : agents) {
            SegmentRun current = agent.run;
            if (current != null) {
                current.end(SegmentRun.End.ABORTED, System.currentTimeMillis());
                record(agent, current);
                agent.run = null;
            }
        }
        finish(reason);
    }

    private void finish(@Nullable String aborted) {
        if (finished) {
            return;
        }
        finished = true;
        boolean grim = plugin.getServer().getPluginManager().getPlugin("GrimAC") != null;
        List<LineResults.Agent> reported = agents.stream()
                .map(agent -> new LineResults.Agent(agent.name, agent.passes, agent.trace, agent.joined))
                .toList();
        results.write(new LineResults.Run(startedMillis, System.currentTimeMillis(), aborted, reported,
                settings.passes(), line.size(), grim, lag, runs, api.profile()));
        for (AgentRun agent : agents) {
            Player player = agent.player;
            if (player != null && player.isOnline()) {
                player.kick(Component.text(aborted == null ? "line finished" : "line aborted: " + aborted));
            }
        }
        if (settings.shutdown()) {
            logger.info("[Line] Stopping the server");
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> plugin.getServer().shutdown(),
                    SHUTDOWN_DELAY_TICKS);
        }
    }
}
