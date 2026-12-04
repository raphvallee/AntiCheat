package me.raph.anticheat.stage.zone;

import me.raph.anticheat.stage.Box;
import me.raph.anticheat.stage.Build;
import me.raph.anticheat.stage.Pad;
import me.raph.anticheat.stage.Station;
import me.raph.anticheat.stage.Style;
import me.raph.anticheat.stage.Task;
import me.raph.anticheat.stage.Zone;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Drop tower (catalog FL-01 to FL-06): ledges 3, 10, 20, 40 and 60 blocks high (reached by the pads at the
 * entrance), each above a row of 2x2 landings: water, hay, slime, bed, honey, powder snow, cobweb and plain ground.
 * Railings leave openings only above the landings. A water bucket is in the kit for clutches.
 */
public final class DropZone extends Zone implements Listener {

    record Landing(String id, String label) {
    }

    record Ledge(int height, int cellX, List<Integer> landings) {
    }

    static final List<Landing> LANDINGS = List.of(new Landing("water", "water"), new Landing("hay", "hay"),
            new Landing("slime", "slime"), new Landing("bed", "a bed"), new Landing("honey", "honey"),
            new Landing("powder-snow", "powder snow"), new Landing("cobweb", "cobwebs"),
            new Landing("ground", "the ground"));
    static final int ROW_PITCH = 10;
    static final int FIRST_CELL_X = 12;
    static final int LAST_Z = (LANDINGS.size() - 1) * 4 + 1;

    private final List<Ledge> ledges = new ArrayList<>();

    public DropZone() {
        super("drop", "Drop tower");
    }

    @Override
    protected void define() {
        ledge(3, List.of(0, 1, 2, 3, 4, 5, 6, 7));
        ledge(10, List.of(0, 1, 2, 3, 4, 5, 6, 7));
        ledge(20, List.of(0, 1, 2, 3, 4, 5, 6, 7));
        ledge(40, List.of(0, 1, 2, 6));
        ledge(60, List.of(0));
        for (int i = 0; i < ledges.size(); i++) {
            Ledge ledge = ledges.get(i);
            pads.add(new Pad(3, 0, -4 + i * 2, Material.HEAVY_WEIGHTED_PRESSURE_PLATE, Material.IRON_BLOCK,
                    "Ledge\n" + ledge.height() + " blocks", player -> {
                Location top = at(ledge.cellX() - 3 + 0.5, ledge.height(), 0.5);
                top.setYaw(-90f);
                player.setFallDistance(0f);
                player.teleport(top);
            }));
        }
        tasks.add(drops("h3", "Drop 3 onto every landing", ledges.get(0)));
        tasks.add(drops("h10", "Drop 10 onto every landing", ledges.get(1)));
        tasks.add(drops("h20", "Drop 20 onto every landing", ledges.get(2)));
        tasks.add(drops("h40", "Drop 40 into soft landings", ledges.get(3)));
        tasks.add(drops("h60", "Drop 60 into water", ledges.get(4)));
        tasks.add(Task.once("clutch", "Water-bucket clutch from 20+"));
    }

    private void ledge(int height, List<Integer> landings) {
        int cellX = FIRST_CELL_X + ledges.size() * ROW_PITCH;
        ledges.add(new Ledge(height, cellX, landings));
        for (int index : landings) {
            Landing landing = LANDINGS.get(index);
            int z = index * 4;
            stations.add(Station.run("h" + height + "-" + landing.id(), height + " onto " + landing.label(),
                    Box.of(cellX - 2, -3, z, cellX + 1, height + 2, z + 1),
                    Box.of(cellX - 2, height, z, cellX - 1, height + 1, z + 1),
                    Box.of(cellX, -3, z, cellX + 1, 1, z + 1)));
        }
    }

    private static Task drops(String id, String text, Ledge ledge) {
        String[] stations = ledge.landings().stream()
                                  .map(index -> "h" + ledge.height() + "-" + LANDINGS.get(index).id())
                                  .toArray(String[]::new);
        return Task.runs(id, text, Style.ANY, stations);
    }

    @Override
    public Box bounds() {
        return Box.of(-6, -4, -6, FIRST_CELL_X + ROW_PITCH * 5 + 4, 64, LAST_Z + 4);
    }

    @Override
    protected void build(Build build) {
        int east = FIRST_CELL_X + ROW_PITCH * ledges.size();
        build.fill(6, -1, -5, east, -1, LAST_Z + 3, Material.STONE);
        for (Ledge ledge : ledges) {
            int x = ledge.cellX();
            int top = ledge.height() - 1;
            build.fill(x - 4, top, -2, x - 1, top, LAST_Z + 1, Material.SMOOTH_STONE);
            build.fill(x - 1, top + 1, -2, x - 1, top + 2, LAST_Z + 1, Material.GLASS);
            build.fill(x - 4, top + 1, -2, x - 4, top + 2, LAST_Z + 1, Material.GLASS);
            build.fill(x - 4, top + 1, -2, x - 1, top + 2, -2, Material.GLASS);
            build.fill(x - 4, top + 1, LAST_Z + 1, x - 1, top + 2, LAST_Z + 1, Material.GLASS);
            for (int index : ledge.landings()) {
                int z = index * 4;
                build.fill(x - 1, top + 1, z, x - 1, top + 2, z + 1, Material.AIR);
                landing(build, LANDINGS.get(index).id(), x, z);
                build.sign(x - 3, ledge.height(), z, BlockFace.EAST, "", LANDINGS.get(index).label());
            }
        }
    }

    private static void landing(Build build, String id, int x, int z) {
        switch (id) {
            case "water" -> {
                build.fill(x, -2, z, x + 1, -2, z + 1, Material.STONE);
                build.fill(x, -1, z, x + 1, -1, z + 1, Material.WATER);
            }
            case "hay" -> build.fill(x, -1, z, x + 1, -1, z + 1, "hay_block[axis=y]");
            case "slime" -> build.fill(x, -1, z, x + 1, -1, z + 1, Material.SLIME_BLOCK);
            case "bed" -> {
                build.fill(x, 0, z, x + 1, 0, z, "red_bed[facing=south,part=foot]");
                build.fill(x, 0, z + 1, x + 1, 0, z + 1, "red_bed[facing=south,part=head]");
            }
            case "honey" -> build.fill(x, -1, z, x + 1, -1, z + 1, Material.HONEY_BLOCK);
            case "powder-snow" -> {
                build.fill(x, -3, z, x + 1, -3, z + 1, Material.STONE);
                build.fill(x, -2, z, x + 1, -1, z + 1, Material.POWDER_SNOW);
            }
            case "cobweb" -> build.fill(x, 0, z, x + 1, 1, z + 1, Material.COBWEB);
            case "ground" -> build.fill(x, -1, z, x + 1, -1, z + 1, Material.POLISHED_ANDESITE);
            default -> throw new IllegalArgumentException(id);
        }
    }

    @Override
    public List<ItemStack> kit() {
        return List.of(new ItemStack(Material.WATER_BUCKET));
    }

    @Override
    public boolean allowsBuckets() {
        return true;
    }

    /**
     * A clutch: water placed while falling fast. The water is taken away after a few seconds either way.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent event) {
        if (!contains(event.getPlayer().getLocation())) {
            return;
        }
        if (event.getPlayer().getFallDistance() >= 15f) {
            stage.complete(event.getPlayer(), this, "clutch");
        }
        Block placed = event.getBlock();
        stage.plugin().getServer().getScheduler().runTaskLater(stage.plugin(), () -> {
            if (placed.getType() == Material.WATER) {
                placed.setType(Material.AIR);
            }
        }, 100L);
    }
}
