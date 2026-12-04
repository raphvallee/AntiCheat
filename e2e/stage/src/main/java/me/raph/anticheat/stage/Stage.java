package me.raph.anticheat.stage;

import me.raph.anticheat.api.AntiCheatApi;
import me.raph.anticheat.stage.zone.ArenaZone;
import me.raph.anticheat.stage.zone.BuildZone;
import me.raph.anticheat.stage.zone.DropZone;
import me.raph.anticheat.stage.zone.HubZone;
import me.raph.anticheat.stage.zone.IceZone;
import me.raph.anticheat.stage.zone.LaunchZone;
import me.raph.anticheat.stage.zone.ParkourZone;
import me.raph.anticheat.stage.zone.SurfacesZone;
import me.raph.anticheat.stage.zone.WaterZone;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The Proving Ground: its world, its zones (laid out east of the hub), its pads and its testers. Main thread.
 */
public final class Stage {

    private record BlockPos(int x, int y, int z) {
    }

    /**
     * Bump when a zone's layout changes: the map is rebuilt at the next start.
     */
    static final int LAYOUT_VERSION = 1;
    static final int GROUND_Y = 64;
    static final int ZONE_SPACING = 256;
    static final long PAD_COOLDOWN_MS = 1500L;

    private final JavaPlugin plugin;
    private final AntiCheatApi api;
    private final World world;
    private final HubZone hub;
    private final List<Zone> zones = new ArrayList<>();
    private final Map<BlockPos, Pad> pads = new HashMap<>();
    private final Map<UUID, Tester> testers = new HashMap<>();
    private final NamespacedKey layoutKey;
    private Checklist checklist;

    Stage(JavaPlugin plugin, AntiCheatApi api, String worldName) {
        this.plugin = plugin;
        this.api = api;
        this.layoutKey = new NamespacedKey(plugin, "layout");
        this.world = createWorld(worldName);
        this.hub = new HubZone();
        List<Zone> all = List.of(hub, new SurfacesZone(), new IceZone(), new ParkourZone(), new WaterZone(),
                new DropZone(), new LaunchZone(), new ArenaZone(), new BuildZone());
        for (int i = 0; i < all.size(); i++) {
            Zone zone = all.get(i);
            zone.place(this, world, i * ZONE_SPACING, GROUND_Y, 0);
            zones.add(zone);
        }
        hub.link(zones.subList(1, zones.size()));
        for (Zone zone : zones) {
            for (Pad pad : zone.allPads()) {
                pads.put(new BlockPos(zone.originX() + pad.x(), zone.originY() + pad.y(),
                        zone.originZ() + pad.z()), pad);
            }
            if (zone instanceof Listener listener) {
                plugin.getServer().getPluginManager().registerEvents(listener, plugin);
            }
        }
    }

    void setChecklist(Checklist checklist) {
        this.checklist = checklist;
    }

    private World createWorld(String name) {
        World existing = plugin.getServer().getWorld(name);
        World created = existing != null ? existing : new WorldCreator(name)
                .generator(new VoidGenerator())
                .generateStructures(false)
                .createWorld();
        if (created == null) {
            throw new IllegalStateException("Could not create the world " + name);
        }
        created.setSpawnLocation(0, GROUND_Y, 0);
        created.setDifficulty(Difficulty.EASY);
        created.setTime(6000L);
        created.setStorm(false);
        created.setGameRule(GameRules.ADVANCE_TIME, false);
        created.setGameRule(GameRules.ADVANCE_WEATHER, false);
        created.setGameRule(GameRules.SPAWN_MOBS, false);
        created.setGameRule(GameRules.KEEP_INVENTORY, true);
        created.setGameRule(GameRules.IMMEDIATE_RESPAWN, true);
        created.setGameRule(GameRules.MOB_GRIEFING, false);
        // No crops, melting or fading: the map stays as built.
        created.setGameRule(GameRules.RANDOM_TICK_SPEED, 0);
        created.setGameRule(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0);
        created.setGameRule(GameRules.SPAWN_PHANTOMS, false);
        created.setGameRule(GameRules.SPAWN_PATROLS, false);
        created.setGameRule(GameRules.SPAWN_WANDERING_TRADERS, false);
        return created;
    }

    /**
     * Builds the whole map when it was never built or its layout changed.
     */
    void buildIfNeeded() {
        Integer built = world.getPersistentDataContainer().get(layoutKey, PersistentDataType.INTEGER);
        if (built != null && built == LAYOUT_VERSION) {
            return;
        }
        plugin.getSLF4JLogger().info("Building the Proving Ground (layout {})", LAYOUT_VERSION);
        for (Zone zone : zones) {
            build(zone, built != null);
        }
        world.getPersistentDataContainer().set(layoutKey, PersistentDataType.INTEGER, LAYOUT_VERSION);
    }

    /**
     * Rebuilds one zone from scratch (blocks and entities).
     *
     * @param clear whether to empty the zone first (false on a fresh world)
     */
    void build(Zone zone, boolean clear) {
        Build build = zone.builder();
        zone.removeEntities();
        if (clear) {
            build.clear(zone.bounds());
        }
        zone.build(build);
        zone.buildCommon(build);
        zone.spawnEntities(build);
    }

