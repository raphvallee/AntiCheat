package me.raph.anticheat.stage;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One area of the Proving Ground: its blocks, its stations, its checklist and its kit. Built from code in its own
 * coordinates: x runs east (forward), y up with 0 the feet level of its ground, z south. Each zone has an entrance
 * platform around (0, 0, 0) with a pad back to the hub.
 *
 * <p>A zone that is also a {@link org.bukkit.event.Listener} is registered by the stage, to count tasks from events.
 */
public abstract class Zone {

    private final String id;
    private final String name;
    protected final List<Station> stations = new ArrayList<>();
    protected final List<Task> tasks = new ArrayList<>();
    protected final List<Pad> pads = new ArrayList<>();
    protected Stage stage;
    private World world;
    private int ox;
    private int oy;
    private int oz;

    protected Zone(String id, String name) {
        this.id = id;
        this.name = name;
    }

    public final String id() {
        return id;
    }

    public final String name() {
        return name;
    }

    /**
     * Places the zone in the world. Called once by the stage, before anything else.
     */
    final void place(Stage stage, World world, int ox, int oy, int oz) {
        this.stage = stage;
        this.world = world;
        this.ox = ox;
        this.oy = oy;
        this.oz = oz;
        define();
    }

    /**
     * Fills {@link #stations}, {@link #tasks} and {@link #pads}. Called once, after placement.
     */
    protected abstract void define();

    /**
     * Everything the zone covers, in its own coordinates (rebuilt and cleared as a whole).
     */
    public abstract Box bounds();

    /**
     * Places the zone's blocks. The bounds are empty when it is called.
     */
    protected abstract void build(Build build);

    /**
     * Spawns the zone's entities, after a build. Main thread.
     */
    protected void spawnEntities(Build build) {
    }

    /**
     * Removes what {@link #spawnEntities} spawned, before a rebuild. Main thread.
     */
    protected void removeEntities() {
    }

    /**
     * Called every tick for each tester inside the zone.
     */
    protected void tick(Tester tester, Player player) {
    }

    /**
     * The items given when entering the zone. Food is added by the stage.
     */
    public List<ItemStack> kit() {
        return List.of();
    }

    /**
     * Boots to wear in the zone, or {@code null}.
     */
    public @Nullable ItemStack boots() {
        return null;
    }

    /**
     * Whether testers may place a block at this world position (the stage cancels it everywhere else).
     */
    public boolean allowsPlacing(int x, int y, int z) {
        return false;
    }

    /**
     * Whether testers may break the block at this world position.
     */
    public boolean allowsBreaking(int x, int y, int z) {
        return false;
    }

    /**
     * Whether the zone has the usual entrance with a pad back to the hub.
     */
    protected boolean hasExit() {
        return true;
    }

    /**
     * Whether testers may empty and fill buckets here.
     */
    public boolean allowsBuckets() {
        return false;
    }

    // ---------------------------------------------------------------- shared building

    /**
     * The entrance platform with its pad back to the hub, and the zone's pads.
     */
    final void buildCommon(Build build) {
        if (hasExit()) {
            build.fill(-5, -1, -5, 5, -1, 5, Material.SMOOTH_STONE);
            build.sign(-4, 0, 0, BlockFace.EAST, "", "Back to", "the hub");
            build.sign(0, 0, 3, BlockFace.NORTH, name, "", "/pg summary", "/pg reset");
        }
        for (Pad pad : pads) {
            build.set(pad.x(), pad.y() - 1, pad.z(), pad.base());
            build.set(pad.x(), pad.y(), pad.z(), pad.plate());
            if (!pad.label().isEmpty()) {
                build.sign(pad.x() - 1, pad.y(), pad.z(), BlockFace.WEST, pad.label().split("\n"));
            }
        }
    }

    final List<Pad> allPads() {
        List<Pad> all = new ArrayList<>(pads);
        if (!hasExit()) {
            return all;
        }
        all.add(new Pad(-3, 0, 0, Material.LIGHT_WEIGHTED_PRESSURE_PLATE, Material.GOLD_BLOCK, "",
                player -> stage.sendToHub(player)));
        return all;
    }

    // ---------------------------------------------------------------- coordinates

    public final World world() {
        return world;
    }

    public final int originX() {
        return ox;
    }

    public final int originY() {
        return oy;
    }

    public final int originZ() {
        return oz;
    }

    public final Location at(double x, double y, double z) {
        return new Location(world, ox + x, oy + y, oz + z);
    }

    /**
     * Where testers arrive, facing east.
     */
    public Location spawn() {
        Location spawn = at(0.5, 0, 0.5);
        spawn.setYaw(-90f);
        return spawn;
    }

    public final boolean contains(Location location) {
        return location.getWorld() == world
                && bounds().contains(location.getX() - ox, location.getY() - oy, location.getZ() - oz);
    }

    /**
     * Whether a block (world coordinates) is inside {@code box} (zone coordinates).
     */
    public final boolean inside(Box box, int x, int y, int z) {
        return box.containsBlock(x - ox, y - oy, z - oz);
    }

    public final boolean inside(Box box, Location location) {
        return location.getWorld() == world
                && box.contains(location.getX() - ox, location.getY() - oy, location.getZ() - oz);
    }

    public final @Nullable Station stationAt(Location location) {
        for (Station station : stations) {
            if (inside(station.area(), location)) {
                return station;
            }
        }
        return null;
    }

    public final List<Station> stations() {
        return Collections.unmodifiableList(stations);
    }

    public final List<Task> tasks() {
        return Collections.unmodifiableList(tasks);
    }

    public final @Nullable Task task(String taskId) {
        for (Task task : tasks) {
            if (task.id().equals(taskId)) {
                return task;
            }
        }
        return null;
    }

    public final Build builder() {
        return new Build(world, ox, oy, oz);
    }
}
