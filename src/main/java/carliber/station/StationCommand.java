package carliber.station;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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

    private static final int PER_PAGE = 20;

    /** 全部站 = 静态登记 ALL ∪ StationIndex 里出现的 system（Mek/MMM 通用机器名运行时生成，121+19 个列不完）。 */
    private static void list(EntityPlayerMP p, StationHub hub, int page) {
        Map<String, List<Recipe>> m = StationIndex.bySystem();
        List<Station> all = new ArrayList<Station>();
        for (int i = 0; i < Station.ALL.size(); i++) all.add(Station.ALL.get(i));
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
        if (s.isDynamic() && rs.isEmpty()) {
            msg(p, "unknown station: " + s.id + " (no recipe; see station list)");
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
