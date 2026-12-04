package me.raph.anticheat.stage.zone;

import me.raph.anticheat.stage.Build;
import me.raph.anticheat.stage.Style;
import me.raph.anticheat.stage.Task;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/**
 * Surfaces museum (catalog GL-08, GL-12, GL-14 to GL-16, JV-03, JV-04): one lane per walkable surface and odd
 * height, to walk, sprint-jump and sneak along.
 */
public final class SurfacesZone extends LaneZone {

    public SurfacesZone() {
        super("surfaces", "Surfaces museum");
    }

    @Override
    int length() {
        return 20;
    }

    @Override
    protected void define() {
        lane("stone", "Stone", (b, x, z0, i) -> {
        });
        lane("slabs", "Slab steps", (b, x, z0, i) -> {
            if (i % 4 < 2) {
                across(b, x, 0, z0, "stone_slab[type=bottom]");
            }
        });
        lane("stairs", "Stairs", (b, x, z0, i) -> {
            switch (i % 4) {
                case 0 -> across(b, x, 0, z0, "stone_brick_stairs[facing=east,half=bottom]");
                case 1 -> across(b, x, 0, z0, "stone_bricks");
                case 2 -> across(b, x, 0, z0, "stone_brick_stairs[facing=west,half=bottom]");
                default -> {
                }
            }
        });
        lane("snow", "Snow layers", (b, x, z0, i) -> across(b, x, 0, z0, "snow[layers=" + (1 + i % 8) + "]"));
        lane("carpet", "Carpet", (b, x, z0, i) -> across(b, x, 0, z0, "white_carpet"));
        lane("trapdoors", "Trapdoors", (b, x, z0, i) -> {
            if (i % 2 == 0) {
                across(b, x, 0, z0, "oak_trapdoor[half=bottom,open=false,facing=east]");
            }
        });
        lane("beds", "Beds", (b, x, z0, i) -> {
            switch (i % 3) {
                case 0 -> across(b, x, 0, z0, "red_bed[facing=east,part=foot]");
                case 1 -> across(b, x, 0, z0, "red_bed[facing=east,part=head]");
                default -> {
                }
            }
        });
        lane("odd", "Chests, tables\nand sensors", (b, x, z0, i) -> {
            switch (i % 6) {
                case 0 -> across(b, x, 0, z0, "chest[facing=west,type=single]");
                case 2 -> across(b, x, 0, z0, "enchanting_table");
                case 4 -> across(b, x, 0, z0, "daylight_detector");
                default -> {
                }
            }
        });
        lane("path", "Path and\nfarmland", (b, x, z0, i) ->
                across(b, x, -1, z0, i % 2 == 0 ? "dirt_path" : "farmland[moisture=7]"));
        lane("soul-sand", "Soul sand", (b, x, z0, i) -> across(b, x, -1, z0, "soul_sand"));
        lane("honey", "Honey", (b, x, z0, i) -> across(b, x, -1, z0, "honey_block"));
        lane("mud", "Mud", (b, x, z0, i) -> across(b, x, -1, z0, "mud"));
        lane("cobwebs", "Cobwebs", (b, x, z0, i) -> {
            if (i % 4 == 2) {
                across(b, x, 0, z0, "cobweb");
            }
        });
        lane("powder-snow", "Powder snow\n(boots on)", (b, x, z0, i) -> {
            if (i >= 2 && i < length() - 2) {
                across(b, x, -1, z0, "powder_snow");
                across(b, x, -2, z0, "powder_snow");
                across(b, x, -3, z0, "stone");
            }
        });
        lane("slime", "Slime", (b, x, z0, i) -> across(b, x, -1, z0, "slime_block"));
        lane("magma", "Magma", (b, x, z0, i) -> across(b, x, -1, z0, "magma_block"));
        lane("fences", "Fence tops", (b, x, z0, i) -> {
            if (i == 0) {
                across(b, x, 0, z0, "stone_bricks");
                return;
            }
            for (int dz = 0; dz < LANE_WIDTH; dz++) {
                b.set(x, 0, z0 + dz, "oak_fence[west=" + (i > 1) + ",east=" + (i < length() - 1) + ",north="
                        + (dz > 0) + ",south=" + (dz < LANE_WIDTH - 1) + "]");
            }
        });
        lane("walls", "Wall tops", (b, x, z0, i) -> {
            if (i == 0) {
                across(b, x, 0, z0, "stone_bricks");
                return;
            }
            for (int dz = 0; dz < LANE_WIDTH; dz++) {
                b.set(x, 0, z0 + dz, "cobblestone_wall[up=true,west=" + wall(i > 1) + ",east="
                        + wall(i < length() - 1) + ",north=" + wall(dz > 0) + ",south=" + wall(dz < LANE_WIDTH - 1)
                        + "]");
            }
        });
        lane("scaffolding", "Scaffolding", (b, x, z0, i) ->
                across(b, x, -1, z0, "scaffolding[distance=0,bottom=false]"));
        lane("lily-pads", "Lily pads", (b, x, z0, i) -> {
            across(b, x, -2, z0, "stone");
            across(b, x, -1, z0, "water");
            across(b, x, 0, z0, "lily_pad");
        });

        String[] steps = {"slabs", "stairs", "snow", "carpet", "trapdoors", "beds", "odd", "path"};
        tasks.add(Task.runs("steps-walk", "Walk the step lanes", Style.ANY, steps));
        tasks.add(Task.runs("steps-sprint-jump", "Sprint-jump the step lanes", Style.SPRINT_JUMP, steps));
        tasks.add(Task.runs("steps-sneak", "Sneak slabs, stairs, snow", Style.SNEAK, "slabs", "stairs", "snow"));
        tasks.add(Task.runs("slow", "Cross the slow lanes", Style.ANY, "soul-sand", "honey", "mud", "cobwebs",
                "powder-snow"));
        tasks.add(Task.runs("slow-sprint", "Sprint soul sand, honey, mud", Style.SPRINT, "soul-sand", "honey",
                "mud"));
        tasks.add(Task.runs("bouncy", "Cross slime and magma", Style.ANY, "slime", "magma"));
        tasks.add(Task.runs("slime-jump", "Sprint-jump the slime lane", Style.SPRINT_JUMP, "slime"));
        tasks.add(Task.runs("tops", "Walk the narrow tops", Style.ANY, "fences", "walls", "scaffolding",
                "lily-pads"));
    }

    private static String wall(boolean connected) {
        return connected ? "low" : "none";
    }

    private static void across(Build build, int x, int y, int z0, String data) {
        for (int dz = 0; dz < LANE_WIDTH; dz++) {
            build.set(x, y, z0 + dz, data);
        }
    }

    @Override
    public java.util.List<ItemStack> kit() {
        return java.util.List.of();
    }

    @Override
    public ItemStack boots() {
        return new ItemStack(Material.LEATHER_BOOTS);
    }
}
