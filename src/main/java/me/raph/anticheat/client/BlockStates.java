package me.raph.anticheat.client;

import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;

import java.util.Arrays;

/**
 * Converts the block state ids found in packets to Bukkit {@link BlockData}, with a cache: there are only a few
 * tens of thousands of states, and each is converted once. Main thread only.
 */
public final class BlockStates {

    private static BlockData[] cache = new BlockData[32768];

    private BlockStates() {
    }

    /**
     * Bukkit block data of a block state id. Air for an unknown id.
     */
    public static BlockData toBlockData(int stateId) {
        if (stateId < 0) {
            return Material.AIR.createBlockData();
        }
        if (stateId >= cache.length) {
            cache = Arrays.copyOf(cache, Math.max(stateId + 1, cache.length * 2));
        }
        BlockData data = cache[stateId];
        if (data == null) {
            BlockData converted;
            try {
                converted = SpigotConversionUtil.toBukkitBlockData(WrappedBlockState.getByGlobalId(stateId, false));
            } catch (RuntimeException e) {
                converted = null;
            }
            data = converted == null ? Material.AIR.createBlockData() : converted;
            cache[stateId] = data;
        }
        // BlockData is mutable: hand out copies so a check cannot corrupt the cache.
        return data.clone();
    }

    /**
     * Material of a block state id. Cheaper than {@link #toBlockData(int)} when only the type is needed.
     */
    public static Material toMaterial(int stateId) {
        if (stateId < 0) {
            return Material.AIR;
        }
        if (stateId < cache.length && cache[stateId] != null) {
            return cache[stateId].getMaterial();
        }
        return toBlockData(stateId).getMaterial();
    }
}
