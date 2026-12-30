package carliber.recipe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import net.minecraft.item.ItemStack;
import net.minecraftforge.oredict.OreDictionary;
import carliber.value.PriceRegistry;
import carliber.value.StorageData;

/**
 * 正向配方(便捷制作 craft 的执行单元):一份 = output.stackSize 个产物,消耗每个 Ing 的 amount 个。
 *
 * 与 {@link ReverseRecipeIndex.Source}(dismantle 的纯物品视图)同源:ReverseRecipeIndex 的 adapter
 * 只枚举一次,两个视图各取所需——改 adapter 只改一处,craft/dismantle 永远看同一张表
 * (doc/craft-design.md §2.3 闭环)。维度见 {@link Kind}:物品(ITEM)与资源(RES:魔力 "mana"、要素 "aspect:<tag>");
 * 流体/气体/经验待 P5 扩(§三)。
 */
public final class Recipe {

    /** 资源账本里的魔力 uid(裸名,与 "rf"/"xp" 同约定)。 */
    public static final String RES_MANA = "mana";
    /** 资源账本里要素 uid 的前缀(StorageData 约定,GUI 按它显示「源质: <tag>」),后接 TC Aspect tag,如 aspect:Aer。 */
    public static final String RES_ASPECT = "aspect:";
    /** 递归子合成上限(设计稿 §4.3):深度、总结点数。 */
    public static final int RECURSE_DEPTH = 4;
    public static final int RECURSE_NODES = 256;

    /** ITEM = 物品候选;RES = 资源账本条目(resKey)。 */
    public enum Kind { ITEM, RES }

    /** 一个输入位:候选 uid(矿辞 / IC2 变体 / wildcard 展开)任一满足即可,每份需要 amount 个;MANA 走资源账本。 */
    public static final class Ing {
        /** 展示用代表(第一候选),stackSize 恒 1;wildcard 输入用 @0 代表(名字安全) */
        public final ItemStack repr;
        /** 精确候选 uid,去重保序 */
        public final List<String> uids;
        /** wildcard 输入的物品 key(modid:name):账本里该物品任意 meta、无 NBT 的变体都算候选 */
        public final List<String> wildcards;
        /** 不可作候选的精确 uid(wildcard 输入的例外,如修复边排除满耐久那件);通常为空 */
        public final List<String> exclude;
        public final long amount;
        public final Kind kind;
        /** RES 的账本 key(ITEM 为 null) */
        public final String resKey;
        /** 催化剂(材料角色,RSI InputConsumption.CATALYST 同义):参与配方但不消耗——只要求预留 amount 个一次
         *  (不随 runs 倍增)、不扣料、不进 dismantle 返还视图。如 AE2 压印器模具。 */
        public final boolean catalyst;

        Ing(Kind kind, ItemStack repr, List<String> uids, List<String> wildcards, long amount, String resKey,
                List<String> exclude, boolean catalyst) {
            this.kind = kind;
            this.repr = repr;
            this.uids = uids;
            this.wildcards = wildcards;
            this.exclude = exclude;
            this.amount = amount;
            this.resKey = resKey;
            this.catalyst = catalyst;
        }

        /** 本输入位在 runs 份下的需求量:催化剂只要求一份(不乘 runs),消耗材料乘 runs。 */
        public long need(long runs) {
            return catalyst ? amount : amount * runs;
        }

        /** 魔力输入:每份 amount 点,扣资源账本 {@link #RES_MANA}。 */
        public static Ing mana(long amount) {
            return res(RES_MANA, amount);
        }

        /** 资源输入:每份 amount 点,扣资源账本 key(魔力 "mana"、要素 "aspect:<tag>" 等;为 0 列缺口)。 */
        public static Ing res(String key, long amount) {
            return new Ing(Kind.RES, null, Collections.<String>emptyList(), Collections.<String>emptyList(), amount, key,
                    Collections.<String>emptyList(), false);
        }

        /** 催化剂输入(参与不消耗,每份只需 1 个)。 */
        public static Ing catalyst(ItemStack st) {
            if (st == null) return null;
            return ofVariants(Collections.singletonList(st), 1, Collections.<String>emptyList(), true);
        }

        /** 账本里可用量:RES 查资源账本;ITEM = 候选 uid 存量之和(饱和)。 */
        public long have(StorageData st) {
            if (kind == Kind.RES) return st.countRes(resKey);
            long have = 0;
            for (String u : candidates(st)) have = satAdd(have, st.count(u));
            return have;
        }

