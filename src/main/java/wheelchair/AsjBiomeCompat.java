package wheelchair;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import net.minecraft.world.biome.BiomeGenBase;
import cpw.mods.fml.common.FMLLog;

/**
 * ASJCore validates its WEBiomeID in FMLServerStartedEvent and crashes if the id is already
 * registered by another mod. Pick a free id here (FMLServerStartingEvent, one event earlier)
 * and push it into ASJCore's static config holder through reflection, so no config file has to
 * be edited and a future mod taking the id is fixed automatically on next start.
 *
 * Nothing happens when ASJCore is absent or its API changes.
 */
public final class AsjBiomeCompat {

    private static final String HANDLER = "alexsocol.patcher.PatcherConfigHandler";

    private AsjBiomeCompat() {
    }

    public static void fixWebBiomeId() {
        try {
            Class<?> handler = Class.forName(HANDLER);
            Field instanceField = handler.getField("INSTANCE");
            Object instance = instanceField.get(null);
            Method get = handler.getMethod("getWEBiomeID");
            Method set = handler.getMethod("setWEBiomeID", int.class);

            int id = ((Integer) get.invoke(instance)).intValue();
            if (isFree(id)) {
                return;
            }
            int free = findFree();
            if (free < 0) {
                FMLLog.warning("[wheelchair] ASJCore WEBiomeID %d is occupied and no free biome id"
                        + " below 256 was found; ASJCore will keep its own validation", new Object[]{Integer.valueOf(id)});
                return;
            }
            set.invoke(instance, new Object[]{Integer.valueOf(free)});
            FMLLog.info("[wheelchair] ASJCore WEBiomeID %d is occupied -> using free id %d for this run",
                    new Object[]{Integer.valueOf(id), Integer.valueOf(free)});
        } catch (Throwable t) {
            // ASJCore not installed, or its class/field layout changed: leave it alone.
            FMLLog.fine("[wheelchair] ASJCore biome compat skipped: %s", new Object[]{t.toString()});
        }
    }

    /** getBiome() logs and falls back to ocean for ids outside 0..255, so range-check first. */
    private static boolean isFree(int id) {
        if (id < 0 || id > 255) {
            return false;
        }
        return BiomeGenBase.getBiome(id) == null;
    }

    /** Prefer the highest free id: mods that auto-assign ids scan upwards from 0. */
    private static int findFree() {
        BiomeGenBase[] all = BiomeGenBase.getBiomeGenArray();
        for (int i = all.length - 1; i >= 0; i--) {
            if (all[i] == null) {
                return i;
            }
        }
        return -1;
    }
}
