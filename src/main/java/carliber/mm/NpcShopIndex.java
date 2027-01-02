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
        sampleStoreTypes(map);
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
        collectCommodities((List<?>) stores, map);
    }

    /** Icommodity 列表 → 并入目录（同 uid 取更低价）。 */
    private static void collectCommodities(List<?> l, Map<String, Entry> map) {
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

    /** MMM 实证（7.5.0-2 / 8.0.7）：静态 NpcSuite.storesList 全为 null（addNpcUseRandomStore 传 null），
     *  商品由 NpcStoreType.getItems(type, Random) 按店型给出：84 个店型里 83 个是固定商品表（Random 未用），
     *  只有 potFood（烹饪锅菜品）按 Random 抽 3~6 道随机菜。所以每店型调一次即得固定表；
     *  potFood 直接按池枚举 33 道菜（{@link #potFoodPool}）——全程无随机采样。mod 缺席/方法移位静默跳过。 */
    private static void sampleStoreTypes(Map<String, Entry> map) {
        Class<?> type;
        Object[] values;
        Method getItems;
        try {
            type = Class.forName("project.studio.manametalmod.npc.NpcStoreType");
            values = (Object[]) type.getMethod("values").invoke(null);
            getItems = type.getMethod("getItems", type, java.util.Random.class);
        } catch (Throwable t) {
            return;
        }
        for (int i = 0; i < values.length; i++) {
            try {
                Object a = getItems.invoke(null, values[i], new java.util.Random(0L));
                Object b = getItems.invoke(null, values[i], new java.util.Random(1L));
                // 两次结果一致 = 固定商品表（83/84 个店型）；不一致 = 随机装备店（品质/颜色/强化值/价格随机，
                // 走 ItemStrengthenHelp.getItems → 本来就没有固定目录，不收）或 potFood（由 potFoodPool 枚全池）
                if (a instanceof List && sameUids((List<?>) a, b)) collectCommodities((List<?>) a, map);
            } catch (Throwable t) {
                // 单店型失败跳过
            }
        }
        potFoodPool(map);
        bestGearSets(map);
    }

    /** 强化装备店（3 个级别 × 12 件，ItemStrengthenHelp.getItems(level, Random)）的属性最高一套：
     *  品质取商店可出最高 Sophisticated（getItemQualitys(false,false) 只出 Junk/Normal/Rare/Sophisticated），
     *  附魔等级 30、extra_attack 20、两个展示值 50/50、外观值 9（各参数在 getItems 里的上界），
     *  价格 = money[level] + money[level]*20*0.1f（原公式）。
     *  附魔：getRandomWeaponColor 内部会随机附魔 → 调用后把 ench/StoredEnchantments 标签清掉（用户口径：不要附魔，
     *  比随机附魔更确定；要「全部可附魔全打上」需另枚举 canApply 附魔）。 */
    private static void bestGearSets(Map<String, Entry> map) {
        try {
            Class<?> h = Class.forName("project.studio.manametalmod.rpg.ItemStrengthenHelp");
            Class<?> q = Class.forName("project.studio.manametalmod.api.Quality");
            Object best = q.getField("Sophisticated").get(null);
            Method gen = h.getMethod("getRandomWeaponColor", net.minecraft.item.Item.class,
                    int.class, int.class, int.class, int.class, int.class, q, int.class, java.util.Random.class);
            int[] colors = (int[]) h.getField("colors").get(null);
            int[] money = (int[]) h.getField("money").get(null);
            String[] parts = {"sword", "dagger", "hammer", "Bow", "BlowingArrows", "book",
                    "MagicWand", "sickle", "fan", "Shortcane", "Katana", "Javelin"};
            Method npcWeapon = h.getMethod("getNpcWeapon", int.class);
            for (int level = 0; level < 3 && level < money.length; level++) {
                Object tools = npcWeapon.invoke(null, Integer.valueOf(level));
                long price = (long) ((float) money[level] + (float) money[level] * 20f * 0.1f);
                for (int p = 0; p < parts.length; p++) {
                    try {
                        Object item = tools.getClass().getField(parts[p]).get(tools);
                        if (!(item instanceof net.minecraft.item.Item)) continue;
                        Object st = gen.invoke(null, item, Integer.valueOf(colors[colors.length - 1]),
                                Integer.valueOf(30), Integer.valueOf(20), Integer.valueOf(50),
                                Integer.valueOf(50), best, Integer.valueOf(9),
                                new java.util.Random((long) level * 100 + p));
                        if (st instanceof ItemStack && ((ItemStack) st).getItem() != null) {
                            ItemStack s = (ItemStack) st;
                            if (s.getTagCompound() != null) {
                                s.getTagCompound().removeTag("ench");
                                s.getTagCompound().removeTag("StoredEnchantments");
                            }
                            merge(map, StorageData.uidOf(s), s, price);
                        }
                    } catch (Throwable t) {
                        // 单个部件失败跳过
                    }
                }
            }
        } catch (Throwable t) {
            // mod 缺席 / 结构变化
        }
    }

    /** 两次 getItems 结果是否为同一组商品（uid 集合相等）——用于区分固定表与随机生成店。 */
    private static boolean sameUids(List<?> a, Object b) {
        if (!(b instanceof List)) return false;
        List<?> l2 = (List<?>) b;
        if (a.size() != l2.size()) return false;
        java.util.Set<String> s1 = new java.util.HashSet<String>();
        java.util.Set<String> s2 = new java.util.HashSet<String>();
        for (int i = 0; i < a.size(); i++) {
            String u1 = uidOfCommodity(a.get(i));
            String u2 = uidOfCommodity(l2.get(i));
            if (u1 == null || u2 == null) return false;
            s1.add(u1);
            s2.add(u2);
        }
        return s1.equals(s2);
    }

    private static String uidOfCommodity(Object c) {
        if (c == null) return null;
        try {
            Object st = invoke(c, "getItem");
            if (st instanceof ItemStack && ((ItemStack) st).getItem() != null) {
                return StorageData.uidOf((ItemStack) st);
            }
        } catch (Throwable t) {
            // 忽略
        }
        return null;
    }

    /** potFood 店：getItems 的随机分支从 `TileEntityPot.getFoodCopy(seed, 2, 3, FoodTaste.Salt)`
     *  （seed = nextInt(34) 且 0 跳过 → 1..33）抽菜、每条定价 4500 → 直接枚举 33 个种子拿全池。 */
    private static void potFoodPool(Map<String, Entry> map) {
        try {
            Class<?> pot = Class.forName("project.studio.manametalmod.produce.cuisine.TileEntityPot");
            Class<?> taste = Class.forName("project.studio.manametalmod.produce.cuisine.FoodTaste");
            Object salt = taste.getField("Salt").get(null);
            Method foodCopy = pot.getMethod("getFoodCopy", int.class, int.class, int.class, taste);
            for (int seed = 1; seed <= 33; seed++) {
                try {
                    Object st = foodCopy.invoke(null, Integer.valueOf(seed), Integer.valueOf(2),
                            Integer.valueOf(3), salt);
                    if (st instanceof ItemStack && ((ItemStack) st).getItem() != null) {
                        merge(map, StorageData.uidOf((ItemStack) st), (ItemStack) st, 4500L);
                    }
                } catch (Throwable t) {
                    // 单个种子失败跳过
                }
            }
        } catch (Throwable t) {
            // mod 缺席 / 结构变化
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

    // ---------- 购买:金钱设上限(无限钱) + 入轮椅存储 ----------

    /** MMM 金钱上限（javap 实证 NbtMoney.add/tryAddMoney/addMoney：9000000000000000000L，超限钳到它）。 */
    public static final long MONEY_MAX = 9000000000000000000L;

    /** 把玩家的 MMM 金钱属性设为上限（无限钱，9e18）；mod 缺席/写失败返回 false。 */
    public static boolean setInfiniteMoney(net.minecraft.entity.player.EntityPlayer p) {
        Object money = moneyOf(p);
        return money != null && setMoney(money, MONEY_MAX);
    }

    /**
     * 买 n 件（用户拍板：全部商品直接可买；价格无意义——圆石∞ 卖当铺就无限钱）。
     * 购买时把 MMM 金钱直接设为上限 MONEY_MAX（9e18），不判余额、不扣钱，只入轮椅存储。
     * 金钱 = MMM.getEntityNBT(player).money（NbtMoney，protected long money），直接写字段并调 Update() 同步。
     */
    public static String buy(net.minecraft.entity.player.EntityPlayer p, Entry e, int n,
                             carliber.value.StorageData st) {
        if (e == null) return "no such item in shop";
        if (n < 1) n = 1;
        Object money = moneyOf(p);
        if (money == null) return "MMM money unavailable (mod absent or not a player)";
        setMoney(money, MONEY_MAX); // 金钱设上限（无限）
        ItemStack give = e.stack.copy();
        give.stackSize = n;
        String err = st.deposit(give);
        if (err != null) return "failed: " + err;
        return "bought " + n + "x " + give.getUnlocalizedName() + " (money set to " + MONEY_MAX + ")";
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