    void rebuildAll() {
        for (Zone zone : zones) {
            build(zone, true);
        }
        world.getPersistentDataContainer().set(layoutKey, PersistentDataType.INTEGER, LAYOUT_VERSION);
    }

    // ---------------------------------------------------------------- queries

    public JavaPlugin plugin() {
        return plugin;
    }

    public AntiCheatApi api() {
        return api;
    }

    public World world() {
        return world;
    }

    public HubZone hub() {
        return hub;
    }

    public List<Zone> zones() {
        return zones;
    }

    public @Nullable Zone zone(String id) {
        for (Zone zone : zones) {
            if (zone.id().equalsIgnoreCase(id)) {
                return zone;
            }
        }
        return null;
    }

    public @Nullable Zone zoneAt(Location location) {
        if (location.getWorld() != world) {
            return null;
        }
        for (Zone zone : zones) {
            if (zone.contains(location)) {
                return zone;
            }
        }
        return null;
    }

    @Nullable Pad padAt(Block block) {
        return block.getWorld() == world ? pads.get(new BlockPos(block.getX(), block.getY(), block.getZ())) : null;
    }

    public @Nullable Tester tester(Player player) {
        return testers.get(player.getUniqueId());
    }

    Tester join(Player player) {
        Tester tester = new Tester(player.getUniqueId(), player.getName(), System.currentTimeMillis());
        testers.put(player.getUniqueId(), tester);
        return tester;
    }

    @Nullable Tester quit(Player player) {
        return testers.remove(player.getUniqueId());
    }

    Iterable<Tester> testers() {
        return testers.values();
    }

    // ---------------------------------------------------------------- tasks

    /**
     * Counts {@code item} for a task; completes it once it reached its goal.
     */
    public void progress(Player player, Zone zone, String taskId, String item) {
        Tester tester = tester(player);
        Task task = zone.task(taskId);
        if (tester == null || task == null || tester.isDone(zone, task)) {
            return;
        }
        String key = zone.id() + "/" + task.id();
        Set<String> items = tester.progress.computeIfAbsent(key, k -> new java.util.LinkedHashSet<>());
        if (!items.add(item)) {
            return;
        }
        tester.boardDirty = true;
        if (items.size() >= task.goal()) {
            tester.done.add(key);
            note(player, AntiCheatApi.NOTE_MARK, key);
            player.sendMessage(Component.text("[PG] ", NamedTextColor.DARK_GREEN)
                    .append(Component.text("Done: " + task.text(), NamedTextColor.GREEN)));
            player.playSound(Sound.sound(Key.key("minecraft:entity.experience_orb.pickup"), Sound.Source.MASTER,
                    0.6f, 1.2f));
        } else if (task.goal() > 1) {
            player.sendActionBar(Component.text(task.text() + "  " + items.size() + "/" + task.goal(),
                    NamedTextColor.GREEN));
        }
    }

    /**
     * Completes a task done in one go.
     */
    public void complete(Player player, Zone zone, String taskId) {
        progress(player, zone, taskId, "done");
    }

    /**
     * A run through {@code station} ended at its goal: counts it for every task of the zone it satisfies.
     */
    void runCompleted(Player player, Zone zone, Station station, Tester.Run run) {
        for (Task task : zone.tasks()) {
            if (task.isRuns() && task.stations().contains(station.id()) && task.style().matches(run)) {
                progress(player, zone, task.id(), station.id());
            }
        }
    }

    public void note(Player player, String kind, String text) {
        api.note(player, kind, text);
    }

    // ---------------------------------------------------------------- moving testers

    public void sendToHub(Player player) {
        teleport(player, hub);
    }

    /**
     * Teleports to a zone's entrance and gives its kit.
     */
    public void sendToZone(Player player, Zone zone) {
        teleport(player, zone);
        giveKit(player, zone);
    }

    private void teleport(Player player, Zone zone) {
        player.setFallDistance(0f);
        player.setVelocity(new org.bukkit.util.Vector());
        player.teleport(zone.spawn());
    }

    /**
     * Replaces the inventory with the zone's kit, plus food.
     */
    public void giveKit(Player player, Zone zone) {
        if (player.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        List<ItemStack> kit = new ArrayList<>(zone.kit());
        kit.add(new ItemStack(Material.COOKED_BEEF, 32));
        for (ItemStack item : kit) {
            inventory.addItem(item);
        }
        inventory.setBoots(zone.boots());
        player.setFoodLevel(20);
        player.setSaturation(5f);
        player.setFireTicks(0);
    }

    /**
     * Rebuilds the zone a tester stands in and refills their kit.
     */
    void reset(Player player, Zone zone) {
        build(zone, true);
        note(player, AntiCheatApi.NOTE_TEXT, "reset " + zone.id());
        giveKit(player, zone);
    }

    public Checklist checklist() {
        return checklist;
    }

    static boolean padReady(Tester tester, long now) {
        if (now - tester.lastPadMillis < PAD_COOLDOWN_MS) {
            return false;
        }
        tester.lastPadMillis = now;
        return true;
    }
}
