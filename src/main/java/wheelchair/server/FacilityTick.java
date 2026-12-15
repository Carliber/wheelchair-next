package wheelchair.server;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraftforge.common.DimensionManager;
import wheelchair.facility.FacilitySampler;
import wheelchair.value.FacilityHub;
import wheelchair.value.FacilityLine;
import wheelchair.value.StorageData;

/**
 * 设施周期结算（facility-design-v3 §1）：每 period tick 对每行产线结算一轮。
 *
 *  - 每株独立真掷（概率不摊期望值）；
 *  - z = 本轮产出里与底物同 uid 的数量 → reseed 时回灌 S（撞 cap 的多余部分入存储）；
 *  - 产出走 StorageData.deposit，失败原因写回 line.error（显式失败，不静默丢）。
 */
public final class FacilityTick {

    /** 每 tick 沙箱击杀预算（v3 §4.5：≤64，超出顺延下 tick；harvest 命令路径不受限） */
    private static final int KILL_BUDGET = 64;
    private static int killBudget = KILL_BUDGET;

    private FacilityTick() {}

    public static void install() {
        cpw.mods.fml.common.FMLCommonHandler.instance().bus().register(new FacilityTick());
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        killBudget = KILL_BUDGET; // 每 tick 重置
        World w0 = DimensionManager.getWorld(0);
        if (w0 == null) return;
        FacilityHub hub = FacilityHub.get();
        if (hub == null || hub.lines.isEmpty()) return;
        for (int i = 0; i < hub.lines.size(); i++) {
            FacilityLine l = hub.lines.get(i);
            if (!l.on) continue;
            if (++l.progress < l.period) continue;
            l.progress = 0;
            runRound(w0, hub, l, true);
        }
    }

    /** 立刻产出：结算一轮，不消耗任何资源（§1 拍板项）；命令已 clamp times≤100，不受预算限制 */
    public static void harvest(World w0, FacilityHub hub, FacilityLine l) {
        l.progress = 0;
        runRound(w0, hub, l, false);
    }

    public static void runRound(World w0, FacilityHub hub, FacilityLine l) {
        runRound(w0, hub, l, true);
    }

    private static void runRound(World w0, FacilityHub hub, FacilityLine l, boolean budgeted) {
        StorageData st = StorageData.get(w0);
        if (st == null) return;

        List<ItemStack> out = new ArrayList<ItemStack>();
        int n = Math.max(1, l.S);
        try {
            for (int i = 0; i < n; i++) {
                if (budgeted && l.form == wheelchair.value.FacilityLine.FORM_MOB) {
                    if (killBudget <= 0) { // 预算耗尽：本轮顺延（progress 回满，下 tick 重试）
                        l.progress = l.period;
                        hub.markDirty();
                        return;
                    }
                    killBudget--;
                }
                FacilitySampler.settle(l, out);
            }
        } catch (Throwable t) {
            cpw.mods.fml.common.FMLLog.warning("[wheelchair] facility settle failed: %s", String.valueOf(t));
            l.error = "结算异常: " + t.getClass().getSimpleName();
            hub.markDirty();
            return;
        }

        // 复利：同 uid 的产出视为可再种物，回灌株数
        List<ItemStack> keep = new ArrayList<ItemStack>();
        long z = 0;
        for (int i = 0; i < out.size(); i++) {
            ItemStack s = out.get(i);
            if (l.reseed && StorageData.uidOf(s).equals(l.subject)) z += s.stackSize;
            else keep.add(s);
        }

        if (l.reseed && z > 0) {
            long ns = (long) l.S + z;
            if (ns > l.cap) {
                long over = ns - l.cap;
                ItemStack proto = st.protoStack(l.subject);
                if (proto == null) {
                    l.error = "超额补种物原型缺失, 无法入库";
                } else {
                    proto.stackSize = (int) Math.min(Integer.MAX_VALUE, over);
                    keep.add(proto);
                }
                l.S = l.cap;
            } else {
                l.S = (int) ns;
            }
            hub.markDirty();
        } else if (!l.reseed && l.S != 1) {
            l.S = 1;
            hub.markDirty();
        }

        for (int i = 0; i < keep.size(); i++) {
            String err = st.deposit(keep.get(i));
            if (err != null) {
                l.error = err;
                hub.markDirty();
                return;
            }
        }
        if (l.error != null) { // cleared: this round succeeded (auto tick retries failed lines)
            l.error = null;
            hub.markDirty();
        }
    }
}