        /** 扣 n:RES 直接 takeRes;ITEM 候选存量多者优先、跨候选凑够。
         *  实扣记入 took(key -> 量,回补用)、receipt 追加明细;返回是否扣满。 */
        public boolean take(StorageData st, long n, Map<String, Long> took, StringBuilder receipt) {
            if (catalyst) return true; // 催化:不扣(缺口检查已要求 have >= need)
            if (kind == Kind.RES) {
                long t = st.takeRes(resKey, n);
                record(took, receipt, resKey, t, resKey);
                return t >= n;
            }
            long left = n;
            List<String> pool = candidates(st);
            while (left > 0 && !pool.isEmpty()) {
                String best = pool.get(0);
                long bestCount = st.count(best);
                for (String u : pool) {
                    long c = st.count(u);
                    if (c > bestCount) {
                        best = u;
                        bestCount = c;
                    }
                }
                pool.remove(best);
                long t = st.withdraw(best, left);
                if (t > 0) {
                    left -= t;
                    record(took, receipt, best, t, nameOf(st, best));
                }
            }
            return left <= 0;
        }

        private static void record(Map<String, Long> took, StringBuilder receipt, String key, long t, String label) {
            if (t <= 0) return;
            Long prev = took.get(key);
            took.put(key, Long.valueOf((prev == null ? 0L : prev.longValue()) + t));
            receipt.append(" -").append(t).append("x ").append(label);
        }

        /** 本输入位在账本里的全部候选 uid:精确候选 + wildcard 按物品 key 前缀匹配(无 NBT 变体)。
         *  不走 Item.getSubItems:那是客户端侧方法,dev dedicated server 实测对 planks@32767 只回 1 个 @0
         *  (smoke 2026-12-28),按它展开会让服务端 craft 船只认橡木。 */
        public List<String> candidates(StorageData st) {
            LinkedHashSet<String> c = new LinkedHashSet<String>(uids);
            for (String w : wildcards) {
                String prefix = w + "@";
                for (String k : st.counts.keySet()) {
                    if (k.startsWith(prefix) && k.indexOf('~') < 0 && !exclude.contains(k)) c.add(k);
                }
            }
            return new ArrayList<String>(c);
        }

        /** 单一物品输入(每份 stackSize 个)。 */
        public static Ing of(ItemStack st) {
            if (st == null) return null;
            return ofVariants(Collections.singletonList(st), st.stackSize);
        }

        /** 多变体输入(矿辞 List / IC2 IRecipeInput.getInputs()),每份 amount 个。
         *  wildcard meta(32767,如 vanilla 船的 planks@32767 —— CraftingManager.addRecipe Block 分支 javap 实证)
         *  记为物品 key,craft 时按账本前缀匹配任意 meta。 */
        public static Ing ofVariants(List<ItemStack> variants, long amount) {
            return ofVariants(variants, amount, Collections.<String>emptyList());
        }

        /** 同上,但 wildcard 输入排除 exclude 里的精确 uid。 */
        public static Ing ofVariants(List<ItemStack> variants, long amount, List<String> exclude) {
            return ofVariants(variants, amount, exclude, false);
        }

        /** 同上,可标催化剂(参与不消耗)。 */
        public static Ing ofVariants(List<ItemStack> variants, long amount, List<String> exclude, boolean catalyst) {
            LinkedHashSet<String> uids = new LinkedHashSet<String>();
            LinkedHashSet<String> wildcards = new LinkedHashSet<String>();
            ItemStack repr = null;
            for (ItemStack v : variants) {
                if (v == null || v.getItem() == null) continue;
                if (repr == null) {
                    repr = v.copy();
                    repr.stackSize = 1;
                }
                if (v.getItemDamage() == OreDictionary.WILDCARD_VALUE) {
                    wildcards.add(PriceRegistry.key(v.getItem()));
                    repr.setItemDamage(0);
                } else {
                    uids.add(StorageData.uidOf(v));
                }
            }
            if (repr == null) return null;
            return new Ing(Kind.ITEM, repr, new ArrayList<String>(uids), new ArrayList<String>(wildcards), amount, null,
                    new ArrayList<String>(exclude), catalyst);
        }
    }

    public final String system;
    public final List<Ing> inputs;
    /** 每份产出(stackSize = 每份个数;RES 产物时为 null,看 {@link #outputKey}) */
    public final ItemStack output;
    /** RES 产物(流体 / 气体等资源账本 key,如 "fluid:iron"、"gas:hydrogen");null = 物品产物(P5) */
    public final String outputKey;
    /** RES 产物每份数量(物品产物为 0) */
    public final long outputAmount;
    /** 能否 dismantle:配方表来源 true;手写边 / 铁砧修复 / RES 产物等「原料拆不回」的来源 false(只进 craft,reverse() 过滤)。 */
    public final boolean dismantlable;

    public Recipe(String system, List<Ing> inputs, ItemStack output) {
        this(system, inputs, output, true);
    }

    public Recipe(String system, List<Ing> inputs, ItemStack output, boolean dismantlable) {
        this.system = system;
        this.inputs = inputs;
        this.output = output;
        this.outputKey = null;
        this.outputAmount = 0;
        this.dismantlable = dismantlable;
    }

