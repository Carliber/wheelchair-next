package carliber.recipe;

import cpw.mods.fml.common.registry.GameRegistry;
import net.minecraft.item.ItemStack;
import net.minecraftforge.oredict.OreDictionary;
import carliber.value.StorageData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 手写边表(设计稿 doc/craft-design.md §4.2 / §六 P3b):没有配方表、也不是纯函数的转化途径,按行手写。
 * 行格式 {@code <载体> | <输入,输入,…> | <输出>};token:
 * <ul>
 * <li>{@code modid:name[@meta|@*][*n]} 物品(默认 @0;@* = 任意 meta 的 wildcard 输入);</li>
 * <li>{@code ore:<name>[*n]} 矿辞;{@code res:<key>[*n]} 资源账本条目(mana / xp / aspect:<tag>…)。</li>
 * </ul>
 * 输出 = 物品 token 或 {@code res:<key>[*n]}(资源产物,P5 流体/气体进账本);{@code #} 起头 = 注释,空行跳过。
 *
 * 只进 craft 正向,不进 dismantle(全部 {@code dismantlable=false}):手写边不保证「原料 = 产物可拆回」。
 * 两层:{@link #parseLine} 纯语法(无 registry,可单测)+ {@link #build} 注册表解析(物品 / 矿辞 / 资源)。
 * 来源:内置默认边(AE2,物品经 AEApi 定义反射,缺席跳过)+ cfg {@code craft.custom}(解析失败 error 日志,该行丢弃)。
 */
public final class CustomEdges {

    /** 一个 token:'I' 物品 / 'O' 矿辞 / 'R' 资源账本 key。 */
    public static final class Tok {
        public final char kind;
        /** I: "modid:name";O: 矿辞名;R: 账本 key */
        public final String name;
        /** I 专用:meta;@* 为 {@link OreDictionary#WILDCARD_VALUE}(任意 meta 的 wildcard 输入) */
        public final int meta;
        /** 每份个数(1..Integer.MAX_VALUE) */
        public final long n;

        Tok(char kind, String name, int meta, long n) {
            this.kind = kind;
            this.name = name;
            this.meta = meta;
            this.n = n;
        }
    }

    /** 一行解析结果:载体 + 输入 token 列表 + 输出 token。 */
    public static final class Line {
        public final String carrier;
        public final List<Tok> inputs;
        public final Tok output;

        Line(String carrier, List<Tok> inputs, Tok output) {
            this.carrier = carrier;
            this.inputs = inputs;
            this.output = output;
        }
    }

    private static final List<Recipe> EDGES = new ArrayList<Recipe>();

    private CustomEdges() {}

    /** 语法层(纯函数):注释 / 空行返回 null;格式错误抛 {@link IllegalArgumentException}(信息含原因)。 */
    public static Line parseLine(String raw) {
        String line = raw == null ? "" : raw.trim();
        if (line.length() == 0 || line.charAt(0) == '#') return null;
        String[] parts = line.split("\\|");
        if (parts.length != 3) {
            throw new IllegalArgumentException("need 3 columns \"carrier | inputs | output\", got " + parts.length);
        }
        String carrier = parts[0].trim();
        if (carrier.length() == 0) throw new IllegalArgumentException("empty carrier");
        List<Tok> inputs = new ArrayList<Tok>();
        String[] inTokens = parts[1].trim().split(",");
        for (int i = 0; i < inTokens.length; i++) {
            String t = inTokens[i].trim();
            if (t.length() == 0) continue;
            inputs.add(parseTok(t));
        }
        if (inputs.isEmpty()) throw new IllegalArgumentException("no inputs");
        Tok out = parseTok(parts[2].trim());
        if (out.kind == 'O') throw new IllegalArgumentException("output must be an item or res: token: " + parts[2].trim());
        if (out.meta == OreDictionary.WILDCARD_VALUE) throw new IllegalArgumentException("output meta cannot be @*");
        return new Line(carrier, inputs, out);
    }

    /** token → Tok。数量分隔符 = 最后一个 '*' 且不是结尾的 wildcard 星('@*' 结尾不 split;'@**n' = wildcard × n)。 */
    private static Tok parseTok(String t) {
        long n = 1;
        int star = t.lastIndexOf('*');
        if (star >= 0 && !t.endsWith("@*")) {
            String num = t.substring(star + 1);
            t = t.substring(0, star);
            try {
                n = Long.parseLong(num);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("bad amount \"" + num + "\"");
            }
            if (n < 1 || n > Integer.MAX_VALUE) throw new IllegalArgumentException("amount out of range: " + num);
        }
        if (t.startsWith("ore:")) {
            String name = t.substring(4);
            if (name.length() == 0) throw new IllegalArgumentException("empty ore name");
            return new Tok('O', name, 0, n);
        }
        if (t.startsWith("res:")) {
            String key = t.substring(4);
            if (key.length() == 0) throw new IllegalArgumentException("empty res key");
            return new Tok('R', key, 0, n);
        }
        int at = t.indexOf('@');
        int meta = 0;
        if (at >= 0) {
            String m = t.substring(at + 1);
            t = t.substring(0, at);
            if (m.equals("*")) {
                meta = OreDictionary.WILDCARD_VALUE;
            } else {
                try {
                    meta = Integer.parseInt(m);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("bad meta \"" + m + "\"");
                }
                if (meta < 0) throw new IllegalArgumentException("negative meta: " + m);
            }
        }
        if (t.indexOf(':') <= 0) throw new IllegalArgumentException("item token must be modid:name: " + t);
        return new Tok('I', t, meta, n);
    }

    /** 注册表层:Line → Recipe(不可逆)。物品缺席 / 矿辞为空抛 {@link IllegalStateException}。 */
    public static Recipe build(Line l) {
        List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
        for (Tok t : l.inputs) {
            if (t.kind == 'R') {
                ins.add(Recipe.Ing.res(t.name, t.n));
            } else if (t.kind == 'O') {
                List<ItemStack> ores = OreDictionary.getOres(t.name);
                if (ores.isEmpty()) throw new IllegalStateException("empty ore dictionary: " + t.name);
                Recipe.Ing ing = Recipe.Ing.ofVariants(ores, t.n);
                if (ing == null) throw new IllegalStateException("ore dictionary has no items: " + t.name);
                ins.add(ing);
            } else {
                ins.add(Recipe.Ing.of(item(t)));
            }
        }
        if (l.output.kind == 'R') return new Recipe(l.carrier, ins, l.output.name, l.output.n); // 资源产物(P5)
        ItemStack out = item(l.output);
        return new Recipe(l.carrier, ins, out, false);
    }

    /** 物品 token → ItemStack(stackSize = n);未注册抛 IllegalStateException。 */
    private static ItemStack item(Tok t) {
        int c = t.name.indexOf(':');
        ItemStack st = GameRegistry.findItemStack(t.name.substring(0, c), t.name.substring(c + 1), (int) t.n);
        if (st == null || st.getItem() == null) throw new IllegalStateException("unknown item: " + t.name);
        if (t.meta != 0) st.setItemDamage(t.meta);
        return st;
    }

    /** 运行时注册一条(smoke / 其他系统用);格式错误原样抛出。返回注册后的配方。 */
    public static synchronized Recipe register(String line) {
        Recipe r = build(parseLine(line));
        EDGES.add(r);
        return r;
    }

    /** 重载:清空 → 内置默认边(若开)→ cfg 行(解析失败 error 日志,该行丢弃)。 */
    public static synchronized void reload(boolean defaults, List<String> cfgLines) {
        EDGES.clear();
        int builtin = 0;
        if (defaults) {
            for (Recipe r : builtin()) {
                if (r != null) {
                    EDGES.add(r);
                    builtin++;
                }
            }
        }
        int dropped = 0;
        for (String raw : cfgLines) {
            String line = raw == null ? "" : raw.trim();
            if (line.length() == 0 || line.charAt(0) == '#') continue;
            try {
                EDGES.add(build(parseLine(line)));
            } catch (RuntimeException e) {
                dropped++;
                cpw.mods.fml.common.FMLLog.severe("[carliber] craft.custom line dropped: %s (%s)",
                        new Object[]{line, String.valueOf(e.getMessage())});
            }
        }
        cpw.mods.fml.common.FMLLog.info("[carliber] custom edges: builtin %d + cfg %d = %d loaded, %d dropped",
                new Object[]{Integer.valueOf(builtin), Integer.valueOf(EDGES.size() - builtin),
                        Integer.valueOf(EDGES.size()), Integer.valueOf(dropped)});
    }

    /** 产物匹配的全部手写边(craft 正向视图;资源产物边不在此)。 */
    static synchronized void collect(ItemStack product, List<Recipe> out) {
        for (Recipe r : EDGES) {
            if (r.output != null && ReverseRecipeIndex.matches(r.output, product)) out.add(r);
        }
    }

    /** 资源产物匹配的手写边(fluid:/gas: …)。 */
    static synchronized void collectRes(String resKey, List<Recipe> out) {
        for (Recipe r : EDGES) {
            if (resKey.equals(r.outputKey)) out.add(r);
        }
    }

    /** 已加载的边数(日志 / 测试)。 */
    public static synchronized int size() {
        return EDGES.size();
    }

    /**
     * 内置默认边(javap appliedenergistics2-rv3-beta-690-GTNH,2026-12-28):
     * <ul>
     * <li>充能器 TileCharger.Tick_TileCharger 偏移 334-343:certusQuartzCrystalCharged().maybeStack(输入 stackSize) → 1:1;</li>
     * <li>福鲁伊克斯结晶:充能赛特斯石英掉落物 + 红石 + 下界石英 → fluixCrystal.maybeStack(2)(无水判定);</li>
     * <li>晶体种子 ItemCrystalSeed.triggerGrowth:progress 600 / 1200 / 1800 → purifiedXxx.maybeStack(stackSize) = 1:1;
     *     种子 damage = 进度(200 步长:CERTUS 0/200/400、NETHER 600/800/1000、FLUIX 1200/1400/1600;
     *     生长过的带 NBT progress,不在表内)。奇点阈值未实证,不入表。</li>
     * </ul>
     * 物品经 AEApi.instance().definitions().materials() / items() 反射取(主树无 AE2 jar);AE2 缺席 → 空表。
     */
    private static List<Recipe> builtin() {
        List<Recipe> l = new ArrayList<Recipe>();
        // 探真 AE2 的核心类而不是 appeng.api.AEApi:后者本树有桩(dev 无 AE2 时也会被探到)
        if (!present("appeng.core.AppEng")) {
            cpw.mods.fml.common.FMLLog.info("[carliber] custom edges: AE2 absent, builtin edges skipped",
                    new Object[0]);
            return l;
        }
        ItemStack certus = ae2("materials", "certusQuartzCrystal");
        ItemStack charged = ae2("materials", "certusQuartzCrystalCharged");
        ItemStack fluix = ae2("materials", "fluixCrystal");
        ItemStack seed = ae2("items", "crystalSeed");
        l.add(edge("AE2 充能器", charged, 1, certus));
        l.add(edge("AE2 福鲁伊克斯结晶", fluix, 2, charged,
                GameRegistry.findItemStack("minecraft", "redstone", 1),
                GameRegistry.findItemStack("minecraft", "quartz", 1)));
        if (seed != null) {
            l.add(edge("AE2 晶体生长", ae2("materials", "purifiedCertusQuartzCrystal"), 1, seedAt(seed, 0, 200, 400)));
            l.add(edge("AE2 晶体生长", ae2("materials", "purifiedNetherQuartzCrystal"), 1, seedAt(seed, 600, 800, 1000)));
            l.add(edge("AE2 晶体生长", ae2("materials", "purifiedFluixCrystal"), 1, seedAt(seed, 1200, 1400, 1600)));
        }
        return l;
    }

    /** 一条内置边:任一端物品缺席 → null。输入位可为 ItemStack(=Ing.of)或现成 Ing。 */
    private static Recipe edge(String carrier, ItemStack out, int per, Object... ins) {
        if (out == null) return null;
        List<Recipe.Ing> l = new ArrayList<Recipe.Ing>();
        for (int i = 0; i < ins.length; i++) {
            if (ins[i] == null) return null;
            if (ins[i] instanceof Recipe.Ing) {
                l.add((Recipe.Ing) ins[i]);
            } else {
                l.add(Recipe.Ing.of((ItemStack) ins[i]));
            }
        }
        ItemStack o = out.copy();
        o.stackSize = per;
        return new Recipe(carrier, l, o, false);
    }

    /** 同一种子的若干 damage 变体(= 各生长阶段),每份 1 个。 */
    private static Recipe.Ing seedAt(ItemStack seed, int... metas) {
        List<ItemStack> vs = new ArrayList<ItemStack>();
        for (int i = 0; i < metas.length; i++) vs.add(new ItemStack(seed.getItem(), 1, metas[i]));
        return Recipe.Ing.ofVariants(vs, 1);
    }

    /** AEApi.instance().definitions().<table>().<getter>().maybeStack(1) 反射;定义未启用 / 调用失败 → null。 */
    private static ItemStack ae2(String table, String getter) {
        try {
            Object api = Class.forName("appeng.api.AEApi").getMethod("instance").invoke(null);
            Object defs = api.getClass().getMethod("definitions").invoke(api);
            Object t = defs.getClass().getMethod(table).invoke(defs);
            Object d = t.getClass().getMethod(getter).invoke(t);
            Object opt = d.getClass().getMethod("maybeStack", int.class).invoke(d, Integer.valueOf(1));
            return (ItemStack) opt.getClass().getMethod("orNull").invoke(opt);
        } catch (Throwable e) {
            return null;
        }
    }

    private static boolean present(String cn) {
        try {
            Class.forName(cn);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /** 当前边表的只读快照(测试 / 日志)。 */
    public static synchronized List<Recipe> snapshot() {
        return Collections.unmodifiableList(new ArrayList<Recipe>(EDGES));
    }
}
