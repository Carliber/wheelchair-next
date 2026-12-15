package wheelchair.facility;

import java.io.File;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.MinecraftException;
import net.minecraft.world.WorldProvider;
import net.minecraft.world.chunk.storage.IChunkLoader;
import net.minecraft.world.storage.IPlayerFileData;
import net.minecraft.world.storage.ISaveHandler;
import net.minecraft.world.storage.WorldInfo;

/**
 * 沙箱存档处理器：全内存、不读盘不写盘，只回一个固定的 WorldInfo。
 * 沙箱世界永不 tick、永不存档（见 facility-design-v3 §2）。
 */
public final class SandboxSaveHandler implements ISaveHandler {

    private final WorldInfo info;

    public SandboxSaveHandler(WorldInfo info) {
        this.info = info;
    }

    public WorldInfo loadWorldInfo() {
        return info;
    }

    public void checkSessionLock() throws MinecraftException {
        // in-memory sandbox: no session lock file to guard
    }

    public IChunkLoader getChunkLoader(WorldProvider provider) {
        return null;
    }

    public void saveWorldInfoWithPlayer(WorldInfo info, NBTTagCompound player) {
        // never persists
    }

    public void saveWorldInfo(WorldInfo info) {
        // never persists
    }

    public IPlayerFileData getSaveHandler() {
        return null;
    }

    public void flush() {
        // never persists
    }

    public File getWorldDirectory() {
        return null;
    }

    public File getMapFileFromName(String name) {
        return null;
    }

    public String getWorldDirectoryName() {
        return "wheelchair-sandbox";
    }
}
