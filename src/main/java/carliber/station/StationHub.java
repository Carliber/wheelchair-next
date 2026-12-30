package carliber.station;

import java.util.LinkedHashSet;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.world.World;
import net.minecraft.world.WorldSavedData;
import net.minecraftforge.common.DimensionManager;
import carliber.value.StorageData;

/**
 * 合成站解锁状态（design doc/virtual-machine-design.md §3「解锁状态」）：全服单份
 * （overworld perWorldStorage，EnergyMarkHub law）。解锁 = 从账本扣该站控制器方块 ×1，
 * 一次性永久（用户原话「扣掉吧」）。
 */
public final class StationHub extends WorldSavedData {

    private static final String KEY = "carliber.stations";

    public final LinkedHashSet<String> unlocked = new LinkedHashSet<String>();
    /** bumped on every change — packet pushers (GUI 页, V2) watch it */
    public int version;

    public StationHub(String key) {
        super(key);
    }

    public static StationHub get() {
        World w0 = DimensionManager.getWorld(0);
        if (w0 == null) return null;
        StationHub h = (StationHub) w0.perWorldStorage.loadData(StationHub.class, KEY);
        if (h == null) {
            h = new StationHub(KEY);
            w0.perWorldStorage.setData(KEY, h);
        }
        return h;
    }

    public boolean isUnlocked(String system) {
        return unlocked.contains(system);
    }

    /** 解锁：扣控制器方块 ×1（不够则零变动）。控制器物品在本环境解析不到 → 免成本解锁并明确告知。 */
    public String unlock(StorageData st, Station s) {
        if (unlocked.contains(s.system)) return "already unlocked: " + s.system;
        ItemStack c = s.controller();
        if (c == null) {
            unlocked.add(s.system);
            markDirty(); version++;
            return "unlocked (controller item not found in this environment -> free): " + s.system;
        }
        String uid = StorageData.uidOf(c);
        long have = st.count(uid);
        if (have < 1) {
            return "missing: " + uid + " need 1 have " + have;
        }
        st.withdraw(uid, 1);
        unlocked.add(s.system);
        markDirty(); version++;
        return "unlocked: " + s.system + " (consumed 1x " + uid + ")";
    }

    @Override
    public void readFromNBT(NBTTagCompound nbt) {
        unlocked.clear();
        NBTTagList l = nbt.getTagList("unlocked", 8); // 8 = string tag
        for (int i = 0; i < l.tagCount(); i++) unlocked.add(l.getStringTagAt(i));
    }

    @Override
    public void writeToNBT(NBTTagCompound nbt) {
        NBTTagList l = new NBTTagList();
        for (String s : unlocked) l.appendTag(new NBTTagString(s));
        nbt.setTag("unlocked", l);
    }
}
