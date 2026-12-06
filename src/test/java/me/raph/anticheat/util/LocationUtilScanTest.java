package me.raph.anticheat.util;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.Waterlogged;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class LocationUtilScanTest {

    private static final double WIDTH = 0.6;
    private static final double HEIGHT = 1.8;
    // Feet at y 64, so the feet row is 63 and the body rows are 64 and 65. At x and z 0.65 the player covers the
    // block column 0 under the feet, and columns 0 and 1 are next to the body.
    private static final double X = 0.65;
    private static final double Y = 64.0;
    private static final double Z = 0.65;

    private final Map<Position, Material> blocks = new HashMap<>();
    private final Set<Position> waterlogged = new HashSet<>();
    private int blockDataReads;

    @BeforeEach
    void useFakeTags() {
        BlockKinds.useTags(BlockKindsTest.FAKE_TAGS);
    }

    @AfterEach
    void restoreTags() {
        BlockKinds.useTags(BlockKinds.BUKKIT_TAGS);
    }

    @Test
    void standingOnIce() {
        blocks.put(new Position(0, 63, 0), Material.ICE);
        assertEquals(new LocationUtil.Surroundings(true, false, false, false, false, false, false), scan());
    }

    @Test
    void nextToALadderInTheBody() {
        blocks.put(new Position(1, 64, 0), Material.LADDER);
        assertEquals(new LocationUtil.Surroundings(false, false, false, false, true, false, false), scan());
    }

    @Test
    void waterloggedStairsInTheBodyAreLiquidAndStep() {
        blocks.put(new Position(1, 64, 1), Material.OAK_STAIRS);
        waterlogged.add(new Position(1, 64, 1));
        assertEquals(new LocationUtil.Surroundings(false, false, true, true, false, false, false), scan());
    }

    @Test
    void slabOneBlockAwayIsWithinStepReach() {
        blocks.put(new Position(1, 64, 0), Material.OAK_SLAB);
        assertEquals(new LocationUtil.Surroundings(false, false, true, false, false, false, false), scan());
    }

    @Test
    void slabFartherThanStepReachIsIgnored() {
        blocks.put(new Position(2, 64, 0), Material.OAK_SLAB);
        assertEquals(new LocationUtil.Surroundings(false, false, false, false, false, false, false), scan());
    }

    @Test
    void cobwebNextToTheBody() {
        blocks.put(new Position(1, 64, 0), Material.COBWEB);
        assertEquals(new LocationUtil.Surroundings(false, false, false, false, false, true, false), scan());
    }

    @Test
    void onlyStoneUnderTheFeet() {
        blocks.put(new Position(0, 63, 0), Material.STONE);
        assertEquals(new LocationUtil.Surroundings(false, false, false, false, false, false, false), scan());
    }

    @Test
    void stoneBelowTheBodyIsNotReadForWaterlogging() {
        blocks.put(new Position(0, 63, 0), Material.STONE);
        scan();
        assertEquals(0, blockDataReads);
    }

    @Test
    void liquidMaterialInTheBodyIsNotReadForWaterlogging() {
        blocks.put(new Position(1, 64, 0), Material.WATER);
        assertEquals(new LocationUtil.Surroundings(false, false, false, true, false, false, false), scan());
        assertEquals(0, blockDataReads);
    }

    private LocationUtil.Surroundings scan() {
        World world = world();
        return LocationUtil.scan(world, new Location(world, X, Y, Z), WIDTH, HEIGHT);
    }

    /**
     * A world with the blocks of the test and air everywhere else. Every chunk is loaded, and any other read fails.
     */
    private World world() {
        return (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isChunkLoaded" -> true;
                    case "getType" -> blocks.getOrDefault(position(args), Material.AIR);
                    case "getBlockData" -> {
                        blockDataReads++;
                        yield blockData(waterlogged.contains(position(args)));
                    }
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "FakeWorld";
                    default -> throw new UnsupportedOperationException("World." + method.getName());
                });
    }

    private static Waterlogged blockData(boolean isWaterlogged) {
        return (Waterlogged) Proxy.newProxyInstance(Waterlogged.class.getClassLoader(),
                new Class<?>[]{Waterlogged.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isWaterlogged" -> isWaterlogged;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "FakeBlockData";
                    default -> throw new UnsupportedOperationException("BlockData." + method.getName());
                });
    }

    private static Position position(Object[] args) {
        return new Position((Integer) args[0], (Integer) args[1], (Integer) args[2]);
    }

    private record Position(int x, int y, int z) {
    }
}
