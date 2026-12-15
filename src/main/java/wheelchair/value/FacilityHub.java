package wheelchair.value;

import java.util.ArrayList;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.World;
import net.minecraft.world.WorldSavedData;
import net.minecraftforge.common.DimensionManager;

/**
 * 虚拟设施 hub（facility-design-v3 §7）：整个存档一份，存 overworld 的 perWorldStorage。
 * 只持有数据；周期结算在 server/FacilityTick 里跑（避免 value 包反向依赖 facility 包）。
 */
public final class FacilityHub extends WorldSavedData {

    private static final String KEY = "wheelchair.facility";

    public final ArrayList<FacilityLine> lines = new ArrayList<FacilityLine>();

    public FacilityHub(String key) {
        super(key);
    }

    public static FacilityHub get() {
        World w0 = DimensionManager.getWorld(0);
        if (w0 == null) return null; // too early / shutting down — callers must null-check
        FacilityHub h = (FacilityHub) w0.perWorldStorage.loadData(FacilityHub.class, KEY);
        if (h == null) {
            h = new FacilityHub(KEY);
            w0.perWorldStorage.setData(KEY, h);
        }
        return h;
    }

    public void readFromNBT(NBTTagCompound nbt) {
        lines.clear();
        NBTTagList list = nbt.getTagList("lines", 10);
        for (int i = 0; i < list.tagCount(); i++) {
            try {
                FacilityLine l = new FacilityLine();
                l.read(list.getCompoundTagAt(i));
                if (l.subject != null) lines.add(l);
            } catch (Throwable t) {
                cpw.mods.fml.common.FMLLog.warning("[wheelchair] facility line #%s dropped: %s",
                        new Object[]{Integer.valueOf(i), String.valueOf(t)});
            }
        }
    }

    public void writeToNBT(NBTTagCompound nbt) {
        NBTTagList list = new NBTTagList();
        for (int i = 0; i < lines.size(); i++) {
            NBTTagCompound e = new NBTTagCompound();
            lines.get(i).write(e);
            list.appendTag(e);
        }
        nbt.setTag("lines", list);
    }
}
