package me.raph.anticheat.client;

import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import me.raph.anticheat.latency.TransactionTracker;
import me.raph.anticheat.network.ServerPacket;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.BukkitProbes;
import me.raph.anticheat.server.ServerView;
import me.raph.anticheat.update.BlockPos;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The blocks as the client sees them: a copy of every chunk and block change the server sent to this player,
 * applied once the client confirmed it received them.
 *
 * <p>Reading the server world would be wrong by up to a round trip: a block the server just placed is not there yet
 * for the client, a block it just broke still is. Use {@link #possibleBlockData(int, int, int)} where that window
 * matters (for example "was there a block the client could stand on?").
 *
 * <p>Chunks the copy does not hold (client world disabled in the config, or sent before the anticheat saw the
 * player) fall back to the server world, see {@link #isTracked(int, int)}. Main thread only.
 */
public final class ClientWorld {

    private final TransactionTracker latency;
    private final ServerView server;
    private final Player player;
    private final Map<Long, Column> chunks = new HashMap<>();
    private final Map<Long, List<PendingBlock>> pending = new HashMap<>();
    private int minY = -64;
    private int height = 384;

    /**
     * @param server where blocks of untracked chunks come from
     * @param player only read through {@code server}
     */
    public ClientWorld(TransactionTracker latency, ServerView server, Player player) {
        this.latency = latency;
        this.server = server;
        this.player = player;
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    private static long blockKey(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    // ---------------------------------------------------------------- queries

    /**
     * Block state id the client has for sure at this position, -1 when the chunk is not tracked.
     */
    public int stateId(int x, int y, int z) {
        Column column = chunks.get(chunkKey(x >> 4, z >> 4));
        if (column == null) {
            return -1;
        }
        int section = (y - column.minY()) >> 4;
        if (y < column.minY() || section >= column.sections().length) {
            return 0;
        }
        BaseChunk chunk = column.sections()[section];
        return chunk == null ? 0 : chunk.getBlockId(x & 15, y & 15, z & 15);
    }

    /**
     * Block the client has for sure at this position. Falls back to the server world for an untracked chunk.
     */
    public BlockData blockData(int x, int y, int z) {
        int id = stateId(x, y, z);
        if (id >= 0) {
            return BlockStates.toBlockData(id);
        }
        BlockData block = server.answer(Answers.SERVER_BLOCK, x + "," + y + "," + z,
                () -> BukkitProbes.block(player, x, y, z));
        return block == null ? Material.AIR.createBlockData() : block;
    }

    public BlockData blockData(BlockPos position) {
        return blockData(position.x(), position.y(), position.z());
    }

    /**
     * Material the client has for sure at this position.
     */
    public Material type(int x, int y, int z) {
        int id = stateId(x, y, z);
        return id >= 0 ? BlockStates.toMaterial(id) : blockData(x, y, z).getMaterial();
    }

    public Material type(BlockPos position) {
        return type(position.x(), position.y(), position.z());
    }

    /**
     * Every block the client may have at this position right now: the confirmed one, plus changes it may already
     * have received. Never empty.
     */
    public List<BlockData> possibleBlockData(int x, int y, int z) {
        List<PendingBlock> changes = pending.get(blockKey(x, y, z));
        BlockData confirmed = blockData(x, y, z);
        if (changes == null) {
            return List.of(confirmed);
        }
        List<BlockData> result = new ArrayList<>(changes.size() + 1);
        result.add(confirmed);
        for (PendingBlock change : changes) {
            if (change.possible) {
                result.add(BlockStates.toBlockData(change.stateId));
            }
        }
        return result;
    }

    /**
     * Whether this chunk is in the client copy. When {@code false}, reads fall back to the server world.
     */
    public boolean isTracked(int chunkX, int chunkZ) {
        return chunks.containsKey(chunkKey(chunkX, chunkZ));
    }

    /**
     * Whether a block change at this position is still on its way to the client.
     */
    public boolean hasPendingChange(int x, int y, int z) {
        return pending.containsKey(blockKey(x, y, z));
    }

    public int trackedChunks() {
        return chunks.size();
    }

    public int minY() {
        return minY;
    }

    public int height() {
        return height;
    }

    // ---------------------------------------------------------------- updates

    void dimension(int minY, int height) {
        latency.afterConfirmed(() -> {
            this.minY = minY;
            this.height = height;
            chunks.clear();
            pending.clear();
        });
    }

    void load(ServerPacket.ChunkLoad packet) {
        if (packet.sections().length == 0) {
            return;
        }
        Column column = new Column(packet.minY(), packet.sections());
        long key = chunkKey(packet.chunkX(), packet.chunkZ());
        latency.afterConfirmed(() -> chunks.put(key, column));
    }

    void unload(ServerPacket.ChunkUnload packet) {
        long key = chunkKey(packet.chunkX(), packet.chunkZ());
        latency.afterConfirmed(() -> chunks.remove(key));
    }

    void change(List<ServerPacket.BlockChange> changes) {
        List<PendingBlock> blocks = new ArrayList<>(changes.size());
        for (ServerPacket.BlockChange change : changes) {
            BlockPos position = change.position();
            PendingBlock block = new PendingBlock(position, change.stateId());
            pending.computeIfAbsent(blockKey(position.x(), position.y(), position.z()), k -> new ArrayList<>(1))
                   .add(block);
            blocks.add(block);
        }
        latency.whenPossiblyReceived(() -> blocks.forEach(block -> block.possible = true));
        latency.afterConfirmed(() -> blocks.forEach(this::apply));
    }

    private void apply(PendingBlock block) {
        BlockPos position = block.position;
        long key = blockKey(position.x(), position.y(), position.z());
        List<PendingBlock> list = pending.get(key);
        if (list == null || !list.remove(block)) {
            // Dropped by a dimension change or a reset meanwhile.
            return;
        }
        if (list.isEmpty()) {
            pending.remove(key);
        }
        Column column = chunks.get(chunkKey(position.x() >> 4, position.z() >> 4));
        if (column == null) {
            return;
        }
        int section = (position.y() - column.minY()) >> 4;
        if (position.y() < column.minY() || section >= column.sections().length) {
            return;
        }
        BaseChunk chunk = column.sections()[section];
        if (chunk == null) {
            chunk = BaseChunk.create();
            column.sections()[section] = chunk;
        }
        chunk.set(position.x() & 15, position.y() & 15, position.z() & 15, block.stateId);
    }

    /**
     * Forgets everything at once, for example after packets were lost. Reads fall back to the server world until
     * the chunks are sent again.
     */
    void reset() {
        chunks.clear();
        pending.clear();
    }

    private record Column(int minY, BaseChunk[] sections) {
    }

    private static final class PendingBlock {
        private final BlockPos position;
        private final int stateId;
        private boolean possible;

        private PendingBlock(BlockPos position, int stateId) {
            this.position = position;
            this.stateId = stateId;
        }
    }
}
