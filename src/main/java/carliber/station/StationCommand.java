package carliber.station;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import cpw.mods.fml.common.FMLLog;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import carliber.recipe.Recipe;
import carliber.value.StorageData;

/**
 * `/carliber station …`（design doc/virtual-machine-design.md §4；V1 = 只读 + 解锁 + 单条配方合成）。
 *
 * <pre>
 *   station                       站列表（解锁状态 + 配方数 + 成本）
 *   station list                  同上
 *   station stats                 按配方类型（Recipe.system）统计条数，降序
 *   station info &lt;id&gt;             站详情（成本 + 前 10 条配方）
 *   station unlock &lt;id&gt;           扣控制器方块 ×1 解锁（不够零变动；控制器物品缺失 → 免成本解锁）
 *   station &lt;id&gt; &lt;n&gt; [runs] [recursive]   执行第 n 条配方
 * </pre>
 */
public final class StationCommand {

    private StationCommand() {}

    public static void run(EntityPlayerMP p, String[] args) {
        StorageData st = StorageData.get(p.worldObj);
        StationHub hub = StationHub.get();
        if (st == null || hub == null) {
            msg(p, "station: world not ready");
            return;
        }
        if (args.length == 1 || args[1].equals("list")) {
            int page = 1;
            if (args.length >= 3) {
                page = parseInt(args[2], 1);
            }
            list(p, hub, page);
            return;
        }
        if (args[1].equals("stats")) {
            stats(p);
            return;
        }
        if (args[1].equals("unlock")) {
            if (args.length < 3) {
                msg(p, "usage: station unlock <id>");
                return;
            }
            Station s = Station.of(args[2]);
            if (s == null) {
                msg(p, "unknown station: " + args[2] + " (see station list)");
                return;
            }
            // mod 缺席时该站既无配方也解析不到控制器方块 → 不报错也不白送解锁
            if (!available(s)) {
                msg(p, "station " + s.id + " is not available in this environment (mod not loaded)");
                return;
            }
            msg(p, hub.unlock(st, s));
            return;
        }
        boolean info = args[1].equals("info");
        String key = info && args.length >= 3 ? args[2] : args[1];
        Station s = Station.of(key);
        if (s == null) {
            msg(p, "unknown station: " + key + " (see station list)");
            return;
        }
        List<Recipe> rs = StationIndex.recipesFor(s.system);
        if (info || args.length == 2) {
            info(p, st, hub, s, rs);
            return;
        }
        if (!hub.isUnlocked(s.system)) {
            msg(p, "locked: run station unlock " + s.id);
            return;
        }
        int idx;
        try {
            idx = Integer.parseInt(args[2]) - 1;
        } catch (Exception e) {
            msg(p, "usage: station <id> <n> [runs] [recursive]");
            return;
        }
        if (idx < 0 || idx >= rs.size()) {
            msg(p, "index out of range 1.." + rs.size());
            return;
        }
        long runs = 1;
        boolean recursive = false;
        for (int i = 3; i < args.length; i++) {
            if (args[i].equals("recursive")) {
                recursive = true;
            } else {
                try {
                    runs = Long.parseLong(args[i]);
                } catch (Exception e) {
                    msg(p, "bad runs: " + args[i]);
                    return;
                }
            }
        }
        runs = Math.max(1L, Math.min(runs, 1000000L));
        Recipe r = rs.get(idx);
        msg(p, recursive ? r.craftRecursive(st, runs) : r.craft(st, runs));
    }

    /** `station stats`：按配方类型（Recipe.system：工作台/熔炉/酿造台/各 mod 机器…）统计条数，降序。
     *  只含数据源读得到的物品配方边（铁砧修复/流体气体产物边不枚举，不计入）。 */
    private static void stats(EntityPlayerMP p) {
        Map<String, List<Recipe>> m = StationIndex.bySystem();
        List<Map.Entry<String, List<Recipe>>> es = new ArrayList<Map.Entry<String, List<Recipe>>>(m.entrySet());
        Collections.sort(es, new Comparator<Map.Entry<String, List<Recipe>>>() {
            public int compare(Map.Entry<String, List<Recipe>> a, Map.Entry<String, List<Recipe>> b) {
                return b.getValue().size() - a.getValue().size();
            }
        });
        int total = 0;
        for (int i = 0; i < es.size(); i++) total += es.get(i).getValue().size();
        msg(p, "recipe stats: " + es.size() + " type(s), " + total + " recipe(s)");
        FMLLog.info("[carliber] recipe stats: %d type(s), %d recipe(s)", Integer.valueOf(es.size()), Integer.valueOf(total));
        for (int i = 0; i < es.size(); i++) {
            Map.Entry<String, List<Recipe>> e = es.get(i);
            msg(p, "  " + e.getValue().size() + "  " + e.getKey());
            FMLLog.info("[carliber] recipe stat: %d  %s", Integer.valueOf(e.getValue().size()), e.getKey());
        }
    }

