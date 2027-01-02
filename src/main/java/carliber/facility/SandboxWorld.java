package carliber.facility;

import java.util.ArrayList;
import java.util.Random;

import net.minecraft.entity.Entity;
import net.minecraft.profiler.Profiler;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;

/**
 * 沙箱世界（facility-design-v3 §2）：真跑方块逻辑、永不 tick、永不落盘、永不泄漏实体。
 *
 * 1.7.10 的 World 构造器有两支：WorldServer 用的那支会走 finishSetup()（provider.registerWorld
 *    + createChunkProvider）并依赖 this.mapStorage；这里用纯字段赋值的那支，然后自己补
 *    registerWorld + chunkProvider，避免碰 MapStorage 的静态缓存（会污染真实世界）。
 */
public final class SandboxWorld extends World {

    /** 沙箱方块基线 Y：作物 3×9×3、树 7×24×7 都从这一层往上摆 */
    public static final int BASE_Y = 100;

    public SandboxWorld() {
        // 运行期 World 只有 (ISaveHandler, String, WorldSettings, WorldProvider, Profiler) 一支
        // （2027-01-02 smoke 实测：World.class.getConstructors() 仅此法；编译期 forgeBin 两支都在，
        //   调 WorldProvider 在前的写法运行期 NoSuchMethodError）
        super(new SandboxSaveHandler(new WorldInfo(settings(), "carliber-sandbox")),
                "carliber-sandbox",
                settings(),
                new WorldProviderSurface(),
                new Profiler());
        this.provider.registerWorld(this);
        this.chunkProvider = new SandboxChunks(this);
        ensureCollections();
    }

    /**
     * 沙箱不 tick、不落盘、只跑方块逻辑，但 1.7.10 的 World 构造器在本沙箱里未留下集合与 rand
     * （实测构造后为 null，setBlock 因此 NPE 在 World#markBlockForUpdate）。
     * 这里补齐沙箱可能触达的字段：空集合与新建 rand 对沙箱语义等价（无实体、无渲染世界访问者）。
     */
    private void ensureCollections() {
        if (this.loadedEntityList == null) this.loadedEntityList = new ArrayList();
        if (this.unloadedEntityList == null) this.unloadedEntityList = new ArrayList();
        if (this.loadedTileEntityList == null) this.loadedTileEntityList = new ArrayList();
        if (this.playerEntities == null) this.playerEntities = new ArrayList();
        if (this.weatherEffects == null) this.weatherEffects = new ArrayList();
        if (this.worldAccesses == null) this.worldAccesses = new ArrayList();
        if (this.capturedBlockSnapshots == null) this.capturedBlockSnapshots = new ArrayList();
        if (this.rand == null) this.rand = new Random();
    }

    private static WorldSettings settings() {
        return new WorldSettings(0L, WorldSettings.GameType.SURVIVAL, false, false, WorldType.DEFAULT);
    }

    protected IChunkProvider createChunkProvider() {
        return new SandboxChunks(this);
    }

    /** 月亮相位：沙箱不模拟时间，恒满月 0 */
    protected int func_152379_p() {
        return 0;
    }

    /** 沙箱不承接任何实体：掉落一律走 Block#getDrops 直接取 ItemStack，不留实体 */
    public boolean spawnEntityInWorld(Entity entity) {
        return false;
    }

    public Entity getEntityByID(int id) {
        return null;
    }
}