    /** RES 产物(流体 / 气体…进资源账本):每份 outputAmount 点;dismantle 对象是物品 → 不可拆。 */
    Recipe(String system, List<Ing> inputs, String outputKey, long outputAmount) {
        this.system = system;
        this.inputs = inputs;
        this.output = null;
        this.outputKey = outputKey;
        this.outputAmount = outputAmount;
        this.dismantlable = false;
    }

    /** 每份产出数量 = 物品 stackSize 或 RES outputAmount。 */
    public long perRun() {
        return outputKey != null ? outputAmount : output.stackSize;
    }

    /** 产物展示名:RES key 或物品名。 */
    public String outputName() {
        return outputKey != null ? outputKey : output.getUnlocalizedName();
    }

    /** 来源视图(craft 列表展示 + dismantle 返还):每个输入位取代表 × amount(变体信息丢弃——dismantle 只需返还一个代表)。
     *  不可逆边的视图只用于展示,不会进 reverse()。 */
    ReverseRecipeIndex.Source toSource() {
        List<ItemStack> ins = new ArrayList<ItemStack>();
        for (Ing ing : inputs) {
            if (ing.kind != Kind.ITEM || ing.catalyst) continue; // 资源输入与催化剂不进 dismantle 视图
            ItemStack c = ing.repr.copy();
            c.stackSize = (int) Math.min(ing.amount, Integer.MAX_VALUE);
            ins.add(c);
        }
        return new ReverseRecipeIndex.Source(system, ins, output == null ? null : output.copy(), outputKey, outputAmount);
    }

    /** 执行 runs 份。返回给玩家看的一行文本:成功 "crafted …";失败 "missing: …" 且账本零变动。
     *  journey 不特判:withdraw 自带短路(取出不扣),缺口检查照做——journey 不是凭空生成。 */
    public String craft(StorageData st, long runs) {
        if (runs < 1) runs = 1;
        // 1. 先算全部缺口,不足则一件不扣(设计稿 §2.1 不变式 3)
        StringBuilder miss = new StringBuilder();
        for (Ing ing : inputs) {
            long need = ing.need(runs);
            long have = ing.have(st);
            if (have < need) {
                if (miss.length() > 0) miss.append("; ");
                miss.append(display(ing)).append(" need ").append(need).append(" have ").append(have);
            }
        }
        if (miss.length() > 0) return "missing: " + miss;
        // 2. 扣料:每个输入位自己扣(ITEM 候选存量多者优先、INF 自然最前;RES 走资源账本)
        LinkedHashMap<String, Long> took = new LinkedHashMap<String, Long>(); // key -> 已扣(产物入库被拒时据此回补)
        StringBuilder receipt = new StringBuilder();
        LinkedHashSet<String> resKeys = new LinkedHashSet<String>();
        for (Ing ing : inputs) if (ing.kind == Kind.RES) resKeys.add(ing.resKey);
        for (Ing ing : inputs) {
            if (!ing.take(st, ing.amount * runs, took, receipt)) {
                throw new IllegalStateException("craft: withdraw came up short after missing-check passed: " + display(ing));
            }
        }
        // 3. 产物入库;RES 产物进资源账本(被拒则回补已扣,账本回起点);物品被拒(类型上限 / NBT 过大)同理
        long out = perRun() * runs;
        if (outputKey != null) {
            if (!st.addRes(outputKey, out)) {
                refund(st, took, resKeys);
                return "failed: resource ledger rejected " + outputKey + " (inputs refunded)";
            }
        } else {
            while (out > 0) {
                int chunk = (int) Math.min(out, Integer.MAX_VALUE);
                ItemStack give = output.copy();
                give.stackSize = chunk;
                String err = st.deposit(give);
                if (err != null) {
                    refund(st, took, resKeys);
                    return "failed: " + err + " (inputs refunded)";
                }
                out -= chunk;
            }
        }
        return "crafted " + runs + " run(s) [" + system + "]" + receipt + " -> " + (perRun() * runs) + "x " + outputName();
    }

    /** 递归 craft(设计稿 §4.3,默认关):本配方有缺口的物品输入,若自身可 craft 则先递归合成补足(固定 source 0,
     *  §4.2 不自动降级),再做本层。深度 ≤ {@link #RECURSE_DEPTH}、总结点 ≤ {@link #RECURSE_NODES}、同一产物在递归
     *  路径上不重展(防环:交回本层报 missing)。每个子合成自身原子(独立扣料入库);本层仍失败不回滚子合成——
     *  中间材料已在账本,等价不丢失。返回:单行 = 仅本层;多行 "子合成 | … | 本层"。 */
    public String craftRecursive(StorageData st, long runs) {
        StringBuilder log = new StringBuilder();
        String top = craftTree(st, this, runs, 0, new int[1], new ArrayList<String>(), log);
        return log.length() == 0 ? top : log.append(" | ").append(top).toString();
    }

