package wheelchair.facility;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.world.ChunkPosition;
import net.minecraft.util.IProgressUpdate;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;

/**
 * 沙箱区块提供者：区块即取即建（全空气），永不落盘、永不卸载。
 * 每个 Chunk 只被沙箱世界自己使用，靠设施数量上限约束内存（§2）。
 */
public final class SandboxChunks implements IChunkProvider {

    private final World world;
    private final Map<Long, Chunk> chunks = new HashMap<Long, Chunk>();

    public SandboxChunks(World world) {
        this.world = world;
    }

    private static Long key(int x, int z) {
        return Long.valueOf(((long) x << 32) ^ (z & 0xffffffffL));
    }

    public boolean chunkExists(int x, int z) {
        return chunks.containsKey(key(x, z));
    }

    public Chunk provideChunk(int x, int z) {
        Long k = key(x, z);
        Chunk c = chunks.get(k);
        if (c == null) {
            c = new Chunk(world, x, z);
            chunks.put(k, c);
        }
        return c;
    }

    public Chunk loadChunk(int x, int z) {
        return provideChunk(x, z);
    }

    public void populate(IChunkProvider provider, int x, int z) {
        // no worldgen: the sandbox is laid out by the sampler
    }

    public boolean saveChunks(boolean flag, IProgressUpdate progress) {
        return false;
    }

    public boolean unloadQueuedChunks() {
        return false;
    }

    public boolean canSave() {
        return false;
    }

    public String makeString() {
        return "WheelchairSandbox";
    }

    public List getPossibleCreatures(EnumCreatureType type, int x, int y, int z) {
        return null;
    }

    public ChunkPosition func_147416_a(World world, String name, int x, int y, int z) {
        return null;
    }

    public int getLoadedChunkCount() {
        return chunks.size();
    }

    public void recreateStructures(int x, int z) {
        // no structures
    }

    public void saveExtraData() {
        // never persists
    }
}
