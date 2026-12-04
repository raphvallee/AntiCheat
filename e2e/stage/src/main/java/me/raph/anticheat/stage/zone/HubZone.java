package me.raph.anticheat.stage.zone;

import me.raph.anticheat.stage.Box;
import me.raph.anticheat.stage.Build;
import me.raph.anticheat.stage.Pad;
import me.raph.anticheat.stage.Zone;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import java.util.ArrayList;
import java.util.List;

/**
 * Where every session starts: one pad per zone, each with its sign.
 */
public final class HubZone extends Zone {

    private static final Material[] PAD_BASES = {Material.WHITE_CONCRETE, Material.LIGHT_BLUE_CONCRETE,
            Material.LIME_CONCRETE, Material.BLUE_CONCRETE, Material.ORANGE_CONCRETE, Material.MAGENTA_CONCRETE,
            Material.RED_CONCRETE, Material.YELLOW_CONCRETE};

    private final List<Zone> linked = new ArrayList<>();

    public HubZone() {
        super("hub", "Hub");
    }

    @Override
    protected void define() {
    }

    /**
     * Adds a pad to each zone. Called once by the stage, after every zone was placed.
     */
    public void link(List<Zone> zones) {
        linked.addAll(zones);
        for (int i = 0; i < zones.size(); i++) {
            Zone zone = zones.get(i);
            pads.add(new Pad(padX(i), 0, 6, Material.POLISHED_BLACKSTONE_PRESSURE_PLATE,
                    PAD_BASES[i % PAD_BASES.length], "", player -> stage.sendToZone(player, zone)));
        }
    }

    private static int padX(int index) {
        return 7 - index * 2;
    }

    @Override
    public Box bounds() {
        return Box.of(-12, -2, -12, 12, 10, 12);
    }

    @Override
    protected boolean hasExit() {
        return false;
    }

    @Override
    public Location spawn() {
        Location spawn = at(0.5, 0, 0.5);
        spawn.setYaw(0f);
        return spawn;
    }

    @Override
    protected void build(Build build) {
        build.fill(-12, -1, -12, 12, -1, 12, Material.POLISHED_ANDESITE);
        build.fill(-12, -1, -12, 12, -1, -12, Material.STONE_BRICKS);
        build.fill(-12, -1, 12, 12, -1, 12, Material.STONE_BRICKS);
        build.fill(-12, -1, -12, -12, -1, 12, Material.STONE_BRICKS);
        build.fill(12, -1, -12, 12, -1, 12, Material.STONE_BRICKS);
        build.fill(-10, 0, 8, 10, 2, 8, Material.STONE_BRICKS);
        for (int i = 0; i < linked.size(); i++) {
            Zone zone = linked.get(i);
            String[] words = zone.name().split(" ", 2);
            build.sign(padX(i), 0, 7, BlockFace.NORTH, "", words[0], words.length > 1 ? words[1] : "",
                    zone.tasks().size() + " tasks");
        }
        build.sign(0, 0, 3, BlockFace.NORTH, "Proving Ground", "Step on a pad", "to enter a zone", "/pg summary");
    }
}
