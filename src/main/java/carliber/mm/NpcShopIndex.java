package carliber.mm;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.item.ItemStack;
import carliber.value.StorageData;

/**
 * 魔法金属(MMM)NPC 商店目录 —— 全部可购买商品 + 最低价(2026-12-28 javap manametalmod-7.5.0-2 实证)。
 *
 * 数据源(纯反射,mod 缺席静默):
 *   ManaMetalAPI.NpcSuiteHumanMale / NpcSuiteHumanFemale : public static final List&lt;NpcSuite&gt;
 *   → NpcSuite.storesList : public List&lt;Icommodity&gt;
 *   → Icommodity.getItem() / getPrice() / isLimit() / getMaxCount()
 *
 * 口径(用户拍板 2026-12-28):不做解锁条件,全部商品直接可买;同一物品在多家商店出现时
 * 价格取**最低**,代表 ItemStack 取首次遇到的。
 */
public final class NpcShopIndex {

    /** 一个可购买条目:代表物品 + 最低单价 + 汇总来源。 */
    public static final class Entry {
        public final ItemStack stack;   // 代表(stackSize 归一为 1)
        public final String uid;        // StorageData.uidOf
        public final long price;        // 最低单价
        public final int shops;         // 出现过的商店条数(信息用)

        Entry(ItemStack stack, String uid, long price, int shops) {
            this.stack = stack;
            this.uid = uid;
            this.price = price;
            this.shops = shops;
        }
    }

    private static Map<String, Entry> catalog;
    private static String error;

    private NpcShopIndex() {}

    /** 目录(uid → 最低价条目),按 uid 保序。首次调用构建,{@link #reload()} 重建。 */
    public static synchronized Map<String, Entry> catalog() {
        if (catalog == null) build();
        return catalog;
    }

    /** 上次构建的失败原因(mod 缺席时为 null 且目录为空)。 */
    public static synchronized String error() {
        return error;
    }

    public static synchronized void reload() {
        catalog = null;
        error = null;
    }

    private static void build() {
        Map<String, Entry> map = new LinkedHashMap<String, Entry>();
        Class<?> api;
        try {
            api = Class.forName("project.studio.manametalmod.ManaMetalAPI");
        } catch (Throwable t) {
            catalog = map; // mod 缺席:空目录,不报错
            return;
        }
        String[] fields = {"NpcSuiteHumanMale", "NpcSuiteHumanFemale"};
        for (int f = 0; f < fields.length; f++) {
            Object suites;
            try {
                Field fld = api.getField(fields[f]);
                suites = fld.get(null);
            } catch (Throwable t) {
                continue;
            }
            if (!(suites instanceof List)) continue;
            List<?> list = (List<?>) suites;
            for (int i = 0; i < list.size(); i++) {
                collect(list.get(i), map);
            }
        }
        catalog = map;
    }

    /** 一个 NpcSuite → 其 storesList 的每条商品并入目录(同 uid 取更低价)。 */
    private static void collect(Object suite, Map<String, Entry> map) {
        Object stores;
        try {
            Field f = suite.getClass().getField("storesList");
            stores = f.get(suite);
        } catch (Throwable t) {
            return;
        }
        if (!(stores instanceof List)) return;
        List<?> l = (List<?>) stores;
        for (int i = 0; i < l.size(); i++) {
            Object c = l.get(i);
            if (c == null) continue;
            ItemStack stack;
            Long price;
            try {
                stack = (ItemStack) invoke(c, "getItem");
                Object p = invoke(c, "getPrice");
                price = p instanceof Integer ? Long.valueOf(((Integer) p).longValue()) : null;
            } catch (Throwable t) {
                continue;
            }
            if (stack == null || stack.getItem() == null || price == null || price.longValue() <= 0) continue;
            merge(map, StorageData.uidOf(stack), stack, price.longValue());
        }
    }

    /** 并入一条(uid, 单价):同 uid 保留最低价与首次的代表 stack,shops 计数累加。 */
    static void merge(Map<String, Entry> map, String uid, ItemStack stack, long price) {
        Entry old = map.get(uid);
        if (old == null) {
            ItemStack rep = stack.copy();
            rep.stackSize = 1;
            map.put(uid, new Entry(rep, uid, price, 1));
        } else if (price < old.price) {
            map.put(uid, new Entry(old.stack, uid, price, old.shops + 1));
        } else {
            map.put(uid, new Entry(old.stack, uid, old.price, old.shops + 1));
        }
    }

