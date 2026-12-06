package me.raph.anticheat.util;

import org.bukkit.Material;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.function.BiPredicate;

import static org.junit.jupiter.api.Assertions.*;

class BlockKindsTest {

    /**
     * One material per tag, so each test knows exactly what the scan sees. Unknown tag names fail loudly.
     */
    static final BlockKinds.TagSource FAKE_TAGS = fakeTags((tag, type) -> switch (tag) {
        case "stairs" -> type == Material.OAK_STAIRS;
        case "slabs" -> type == Material.OAK_SLAB;
        case "ice" -> type == Material.ICE;
        case "beds" -> type == Material.RED_BED;
        case "climbable" -> type == Material.LADDER;
        default -> throw new IllegalArgumentException("Unknown tag " + tag);
    });

    /**
     * A stand-in for the server: {@code tagged} answers the tags, and the three air materials are air.
     */
    static BlockKinds.TagSource fakeTags(BiPredicate<String, Material> tagged) {
        return new BlockKinds.TagSource() {
            @Override
            public boolean isTagged(String tag, Material type) {
                return tagged.test(tag, type);
            }

            @Override
            public boolean isAir(Material type) {
                return type == Material.AIR || type == Material.CAVE_AIR || type == Material.VOID_AIR;
            }
        };
    }

    @AfterEach
    void restoreTags() {
        BlockKinds.useTags(BlockKinds.BUKKIT_TAGS);
    }

    @Test
    void materialsGetTheirFlags() {
        BlockKinds.useTags(FAKE_TAGS);
        assertEquals(BlockKinds.STEP, BlockKinds.flags(Material.OAK_STAIRS));
        assertEquals(BlockKinds.STEP, BlockKinds.flags(Material.OAK_SLAB));
        assertEquals(BlockKinds.ICE, BlockKinds.flags(Material.ICE));
        assertEquals(BlockKinds.CLIMBABLE, BlockKinds.flags(Material.LADDER));
        assertEquals(BlockKinds.BOUNCE, BlockKinds.flags(Material.RED_BED));
        assertEquals(BlockKinds.SOUL, BlockKinds.flags(Material.SOUL_SAND));
        assertEquals(BlockKinds.SOUL, BlockKinds.flags(Material.SOUL_SOIL));
        assertEquals(BlockKinds.BOUNCE, BlockKinds.flags(Material.SLIME_BLOCK));
        assertEquals(BlockKinds.WEB, BlockKinds.flags(Material.COBWEB));
        assertEquals(BlockKinds.LIQUID, BlockKinds.flags(Material.WATER));
        assertEquals(0, BlockKinds.flags(Material.STONE));
    }

    @Test
    void airMaterialsGetTheAirFlagAndNothingElse() {
        BlockKinds.useTags(FAKE_TAGS);
        assertEquals(BlockKinds.AIR, BlockKinds.flags(Material.AIR));
        assertEquals(BlockKinds.AIR, BlockKinds.flags(Material.CAVE_AIR));
        assertEquals(BlockKinds.AIR, BlockKinds.flags(Material.VOID_AIR));
    }

    @Test
    void everyWebAndLiquidMaterialIsFlagged() {
        BlockKinds.useTags(FAKE_TAGS);
        for (Material type : new Material[]{Material.POWDER_SNOW, Material.SWEET_BERRY_BUSH, Material.HONEY_BLOCK}) {
            assertEquals(BlockKinds.WEB, BlockKinds.flags(type), type.name());
        }
        for (Material type : new Material[]{Material.LAVA, Material.BUBBLE_COLUMN, Material.KELP,
                Material.KELP_PLANT, Material.SEAGRASS, Material.TALL_SEAGRASS}) {
            assertEquals(BlockKinds.LIQUID, BlockKinds.flags(type), type.name());
        }
    }

    @Test
    void clearMakesAChangedTagSourceTakeEffect() {
        Set<Material> stairs = new HashSet<>(Set.of(Material.OAK_STAIRS));
        BlockKinds.useTags(fakeTags((tag, type) -> tag.equals("stairs") && stairs.contains(type)));
        assertEquals(BlockKinds.STEP, BlockKinds.flags(Material.OAK_STAIRS));

        stairs.clear();
        assertEquals(BlockKinds.STEP, BlockKinds.flags(Material.OAK_STAIRS), "answers stay until clear()");
        BlockKinds.clear();
        assertEquals(0, BlockKinds.flags(Material.OAK_STAIRS));
    }

    @Test
    void replacingTheTagSourceForgetsTheOldAnswers() {
        BlockKinds.useTags(FAKE_TAGS);
        assertEquals(BlockKinds.ICE, BlockKinds.flags(Material.ICE));

        BlockKinds.useTags(fakeTags((tag, type) -> false));
        assertEquals(0, BlockKinds.flags(Material.ICE));
    }
}
