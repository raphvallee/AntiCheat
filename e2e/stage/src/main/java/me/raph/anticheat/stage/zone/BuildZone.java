package me.raph.anticheat.stage.zone;

import me.raph.anticheat.stage.Box;
import me.raph.anticheat.stage.Build;
import me.raph.anticheat.stage.Station;
import me.raph.anticheat.stage.Task;
import me.raph.anticheat.stage.Zone;
import me.raph.anticheat.stage.Tester;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Build yard (catalog BI-01 to BI-17): a wall of every kind of block to mine (each one grows back), a lane ending
 * over the void with a water net below to bridge out from, a pillar field, and a protected pad where the server
 * cancels every break and place. Blocks testers place vanish after a few minutes.
 */
public final class BuildZone extends Zone implements Listener {

    static final List<String> WALL = List.of("stone", "deepslate[axis=y]", "cobblestone", "dirt", "grass_block",
            "sand", "gravel", "oak_log[axis=y]", "oak_planks", "glass", "obsidian", "netherrack", "end_stone",
            "white_wool", "oak_leaves[persistent=true]", "clay", "snow_block", "soul_sand", "cobweb", "iron_ore");
    static final int WALL_X = 10;
    static final int WALL_Z = -10;
    static final Box WALL_BOX = Box.of(WALL_X, 0, WALL_Z, WALL_X, 1, WALL_Z + 19);
    static final int EDGE_X = 20;
    static final Box BRIDGE_BOX = Box.of(EDGE_X + 1, -2, 12, 62, 4, 16);
    static final Box PILLAR_BOX = Box.of(28, 0, -10, 36, 30, -2);
    static final Box PROTECTED_BOX = Box.of(28, -1, 3, 32, 4, 7);
    static final int NET_Y = -12;
    static final long PLACED_LIFETIME_MS = 3L * 60L * 1000L;
    static final long REGROW_TICKS = 200L;

    /**
     * Blocks placed by testers, and when.
     */
    private final Map<Block, Long> placed = new HashMap<>();

    public BuildZone() {
        super("build", "Build yard");
    }

    @Override
    protected void define() {
        stations.add(Station.area("wall", "Mining wall", Box.of(6, -1, WALL_Z - 1, WALL_X + 1, 4, WALL_Z + 20)));
        stations.add(Station.area("walkway", "Bridging walkway", Box.of(10, -1, 13, EDGE_X, 4, 15)));
        stations.add(Station.area("bridge", "Over the void", BRIDGE_BOX));
        stations.add(Station.area("net", "Net", Box.of(EDGE_X - 4, NET_Y - 1, 6, 62, -3, 22)));
        stations.add(Station.area("pillar", "Pillar field", PILLAR_BOX));
        stations.add(Station.area("protected", "Protected pad", PROTECTED_BOX));
        tasks.add(Task.counted("wall", "Mine every block on the wall", WALL.size()));
        tasks.add(Task.once("bridge", "Bridge 16 blocks out"));
        tasks.add(Task.counted("jump-bridge", "Place 8 blocks mid-jump", 8));
        tasks.add(Task.once("pillar", "Pillar up 10 blocks"));
        tasks.add(Task.once("protected-break", "Try to break a protected block"));
        tasks.add(Task.once("protected-place", "Try to build on it"));
        stage.plugin().getServer().getScheduler().runTaskTimer(stage.plugin(), this::expirePlaced, 100L, 100L);
    }

    @Override
    public Box bounds() {
        return Box.of(-6, NET_Y - 2, -13, 64, 40, 23);
    }

    @Override
    protected void build(Build build) {
        placed.clear();
        build.fill(6, -1, -12, 44, -1, 12, Material.STONE);
        for (int i = 0; i < WALL.size(); i++) {
            build.set(WALL_X, 0, WALL_Z + i, WALL.get(i));
            build.set(WALL_X, 1, WALL_Z + i, WALL.get(i));
        }
        build.fill(WALL_X + 1, 0, WALL_Z - 1, WALL_X + 1, 2, WALL_Z + 20, Material.BEDROCK);
        build.sign(WALL_X - 2, 0, WALL_Z - 1, BlockFace.WEST, "Mining wall", "Mine one of each", "(grows back)");

        build.fill(10, -1, 13, EDGE_X, -1, 15, Material.STONE_BRICKS);
        build.fill(EDGE_X - 4, NET_Y - 1, 6, 62, NET_Y - 1, 22, Material.STONE);
        build.fill(EDGE_X - 4, NET_Y, 6, 62, NET_Y, 22, Material.WATER);
        build.sign(10, 0, 13, BlockFace.WEST, "Bridging lane", "Bridge out over", "the void. The net", "brings you back");

        build.fill(PILLAR_BOX.minX(), -1, PILLAR_BOX.minZ(), PILLAR_BOX.maxX(), -1, PILLAR_BOX.maxZ(),
                Material.SMOOTH_STONE);
        build.sign(PILLAR_BOX.minX(), 0, PILLAR_BOX.minZ(), BlockFace.WEST, "Pillar field", "Pillar up 10");

        build.fill(PROTECTED_BOX.minX(), -1, PROTECTED_BOX.minZ(), PROTECTED_BOX.maxX(), -1, PROTECTED_BOX.maxZ(),
                Material.GOLD_BLOCK);
        build.fill(30, 0, 5, 30, 2, 5, Material.GOLD_BLOCK);
        build.sign(PROTECTED_BOX.minX() - 1, 0, PROTECTED_BOX.minZ(), BlockFace.WEST, "Protected", "The server",
                "cancels breaks", "and places here");
    }

