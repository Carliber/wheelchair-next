package carliber.station;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import net.minecraft.nbt.NBTTagCompound;
import org.junit.Test;
import carliber.value.StorageData;

/** 站解锁状态（纯数据层，不碰 World/registry）：免成本路径、幂等、NBT 保存与恢复、id/system 查找。 */
public class StationHubTest {

    private static Station stub(String system, String... blocks) {
        return new Station("t_id", system, "测试站", blocks, false);
    }

    @Test
    public void unlockIsIdempotentAndFreeWhenControllerMissing() {
        StorageData st = new StorageData("t_station_a");
        StationHub hub = new StationHub("t_hub_a");
        Station s = stub("测试站 A", "definitely.not.a.registered.block");
        String r1 = hub.unlock(st, s);
        assertTrue("free unlock expected, got: " + r1, r1.startsWith("unlocked (controller item not found"));
        assertTrue(hub.isUnlocked("测试站 A"));
        assertEquals("already unlocked: 测试站 A", hub.unlock(st, s));
    }

    @Test
    public void nbtRoundtripKeepsUnlockedSet() {
        StationHub hub = new StationHub("t_hub_b");
        StorageData st = new StorageData("t_station_b");
        hub.unlock(st, stub("站 X", "nope.x"));
        hub.unlock(st, stub("站 Y", "nope.y"));
        NBTTagCompound nbt = new NBTTagCompound();
        hub.writeToNBT(nbt);

        StationHub back = new StationHub("t_hub_b");
        back.readFromNBT(nbt);
        assertEquals(2, back.unlocked.size());
        assertTrue(back.isUnlocked("站 X"));
        assertTrue(back.isUnlocked("站 Y"));
        assertFalse(back.isUnlocked("站 Z"));
    }

    @Test
    public void stationLookupByIdAndSystem() {
        Station byId = Station.of("workbench");
        assertEquals("工作台", byId.system);
        assertSame(byId, Station.of("工作台")); // 中文 system 名也认
        // 未静态登记的名字 → 动态站（Mek/MMM 通用机器名运行时生成，无法预先列表）
        Station dyn = Station.of("MMM 某机器");
        assertEquals("MMM 某机器", dyn.system);
        assertTrue(dyn.isDynamic());
        assertNull(Station.of(null));
        assertSame(Station.ofSystem("工作台"), byId);
        assertTrue(Station.ALL.size() >= 9);
    }
}