    private static Object invoke(Object target, String method) throws Exception {
        Method m = null;
        Class<?> c = target.getClass();
        while (m == null && c != null) {
            try { m = c.getMethod(method); } catch (NoSuchMethodException e) { c = c.getSuperclass(); }
        }
        if (m == null) return null;
        m.setAccessible(true);
        return m.invoke(target);
    }

    /** 目录条目数(mod 缺席 = 0)。 */
    public static synchronized int size() {
        return catalog().size();
    }

    /** 按 uid 查条目,没有返回 null。 */
    public static Entry find(String uid) {
        return uid == null ? null : catalog().get(uid);
    }

    /** 列目录的一页(每页 pageSize 条);越界返回空。 */
    public static List<Entry> page(int pageIndex, int pageSize) {
        List<Entry> all = new ArrayList<Entry>(catalog().values());
        int from = pageIndex * pageSize;
        if (from >= all.size() || from < 0) return new ArrayList<Entry>();
        int to = Math.min(all.size(), from + pageSize);
        return new ArrayList<Entry>(all.subList(from, to));
    }

    // ---------- 购买:扣 MMM 金钱属性(NbtMoney) + 入轮椅存储 ----------

    /**
     * 买 n 件(用户拍板:全部商品直接可买,价格取最低价)。
     *
     * 金钱 = MMM.getEntityNBT(player).money : NbtMoney(玩家实体属性,不是物品);
     * 只有 addMoney/getMoney/setMoneyToZero,没有 removeMoney → 直接写 protected long money,
     * 再调 Update() 让客户端同步(不同步 = 界面金额错乱)。
     * 顺序:先判余额 → 扣钱 → 入库;入库被拒(类型上限/NBT 超限)则把钱回补,账本回起点。
     */
    public static String buy(net.minecraft.entity.player.EntityPlayer p, Entry e, int n,
                             carliber.value.StorageData st) {
        if (e == null) return "no such item in shop";
        if (n < 1) n = 1;
        long total = e.price * (long) n;
        if (total < 0) return "price overflow";
        Object money = moneyOf(p);
        if (money == null) return "MMM money unavailable (mod absent or not a player)";
        long have;
        try {
            Object h = invoke(money, "getMoney");
            if (!(h instanceof Long)) return "MMM money unavailable";
            have = ((Long) h).longValue();
        } catch (Throwable t) {
            return "MMM money read failed: " + t;
        }
        if (have < total) return "not enough money: need " + total + " have " + have;
        if (!setMoney(money, have - total)) return "MMM money write failed";
        ItemStack give = e.stack.copy();
        give.stackSize = n;
        String err = st.deposit(give);
        if (err != null) {
            setMoney(money, have); // 回补:入库被拒则钱不动
            return "failed: " + err + " (money refunded)";
        }
        return "bought " + n + "x " + give.getUnlocalizedName() + " for " + total + " (left " + (have - total) + ")";
    }

    /** MMM.getEntityNBT(player).money → NbtMoney 实例;不可用返回 null。 */
    private static Object moneyOf(net.minecraft.entity.player.EntityPlayer p) {
        try {
            Class<?> mmm = Class.forName("project.studio.manametalmod.MMM");
            Method m = mmm.getMethod("getEntityNBT", net.minecraft.entity.player.EntityPlayer.class);
            m.setAccessible(true);
            Object root = m.invoke(null, p);
            if (root == null) return null;
            Field f = root.getClass().getField("money");
            return f.get(root);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 写 NbtMoney.money(protected long)并调 Update() 同步;成功返回 true。 */
    private static boolean setMoney(Object money, long value) {
        try {
            Field f = null;
            Class<?> c = money.getClass();
            while (f == null && c != null) {
                try { f = c.getDeclaredField("money"); } catch (NoSuchFieldException e) { c = c.getSuperclass(); }
            }
            if (f == null) return false;
            f.setAccessible(true);
            f.setLong(money, value);
            invoke(money, "Update"); // 客户端同步(漏调 = 界面金额不错位)
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
