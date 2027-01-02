package carliber.server;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import net.minecraftforge.common.DimensionManager;
import carliber.CarliberMod;
import carliber.value.StorageData;
import carliber.value.XpMath;

/**
 * 经验等级锁定（cfg expLock.enabled / expLock.level，用户 2027-01-02 口径）：
 * 每 20 tick 把在线玩家的原版经验等级固定到 expLock.level ——
 * 多出部分自动「放入」StorageData 的 xp 资源，不足自动从 xp 资源「拿取」补回；
 * 存储不够时补到能给的最大（best effort）。关闭时完全不介入。
 */
public final class XpLockTick {

    private static final int PERIOD = 20;
    private int ticks;

    private XpLockTick() {}

    public static void install() {
        cpw.mods.fml.common.FMLCommonHandler.instance().bus().register(new XpLockTick());
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        if (++ticks < PERIOD) return;
        ticks = 0;
        if (!CarliberMod.expLockEnabled) return;
        MinecraftServer srv = MinecraftServer.getServer();
        if (srv == null) return;
        World w0 = DimensionManager.getWorld(0);
        if (w0 == null) return;
        StorageData st = StorageData.get(w0);
        if (st == null) return;
        java.util.List<?> ps = srv.getConfigurationManager().playerEntityList;
        for (int i = 0; i < ps.size(); i++) {
            Object o = ps.get(i);
            if (!(o instanceof EntityPlayerMP)) continue;
            try {
                XpMath.lockToLevel((EntityPlayerMP) o, st, CarliberMod.expLockLevel);
            } catch (Throwable t) {
                cpw.mods.fml.common.FMLLog.warning("[carliber] xplock failed: %s", String.valueOf(t));
            }
        }
    }
}