    private static final int PER_PAGE = 20;

    /** 站在本环境是否可用：有配方 **或** 控制器方块能解析（装了 mod 但方块名未对上也保留，走免成本）。
     *  两者都无 = mod 未加载 → 列表不展示、unlock 拒绝，不报错也不白送解锁。 */
    private static boolean available(Station s) {
        if (!StationIndex.recipesFor(s.system).isEmpty()) return true;
        return s.controller() != null;
    }

    /** 全部站 = 静态登记 ALL ∪ StationIndex 里出现的 system（Mek/MMM 通用机器名运行时生成，121+19 个列不完），
     *  只列本环境可用的（mod 未加载的站静默隐藏）。 */
    private static void list(EntityPlayerMP p, StationHub hub, int page) {
        Map<String, List<Recipe>> m = StationIndex.bySystem();
        List<Station> all = new ArrayList<Station>();
        for (int i = 0; i < Station.ALL.size(); i++) {
            Station s = Station.ALL.get(i);
            if (available(s)) all.add(s);
        }
        for (String system : m.keySet()) {
            boolean known = false;
            for (int i = 0; i < Station.ALL.size(); i++) {
                if (Station.ALL.get(i).system.equals(system)) { known = true; break; }
            }
            if (!known) all.add(Station.ofSystem(system));
        }
        int pages = (all.size() + PER_PAGE - 1) / PER_PAGE;
        if (page > pages) page = pages;
        if (page < 1) page = 1;
        msg(p, "stations " + all.size() + ", unlocked " + hub.unlocked.size() + "  (page " + page + "/" + pages + ")");
        int from = (page - 1) * PER_PAGE;
        for (int i = from; i < all.size() && i < from + PER_PAGE; i++) {
            Station s = all.get(i);
            List<Recipe> rs = m.get(s.system);
            int n = rs == null ? 0 : rs.size();
            ItemStack c = s.controller();
            msg(p, "  " + s.id + "  " + s.display + "  " + n + " recipe(s)  "
                    + (hub.isUnlocked(s.system) ? "unlocked"
                            : "cost 1x " + (c == null ? "?(missing->free)" : StorageData.uidOf(c))));
        }
        if (page < pages) msg(p, "  ... station list " + (page + 1));
    }

    private static void info(EntityPlayerMP p, StorageData st, StationHub hub, Station s, List<Recipe> rs) {
        if (!available(s)) {
            msg(p, "station " + s.id + " is not available in this environment (mod not loaded)");
            return;
        }
        ItemStack c = s.controller();
        msg(p, s.id + " / " + s.system + "  " + (hub.isUnlocked(s.system) ? "unlocked" : "locked"));
        if (c == null) {
            msg(p, "  cost: controller item not found in this environment -> free unlock");
        } else {
            String uid = StorageData.uidOf(c);
            msg(p, "  cost: 1x " + uid + " (have " + st.count(uid) + ")");
        }
        msg(p, "  " + rs.size() + " recipe(s)" + (rs.size() > 10 ? " (showing first 10)" : ""));
        for (int i = 0; i < rs.size() && i < 10; i++) {
            msg(p, "  " + (i + 1) + ". " + describe(rs.get(i)));
        }
    }

    /** 单行：输入 → 产物 */
    private static String describe(Recipe r) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < r.inputs.size() && i < 6; i++) {
            Recipe.Ing ing = r.inputs.get(i);
            if (i > 0) sb.append(" + ");
            sb.append(ing.amount).append("x ");
            sb.append(ing.kind == Recipe.Kind.RES ? ing.resKey : ing.repr.getUnlocalizedName());
        }
        if (r.inputs.size() > 6) sb.append(" + …");
        sb.append(" -> ").append(r.perRun()).append("x ").append(r.outputName());
        return sb.toString();
    }

    private static void msg(EntityPlayerMP p, String s) {
        p.addChatMessage(new ChatComponentText("[carliber] " + s));
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return def;
        }
    }
}