    @Override
    public List<ItemStack> kit() {
        return List.of(new ItemStack(Material.DIAMOND_PICKAXE), new ItemStack(Material.DIAMOND_SHOVEL),
                new ItemStack(Material.DIAMOND_AXE), new ItemStack(Material.SHEARS),
                new ItemStack(Material.STONE, 64), new ItemStack(Material.STONE, 64),
                new ItemStack(Material.WHITE_WOOL, 64), new ItemStack(Material.OAK_PLANKS, 64),
                new ItemStack(Material.SAND, 64));
    }

    // ---------------------------------------------------------------- rules

    private boolean in(Box box, int x, int y, int z) {
        return inside(box, x, y, z);
    }

    @Override
    public boolean allowsPlacing(int x, int y, int z) {
        return !in(PROTECTED_BOX, x, y, z) && !in(WALL_BOX, x, y, z);
    }

    @Override
    public boolean allowsBreaking(int x, int y, int z) {
        return in(WALL_BOX, x, y, z) || placed.containsKey(world().getBlockAt(x, y, z));
    }

    // ---------------------------------------------------------------- evidence

    @Override
    protected void tick(Tester tester, Player player) {
        Location location = player.getLocation();
        if (location.getY() < originY() - 6 && location.getBlock().getType() == Material.WATER) {
            Location back = at(12.5, 0, 14.5);
            back.setYaw(-90f);
            player.setFallDistance(0f);
            player.teleport(back);
            return;
        }
        if (inside(PILLAR_BOX, location) && location.getY() - originY() >= 10.0
                && location.clone().subtract(0.0, 0.05, 0.0).getBlock().getType().isSolid()) {
            stage.complete(player, this, "pillar");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlace(BlockPlaceEvent event) {
        Block block = event.getBlock();
        Player player = event.getPlayer();
        if (block.getWorld() != world() || !contains(block.getLocation())) {
            return;
        }
        if (event.isCancelled()) {
            if (in(PROTECTED_BOX, block.getX(), block.getY(), block.getZ())) {
                stage.complete(player, this, "protected-place");
            }
            return;
        }
        placed.put(block, System.currentTimeMillis());
        if (in(BRIDGE_BOX, block.getX(), block.getY(), block.getZ())
                && block.getX() - originX() - EDGE_X >= 16) {
            stage.complete(player, this, "bridge");
        }
        if (!onGround(player)) {
            Tester tester = stage.tester(player);
            if (tester != null) {
                int[] count = tester.scratch("jump-places", () -> new int[1]);
                stage.progress(player, this, "jump-bridge", String.valueOf(++count[0]));
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static boolean onGround(Player player) {
        return player.isOnGround();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (block.getWorld() != world() || !contains(block.getLocation())) {
            return;
        }
        if (event.isCancelled()) {
            if (in(PROTECTED_BOX, block.getX(), block.getY(), block.getZ())) {
                stage.complete(event.getPlayer(), this, "protected-break");
            }
            return;
        }
        placed.remove(block);
        if (in(WALL_BOX, block.getX(), block.getY(), block.getZ())) {
            event.setDropItems(false);
            int index = block.getZ() - originZ() - WALL_Z;
            stage.progress(event.getPlayer(), this, "wall", WALL.get(index).replaceAll("\\[.*", ""));
            int y = block.getY() - originY();
            stage.plugin().getServer().getScheduler().runTaskLater(stage.plugin(), () -> {
                if (block.getType().isAir()) {
                    builder().set(WALL_X, y, WALL_Z + index, WALL.get(index));
                }
            }, REGROW_TICKS);
        }
    }

    /**
     * Takes away the blocks testers placed a few minutes ago, so the yard stays usable.
     */
    private void expirePlaced() {
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<Block, Long>> it = placed.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Block, Long> entry = it.next();
            if (now - entry.getValue() > PLACED_LIFETIME_MS) {
                entry.getKey().setType(Material.AIR, false);
                it.remove();
            }
        }
    }
}
