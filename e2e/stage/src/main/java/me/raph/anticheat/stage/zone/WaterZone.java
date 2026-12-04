package me.raph.anticheat.stage.zone;

import me.raph.anticheat.stage.Box;
import me.raph.anticheat.stage.Build;
import me.raph.anticheat.stage.Pad;
import me.raph.anticheat.stage.Station;
import me.raph.anticheat.stage.Style;
import me.raph.anticheat.stage.Task;
import me.raph.anticheat.stage.Zone;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Water world (catalog FD-01 to FD-10): a deep pool with a bubble column up and a magma column down, a current over
 * three steps, a waterfall to swim up, waterlogged blocks to wade through, and a lava strip (Fire Resistance from
 * the pad before it).
 */
public final class WaterZone extends Zone {

    static final String WATERLOGGED_DATA = "stone_slab[type=bottom,waterlogged=true];"
            + "stone_brick_stairs[facing=east,half=bottom,waterlogged=true];"
            + "oak_trapdoor[half=bottom,open=false,facing=east,waterlogged=true];"
            + "lantern[hanging=false,waterlogged=true];"
            + "glass_pane[waterlogged=true];"
            + "iron_bars[waterlogged=true];"
            + "sea_pickle[pickles=2,waterlogged=true]";

    public WaterZone() {
        super("water", "Water world");
    }

    @Override
    protected void define() {
        // Columns before the pool: the first station that contains a tester names where they are.
        stations.add(Station.run("bubble-up", "Bubble column up", Box.of(11, -8, -1, 13, 3, 1),
                Box.of(11, -8, -1, 13, -6, 1), Box.of(11, 0, -1, 13, 3, 1)));
        stations.add(Station.run("bubble-down", "Magma column down", Box.of(18, -8, -1, 20, 3, 1),
                Box.of(18, -2, -1, 20, 0, 1), Box.of(18, -8, -1, 20, -7, 1)));
        stations.add(Station.run("pool", "Deep pool", Box.of(8, -9, -4, 23, 2, 4), Box.of(8, -9, -4, 9, 2, 4),
                Box.of(22, -9, -4, 23, 2, 4)));
        stations.add(Station.run("current", "Current", Box.of(8, -4, 8, 31, 2, 10), Box.of(8, -4, 8, 9, 2, 10),
                Box.of(30, -4, 8, 31, 2, 10)));
        stations.add(Station.run("waterfall", "Waterfall", Box.of(36, -1, -1, 42, 10, 1),
                Box.of(36, 0, -1, 38, 1, 1), Box.of(39, 7, -1, 42, 9, 1)));
        stations.add(Station.run("waterlogged", "Waterlogged blocks", Box.of(46, -2, -2, 57, 3, 2),
                Box.of(46, -2, -2, 47, 3, 2), Box.of(56, -2, -2, 57, 3, 2)));
        stations.add(Station.run("lava", "Lava strip", Box.of(62, -2, -1, 73, 3, 1), Box.of(62, -2, -1, 63, 3, 1),
                Box.of(72, -2, -1, 73, 3, 1)));

        pads.add(new Pad(60, 0, 0, Material.LIGHT_WEIGHTED_PRESSURE_PLATE, Material.ORANGE_CONCRETE,
                "Fire\nResistance", player -> {
            player.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 60 * 20, 0));
            player.sendActionBar(Component.text("Fire Resistance for 60 s", NamedTextColor.GOLD));
        }));

        tasks.add(Task.runs("pool", "Swim across the deep pool", Style.ANY, "pool"));
        tasks.add(Task.runs("pool-sprint", "Sprint-swim across it", Style.SPRINT, "pool"));
        tasks.add(Task.runs("bubble-up", "Ride a bubble column up", Style.ANY, "bubble-up"));
        tasks.add(Task.runs("bubble-down", "Sink with a magma column", Style.ANY, "bubble-down"));
        tasks.add(Task.runs("current", "Ride the current", Style.ANY, "current"));
        tasks.add(Task.runs("waterfall", "Swim up the waterfall", Style.ANY, "waterfall"));
        tasks.add(Task.runs("waterlogged", "Wade the waterlogged blocks", Style.ANY, "waterlogged"));
        tasks.add(Task.runs("lava", "Cross the lava (pad first)", Style.ANY, "lava"));
    }

    @Override
    public Box bounds() {
        return Box.of(-6, -10, -7, 78, 10, 13);
    }

    @Override
    protected void build(Build build) {
        build.fill(6, -1, -7, 76, -1, 12, Material.STONE);

        // Deep pool, 8 deep, with a bubble column up (soul sand) and one down (magma).
        build.fill(7, -9, -5, 24, -1, 5, Material.STONE);
        build.fill(8, -8, -4, 23, -1, 4, Material.WATER);
        build.set(12, -9, 0, Material.SOUL_SAND);
        build.fill(12, -8, 0, 12, -1, 0, "bubble_column[drag=false]");
        build.set(19, -9, 0, Material.MAGMA_BLOCK);
        build.fill(19, -8, 0, 19, -1, 0, "bubble_column[drag=true]");
        build.sign(7, 0, -4, BlockFace.WEST, "Deep pool", "Swim across");
        build.sign(12, 0, -5, BlockFace.SOUTH, "Bubble column", "up: dive to", "its bottom");
        build.sign(19, 0, -5, BlockFace.SOUTH, "Magma column", "down: get in", "at the top");

        // Current: three steps down, water placed with updates so it flows.
        build.fill(7, -5, 7, 32, -1, 11, Material.STONE);
        build.fill(8, -1, 8, 15, -1, 10, Material.AIR);
        build.fill(16, -2, 8, 23, -1, 10, Material.AIR);
        build.fill(24, -3, 8, 31, -1, 10, Material.AIR);
        for (int z = 8; z <= 10; z++) {
            build.updated(8, -1, z, Material.WATER);
        }
        build.sign(7, 0, 8, BlockFace.WEST, "Current", "Ride it east");

        // Waterfall: a column of falling water against a cliff, a source on top in a glass cup.
        build.fill(39, -1, -1, 42, 6, 1, Material.STONE);
        build.fill(38, 0, 0, 38, 5, 0, "water[level=8]");
        build.set(38, 6, 0, Material.WATER);
        build.set(37, 6, 0, Material.GLASS);
        build.set(38, 6, -1, Material.GLASS);
        build.set(38, 6, 1, Material.GLASS);
        build.sign(36, 0, -1, BlockFace.WEST, "Waterfall", "Swim up it", "(hold jump)");

        // Waterlogged blocks in 1-deep water.
        build.fill(46, -2, -2, 57, -2, 2, Material.STONE);
        build.fill(46, -1, -2, 57, -1, 2, Material.WATER);
        String[] waterlogged = WATERLOGGED_DATA.split(";");
        int index = 0;
        int row = 0;
        for (int x = 47; x <= 56; x += 2, row++) {
            int[] zs = row % 2 == 0 ? new int[]{-2, 0, 2} : new int[]{-1, 1};
            for (int z : zs) {
                build.set(x, -1, z, waterlogged[index++ % waterlogged.length]);
            }
        }
        build.sign(45, 0, -2, BlockFace.WEST, "Waterlogged", "blocks", "Wade across");

        // Lava strip.
        build.fill(62, -2, -1, 73, -2, 1, Material.STONE);
        build.fill(62, -1, -1, 73, -1, 1, Material.LAVA);
        build.sign(61, 0, -1, BlockFace.WEST, "Lava strip", "Pad first:", "Fire Resistance");
    }
}
