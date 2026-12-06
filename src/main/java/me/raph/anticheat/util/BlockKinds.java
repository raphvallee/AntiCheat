package me.raph.anticheat.util;

import org.bukkit.Material;
import org.bukkit.Tag;

import java.util.Arrays;

/**
 * Which movement relevant tags and materials each {@link Material} belongs to, as bit flags. A tag lookup converts
 * the material for every call, so the answers are computed once per material and kept. Main thread only: the
 * answers are filled lazily into a plain array, without locking.
 */
public final class BlockKinds {

    /**
     * Air, cave air or void air. The scan skips these blocks, and nothing else is flagged for them.
     */
    public static final int AIR = 1;
    /**
     * Stairs or slabs.
     */
    public static final int STEP = 1 << 1;
    /**
     * Ice of any kind.
     */
    public static final int ICE = 1 << 2;
    /**
     * Soul sand or soul soil.
     */
    public static final int SOUL = 1 << 3;
    /**
     * Slime block or bed.
     */
    public static final int BOUNCE = 1 << 4;
    /**
     * Ladder, vine, scaffolding or another climbable.
     */
    public static final int CLIMBABLE = 1 << 5;
    /**
     * Cobweb, powder snow, sweet berry bush or honey block.
     */
    public static final int WEB = 1 << 6;
    /**
     * Water, lava, bubble column or kelp and seagrass. Waterlogging is a block state, not a material, so it is
     * not part of this flag.
     */
    public static final int LIQUID = 1 << 7;

    private static final int UNKNOWN = -1;
    private static final int[] CACHE = new int[Material.values().length];

    static {
        clear();
    }

    /**
     * The answers the flags are computed from. Tests replace it to run without a server.
     */
    interface TagSource {
        /**
         * Whether the tag with this key contains the material. The keys are the ones {@link #compute} asks for.
         */
        boolean isTagged(String tag, Material type);

        /**
         * Whether the material is air.
         */
        boolean isAir(Material type);
    }

    /**
     * The server's own answers. Only read on a cache miss.
     */
    private static final class BukkitTags implements TagSource {

        /**
         * Looks the tag up in the server's registry.
         */
        @Override
        public boolean isTagged(String tag, Material type) {
            return switch (tag) {
                case "stairs" -> Tag.STAIRS.isTagged(type);
                case "slabs" -> Tag.SLABS.isTagged(type);
                case "ice" -> Tag.ICE.isTagged(type);
                case "beds" -> Tag.BEDS.isTagged(type);
                case "climbable" -> Tag.CLIMBABLE.isTagged(type);
                default -> throw new IllegalArgumentException("Unknown tag " + tag);
            };
        }

        /**
         * Asks the material itself.
         */
        @Override
        public boolean isAir(Material type) {
            return type.isAir();
        }
    }

    /**
     * The server's own answers, used unless a test replaces them.
     */
    static final TagSource BUKKIT_TAGS = new BukkitTags();

    private static TagSource tags = BUKKIT_TAGS;

    private BlockKinds() {
    }

    /**
     * The flags of a material, computed on first use. Main thread only.
     */
    static int flags(Material type) {
        int ordinal = type.ordinal();
        if (CACHE[ordinal] == UNKNOWN) {
            CACHE[ordinal] = compute(type);
        }
        return CACHE[ordinal];
    }

    /**
     * Forgets every answer: call it when the server reloads its tags (a datapack can change a tag's members).
     */
    public static void clear() {
        Arrays.fill(CACHE, UNKNOWN);
    }

    /**
     * Replaces the tag source and forgets the answers of the old one. Tests use it to run without a server.
     */
    static void useTags(TagSource source) {
        tags = source;
        clear();
    }

    /**
     * Is the flag set in {@code flags}?
     */
    static boolean has(int flags, int flag) {
        return (flags & flag) != 0;
    }

    private static int compute(Material type) {
        if (tags.isAir(type)) {
            return AIR;
        }
        int kinds = 0;
        if (tags.isTagged("stairs", type) || tags.isTagged("slabs", type)) {
            kinds |= STEP;
        }
        if (tags.isTagged("ice", type)) {
            kinds |= ICE;
        }
        if (type == Material.SOUL_SAND || type == Material.SOUL_SOIL) {
            kinds |= SOUL;
        }
        if (type == Material.SLIME_BLOCK || tags.isTagged("beds", type)) {
            kinds |= BOUNCE;
        }
        if (tags.isTagged("climbable", type)) {
            kinds |= CLIMBABLE;
        }
        if (type == Material.COBWEB || type == Material.POWDER_SNOW
                || type == Material.SWEET_BERRY_BUSH || type == Material.HONEY_BLOCK) {
            kinds |= WEB;
        }
        if (type == Material.WATER || type == Material.LAVA || type == Material.BUBBLE_COLUMN
                || type == Material.KELP || type == Material.KELP_PLANT
                || type == Material.SEAGRASS || type == Material.TALL_SEAGRASS) {
            kinds |= LIQUID;
        }
        return kinds;
    }
}