    private static String craftTree(StorageData st, Recipe r, long runs, int depth, int[] nodes,
                                    List<String> path, StringBuilder log) {
        if (++nodes[0] > RECURSE_NODES) return "recursive limit: more than " + RECURSE_NODES + " nodes";
        for (Ing ing : r.inputs) {
            if (ing.kind == Kind.ITEM && (ing.repr == null || ing.repr.getItem() == null)) continue;
            String key = ing.kind == Kind.RES ? ing.resKey : StorageData.uidOf(ing.repr); // wildcard 输入按 @0 代表反查(产物落回候选池)
            long need = ing.need(runs);
            long have = ing.have(st);
            if (have >= need) continue; // INF 自然在此短路
            if (path.contains(key)) continue;
            List<Recipe> subs = ing.kind == Kind.RES
                    ? ReverseRecipeIndex.reverseRecipesRes(ing.resKey) : ReverseRecipeIndex.reverseRecipes(ing.repr);
            if (subs.isEmpty()) continue;
            Recipe sub = chooseSub(subs, st, path);
            if (sub == null) continue; // 全部候选都会成环:不递归,交回本层报 missing
            if (depth + 1 > RECURSE_DEPTH) {
                return "recursive limit: depth > " + RECURSE_DEPTH + " at " + key;
            }
            long per = Math.max(1, sub.perRun());
            long k = (need - have + per - 1) / per; // 向上取整的份数
            path.add(key);
            String s = craftTree(st, sub, k, depth + 1, nodes, path, log);
            path.remove(path.size() - 1);
            if (!s.startsWith("crafted")) return "recursive sub-craft failed: " + s;
            if (log.length() > 0) log.append(" | ");
            log.append(s);
        }
        return r.craft(st, runs);
    }

    /** 候选配方择优(替代配方):跳过产物已在递归路径上的(会成环),按「本层可直接满足(不缺口)的输入位数」
     *  打分取最高;同分取靠前。全部候选成环 → null(不递归,交回本层报 missing)。
     *  共用材料:按缺口 (need - have) 向上取整,同一产物第二次需求时 have 已补上 → 不重复过量合成。 */
    static Recipe chooseSub(List<Recipe> subs, StorageData st, List<String> path) {
        Recipe best = null;
        int bestScore = -1;
        for (int i = 0; i < subs.size(); i++) {
            Recipe c = subs.get(i);
            String ck = productKey(c);
            if (ck != null && path.contains(ck)) continue; // 会成环
            int score = 0;
            for (int j = 0; j < c.inputs.size(); j++) {
                Ing in = c.inputs.get(j);
                if (in.kind == Kind.ITEM && (in.repr == null || in.repr.getItem() == null)) continue;
                if (in.have(st) >= in.need(1)) score++;
            }
            if (score > bestScore) { bestScore = score; best = c; }
        }
        return best;
    }

    /** 配方产物在账本里的 key(物品 uid 或 RES key);产物不可用时 null。 */
    static String productKey(Recipe r) {
        if (r.outputKey != null) return r.outputKey;
        return r.output == null || r.output.getItem() == null ? null : StorageData.uidOf(r.output);
    }

    private static void refund(StorageData st, LinkedHashMap<String, Long> took, LinkedHashSet<String> resKeys) {
        for (Map.Entry<String, Long> e : took.entrySet()) {
            if (resKeys.contains(e.getKey())) {
                st.addRes(e.getKey(), e.getValue().longValue());
                continue;
            }
            ItemStack back = st.protoOf(e.getKey());
            if (back == null) {
                cpw.mods.fml.common.FMLLog.severe("[carliber] craft refund: no prototype for %s, %d lost",
                        new Object[]{e.getKey(), e.getValue()});
                continue;
            }
            long amt = e.getValue().longValue();
            while (amt > 0) {
                int chunk = (int) Math.min(amt, Integer.MAX_VALUE);
                ItemStack give = back.copy();
                give.stackSize = chunk;
                st.deposit(give);
                amt -= chunk;
            }
        }
    }

    private static String display(Ing ing) {
        return ing.kind == Kind.RES ? ing.resKey : ing.repr.getUnlocalizedName();
    }

    private static String nameOf(StorageData st, String uid) {
        ItemStack p = st.protoOf(uid);
        return p == null ? uid : p.getUnlocalizedName();
    }

    /** 两个候选都 INF 时不许溢出成负数 */
    private static long satAdd(long a, long b) {
        long s = a + b;
        return a > 0 && b > 0 && s < 0 ? Long.MAX_VALUE : s;
    }
}
