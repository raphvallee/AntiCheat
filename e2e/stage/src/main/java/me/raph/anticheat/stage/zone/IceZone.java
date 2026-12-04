package me.raph.anticheat.stage.zone;

import me.raph.anticheat.stage.Build;
import me.raph.anticheat.stage.Style;
import me.raph.anticheat.stage.Task;
import org.bukkit.Material;

/**
 * Ice rink (catalog GL-12 and the Line's ice group): ice, packed ice and blue ice, in the open and under a
 * 2-block ceiling (jumping hits the head at once).
 */
public final class IceZone extends LaneZone {

    public IceZone() {
        super("ice", "Ice rink");
    }

    @Override
    int length() {
        return 40;
    }

    @Override
    int runOut() {
        return 14;
    }

    @Override
    protected void define() {
        for (boolean roof : new boolean[]{false, true}) {
            for (String ice : new String[]{"ice", "packed_ice", "blue_ice"}) {
                String id = ice.replace('_', '-') + (roof ? "-roof" : "");
                String name = ice.replace('_', ' ') + (roof ? "\nunder a roof" : "");
                lane(id, Character.toUpperCase(name.charAt(0)) + name.substring(1), (b, x, z0, i) -> {
                    across(b, x, -1, z0, Material.valueOf(ice.toUpperCase(java.util.Locale.ROOT)));
                    if (roof) {
                        across(b, x, 2, z0, Material.GLASS);
                    }
                });
            }
        }
        tasks.add(Task.runs("open-sprint", "Sprint the open lanes", Style.SPRINT, "ice", "packed-ice",
                "blue-ice"));
        tasks.add(Task.runs("open-sprint-jump", "Sprint-jump the open lanes", Style.SPRINT_JUMP, "ice",
                "packed-ice", "blue-ice"));
        tasks.add(Task.runs("roof-sprint-jump", "Sprint-jump under the roofs", Style.SPRINT_JUMP, "ice-roof",
                "packed-ice-roof", "blue-ice-roof"));
        tasks.add(Task.runs("roof-walk", "Walk the roofed lanes", Style.WALK, "ice-roof", "packed-ice-roof",
                "blue-ice-roof"));
        tasks.add(Task.runs("blue-sneak", "Sneak across blue ice", Style.SNEAK, "blue-ice"));
    }

    private static void across(Build build, int x, int y, int z0, Material material) {
        for (int dz = 0; dz < LANE_WIDTH; dz++) {
            build.set(x, y, z0 + dz, material);
        }
    }
}
