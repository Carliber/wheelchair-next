package carliber.recipe;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.FurnaceRecipes;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.ShapedRecipes;
import net.minecraft.item.crafting.ShapelessRecipes;
import net.minecraft.potion.PotionHelper;
import net.minecraftforge.oredict.OreDictionary;
import carliber.value.StorageData;

/**
 * 反合成索引:产物 → 全配方来源(工作台/熔炉/各 mod 机器)。
 *
 * 后端核心,无 GUI 依赖。命令入口 /carliber dismantle;GUI 页(反合成页)后续接这里。
 *
 * 全部 mod 侧走纯反射(主树编译路径不含 TE/EIO/Mek/IC2/Botania/AE2 jar,cofh/ic2/appeng 桩
 * 只有 energy/cell 面)——Class.forName 探针 + try/catch 静默跳过缺席 mod(AGENTS 既定模式)。
 *
 * API 名全部 javap 实证(2026-12-18 首批;2026-12-28 补 TE 4.1.5-248 / EIO 2.9.6 / IC2 2.2.827 / AE2 rv3-beta-690-GTNH /
 * Botania 1.12.5-GTNH,jar 在 compat-libs/——清单见 doc/craft-design.md §八):
 * - vanilla: CraftingManager.getRecipeList();ShapedRecipes.recipeItems(public ItemStack[]);
 *   ShapelessRecipes.recipeItems(public List);FurnaceRecipes.smelting().getSmeltingList()(Map)
 * - IC2 2.2.827: ic2.api.recipe.Recipes 静态字段 macerator/extractor/compressor/centrifuge/
 *   blockcutter/blastfurance[sic]/metalformerExtruding|Cutting|Rolling/oreWashing →
 *   IMachineRecipeManager.getRecipes(): Map<IRecipeInput,RecipeOutput>;
 *   IRecipeInput.getInputs(): List<ItemStack>(变体)+getAmount();RecipeOutput.items: List
 * - Mekanism CE 9.10.37: RecipeHandler$Recipe.values()[].get(): HashMap → MachineRecipe;
 *   recipeInput/recipeOutput 公开字段;ItemStackInput.ingredient/ItemStackOutput.output 公开字段
 * - TE 4.1.5: PulverizerManager.getRecipeList(): RecipePulverizer[];条目 getInput()/getPrimaryOutput()
 * - EnderIO 2.9.6: AlloyRecipeManager.getInstance().getRecipes(): List<IManyToOneRecipe>;
 *   条目 getOutput(): ItemStack + getInputStacks(): List<ItemStack>(IRecipe 接口方法)
 * - Botania 1.12.5-GTNH: BotaniaAPI.manaInfusionRecipes: List;条目 getInput(): Object(ItemStack
 *   或矿辞 String);字段 output 私有 → 反射 setAccessible
 * - AE2 rv3-beta-690: AEApi.instance().registries().inscriber().getRecipes(): Collection;
 *   条目 getInputs(): List<ItemStack> + getOutput(): ItemStack
 * - Thaumcraft 4.2.3.5-SaraFix(javap 2026-12-28): ThaumcraftApi.getCraftingRecipes(): List —— 奥术台/坩埚/注魔
 *   同一张表,按元素类型分流(不进 vanilla CraftingManager);ShapedArcaneRecipe.getInput(): Object[] + getAspects();
 *   ShapelessArcaneRecipe private input(ArrayList);CrucibleRecipe.catalyst(Object,被溶解的输入)+aspects+getRecipeOutput();
 *   InfusionRecipe getRecipeInput()/getComponents(): ItemStack[]/getAspects()/getRecipeOutput(): Object(恰等于基类才收,
 *   动态子类不收);AspectList.aspects: public LinkedHashMap<Aspect,Integer> + Aspect.getTag()
 * - Alfheim-60(Kotlin,Botania 扩展): AlfheimAPI.INSTANCE.getManaInfuserRecipes(): ArrayList;条目 extends RecipePetals
 *   (getInputs()/getOutput())+ getManaUsage(): int
 * - Avaritia-1.13: ExtremeCraftingManager.getInstance().getRecipeList(): List<IRecipe>(ExtremeShapedRecipe/
 *   ExtremeShapelessRecipe 的 public recipeItems;ExtremeShapedOreRecipe private input Object[]);
 *   CompressorManager.getRecipes(): ArrayList<CompressorRecipe>(getOutput()/getCost()/getIngredient(): Object)
 * - AdvancedSolarPanel: advsolar.utils.MTRecipeManager.transformerRecipes: public static List<MTRecipeRecord>
 *   (public inputStack/outputStack/energyPerOperation)
 * - P3b(2026-12-28): 手写边表 CustomEdges(craft.custom + AE2 内置)/ 铁砧修复边 / vanilla 酿造 BFS,全部见各方法注释
 * - ManaMetalMod 7.5.0-2(P4,javap 2026-12-28): 通用机器 utils.TileEntityCore.tiles: ArrayList<blocks.BlockTileEntityBase>
 *   {public TileName, recipe: List<core.RecipeOre>(getImp1/getImp2/getOut/isTwoComponent;ItemStackOre.getItem() 变体已展开)};
 *   合成台 ManaMetalAPI.ManaCraftTableRecipes/MetalCraftTableRecipes: List<core.RecipesOreTable>{items[10]=9 输入+[9] 产物,orenames[]};
 *   宝石炼金 ManaMetalAPI.GemAlchemyRecipe: List<produce.gemcraft.AlchemyRecipe>{imp,gem1..4,out,money};
 *   矿石提纯 TileEntityOrePurification.smeltingList: Map<ItemStack,ItemStack>。
 *   TC 附属(TaintedMagic RecipeRegistry/ThH TileBloodInfuser 等/TT TileEnchanter/ThE ArcaneAssembler/Gadomancy RegisteredRecipes)
 *   实证全部复用 vanilla/TC 表或机制驱动 → 0 新表
 */
public final class ReverseRecipeIndex {

    /** 一条来源:产物可由 inputs(各 1 份)在某机器/配方系合成。 */
    public static final class Source {
        public final String source;
        public final List<ItemStack> inputs;
        /** 物品产物;RES 产物(P5 流体/气体)为 null,看 outputKey */
        public final ItemStack output;
        public final String outputKey;
        public final long outputAmount;
        Source(String source, List<ItemStack> inputs, ItemStack output) {
            this(source, inputs, output, null, 0L);
        }
        Source(String source, List<ItemStack> inputs, ItemStack output, String outputKey, long outputAmount) {
            this.source = source;
            this.inputs = inputs;
            this.output = output;
            this.outputKey = outputKey;
            this.outputAmount = outputAmount;
        }

        /** 产物展示:物品名[xN] 或 N x key。 */
        String outputText() {
            if (output == null) return outputAmount + "x " + outputKey;
            return output.stackSize > 1 ? output.getUnlocalizedName() + "x" + output.stackSize : output.getUnlocalizedName();
        }
    }

    private ReverseRecipeIndex() {}

    /** 全部物品产物边(站视图正向枚举,doc/virtual-machine-design.md §3/§5):各 adapter 以 product=null 全量收表。
     *  资源产物边(fluid:/gas:/aspect:,归 reverseRecipesRes)不在其中——站视图只覆盖物品站;
     *  铁砧修复边依赖单个产物的耐久属性,不参与枚举。缺席 mod 静默跳过(与反向一致)。 */
    public static List<Recipe> allRecipes() {
        List<Recipe> out = new ArrayList<Recipe>();
        vanillaCraft(null, out);
        vanillaFurnace(null, out);
        ic2(null, out);
        mekanism(null, out);
        thermal(null, out);
        enderio(null, out);
        botania(null, out);
        ae2(null, out);
        thaumcraft(null, out);
        alfheim(null, out);
        avaritia(null, out);
        asp(null, out);
        manametal(null, out);
        thermalFluid(null, out);
        ic2Canner(null, out);
        mekanismFluid(null, out);
        CustomEdges.collect(null, out);
        vanillaBrewing(null, out);
        return out;
    }

    /** 产物 → 全部来源,正向视图(craft 用;宽松匹配 item+meta,产物忽略 NBT;同类 mod 缺席静默跳过)。 */
    public static List<Recipe> reverseRecipes(ItemStack product) {
        List<Recipe> out = new ArrayList<Recipe>();
        if (product == null || product.getItem() == null) return out;
        vanillaCraft(product, out);
        vanillaFurnace(product, out);
        ic2(product, out);
        mekanism(product, out);
        thermal(product, out);
        enderio(product, out);
        botania(product, out);
        ae2(product, out);
        thaumcraft(product, out);
        alfheim(product, out);
        avaritia(product, out);
        asp(product, out);
        manametal(product, out);
        thermalFluid(product, out);
        ic2Canner(product, out);
        mekanismFluid(product, out);
        CustomEdges.collect(product, out);
        anvilRepair(product, out);
        vanillaBrewing(product, out);
        return out;
    }

    /** 资源产物(账本 key,如 fluid:iron / gas:hydrogen)→ 全部来源(P5):CustomEdges res 输出 / TE 岩浆埚 / IC2 装罐富集 / Mek 流体·气体输出。 */
    public static List<Recipe> reverseRecipesRes(String resKey) {
        List<Recipe> out = new ArrayList<Recipe>();
        if (resKey == null || resKey.length() == 0) return out;
        CustomEdges.collectRes(resKey, out);
        thermalFluidRes(resKey, out);
        ic2CannerRes(resKey, out);
        mekanismRes(resKey, out);
        return out;
    }

    /** 产物 → 全部来源,dismantle 的纯物品视图(变体折叠为代表;不可逆边 {@code dismantlable=false} 不进)。
     *  序号与 reverseRecipes 不保证一致(craft 列表走 {@link #describeRecipes},以 reverseRecipes 为准)。 */
    public static List<Source> reverse(ItemStack product) {
        List<Recipe> rs = reverseRecipes(product);
        List<Source> out = new ArrayList<Source>(rs.size());
        for (int i = 0; i < rs.size(); i++) {
            if (rs.get(i).dismantlable) out.add(rs.get(i).toSource());
        }
        return out;
    }

    /** craft 列表(craft 命令的 source 序号 = reverseRecipes 序号):每条来源一行,不可逆边标注。 */
    public static String describeRecipes(ItemStack product, List<Recipe> rs) {
        return describeRecipes(product.getUnlocalizedName(), rs);
    }

    /** 同上,产物为资源 key。 */
    public static String describeRecipes(String productName, List<Recipe> rs) {
        StringBuilder sb = new StringBuilder();
        sb.append("reverse ").append(productName).append(": ").append(rs.size()).append(" source(s)");
        for (int i = 0; i < rs.size(); i++) {
            Recipe r = rs.get(i);
            Source s = r.toSource();
            sb.append("\n[").append(i).append("] ").append(s.source);
            if (!r.dismantlable) sb.append(" (craft only)");
            sb.append(": ");
            for (int j = 0; j < s.inputs.size(); j++) {
                if (j > 0) sb.append(" + ");
                ItemStack in = s.inputs.get(j);
                sb.append(in.getUnlocalizedName());
                if (in.stackSize > 1) sb.append("x").append(in.stackSize);
            }
            for (Recipe.Ing ing : r.inputs) { // 资源输入(xp / 魔力 / 要素 / 流体)只在这里出现,toSource 视图不带它们
                if (ing.kind == Recipe.Kind.RES) sb.append(" + ").append(ing.amount).append("x ").append(ing.resKey);
            }
            sb.append(" -> ").append(s.outputText());
        }
        return sb.toString();
    }

    // ---------- 手写边表(P3b):CustomEdges 持表,这里只做产物匹配 ----------

    /** 铁砧修复边(forgeBin ContainerRepair.updateRepairOutput 偏移 360-466 实证,2026-12-28):两件同物品 → 一件满耐久。
     *  同物品合并费用 k += max(1,(max-d2+max*12/100)/100) 级,取 d2=0 下限 = max(1,max/834) 级;级价 17 点/级恒定
     *  (用户拍板「17点」= 0 级基准,2026-12-28;不复用附魔页 XP_PER_LEVEL=10)。只对满耐久产物(damage 0)且可受损物品生成;
     *  输入 = 该物品任意 meta(账本 wildcard 前缀匹配;排除产物自身 = 满耐久那件,带 NBT 的附魔件本就不进 wildcard 候选),不可逆。 */
    private static void anvilRepair(ItemStack product, List<Recipe> out) {
        if (product == null) return; // 正向枚举不生成修复边(需遍历全部可受损物品)
        Item it = product.getItem();
        if (product.getItemDamage() != 0 || !it.isDamageable()) return;
        int max = it.getMaxDamage();
        if (max <= 0) return;
        List<ItemStack> any = new ArrayList<ItemStack>();
        any.add(new ItemStack(it, 1, OreDictionary.WILDCARD_VALUE));
        Recipe.Ing worn = Recipe.Ing.ofVariants(any, 2, Collections.singletonList(StorageData.uidOf(product)));
        if (worn == null) return;
        List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
        ins.add(worn);
        ins.add(Recipe.Ing.res("xp", 17L * Math.max(1L, max / 834)));
        out.add(new Recipe("铁砧修复", ins, product.copy(), false));
    }

    /** vanilla 酿造台(forgeBin TileEntityBrewingStand.func_145936_c 实证,2026-12-28):材料 → 效果串 =
     *  {@code Item.isPotionIngredient / Item.getPotionEffect},药水 damage 经 public static {@code PotionHelper.applyIngredient(int,String)}
     *  纯函数推进 → 运行时从水瓶(potion@0)BFS 枚举全部可达药水,零手写 damage 值;材料 = 注册表里 meta 0 的
     *  isPotionIngredient 物品(vanilla 材料无子类型)。可逆:dismantle 一瓶药水 = 上一级药水 + 材料,与 craft 消耗一致。 */
    private static void vanillaBrewing(ItemStack product, List<Recipe> out) {
        if (product != null && product.getItem() != Items.potionitem) return;
        List<Recipe> edges = brewingEdges();
        for (int i = 0; i < edges.size(); i++) {
            if (matches(edges.get(i).output, product)) out.add(edges.get(i));
        }
    }

    private static final int BREW_CAP = 4096;
    private static List<Recipe> brewing;

    /** 酿造边全表(首次调用构建后缓存;材料表是静态的)。边 = (potion@d + 材料) → potion@applyIngredient(d, effect)。 */
    public static synchronized List<Recipe> brewingEdges() {
        if (brewing != null) return brewing;
        List<ItemStack> mats = new ArrayList<ItemStack>();
        for (Object o : Item.itemRegistry) {
            if (!(o instanceof Item)) continue;
            Item it = (Item) o;
            ItemStack m = new ItemStack(it, 1, 0);
            if (it.isPotionIngredient(m) && it.getPotionEffect(m) != null) mats.add(m);
        }
        List<Recipe> edges = new ArrayList<Recipe>();
        ArrayDeque<Integer> queue = new ArrayDeque<Integer>();
        LinkedHashSet<Integer> seen = new LinkedHashSet<Integer>();
        queue.add(Integer.valueOf(0));
        seen.add(Integer.valueOf(0));
        while (!queue.isEmpty() && seen.size() < BREW_CAP) {
            int d = queue.poll().intValue();
            ItemStack from = new ItemStack(Items.potionitem, 1, d);
            for (int i = 0; i < mats.size(); i++) {
                ItemStack m = mats.get(i);
                int d2 = PotionHelper.applyIngredient(d, m.getItem().getPotionEffect(m));
                if (d2 == d || d2 < 0) continue; // 材料对该药水无效 = 原版不推进
                List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                ins.add(Recipe.Ing.of(from));
                ins.add(Recipe.Ing.of(m));
                edges.add(new Recipe("酿造台", ins, new ItemStack(Items.potionitem, 1, d2)));
                if (seen.add(Integer.valueOf(d2))) queue.add(Integer.valueOf(d2));
            }
        }
        brewing = edges;
        return edges;
    }

    /** 适配器统一入口:Ing.of + null 跳过。 */
    public static void addIng(List<Recipe.Ing> l, ItemStack st) {
        Recipe.Ing ing = Recipe.Ing.of(st);
        if (ing != null) l.add(ing);
    }

    /** 命令输出:一行一来源(源名 + 原料 + 产物)。 */
    public static String describe(ItemStack product, List<Source> sources) {
        StringBuilder sb = new StringBuilder();
        sb.append("reverse ").append(product.getUnlocalizedName()).append(": ").append(sources.size()).append(" source(s)");
        for (int i = 0; i < sources.size(); i++) {
            Source s = sources.get(i);
            sb.append("\n[").append(i).append("] ").append(s.source).append(": ");
            for (int j = 0; j < s.inputs.size(); j++) {
                if (j > 0) sb.append(" + ");
                ItemStack in = s.inputs.get(j);
                sb.append(in.getUnlocalizedName());
                if (in.stackSize > 1) sb.append("x").append(in.stackSize);
            }
            sb.append(" -> ").append(s.outputText());
        }
        return sb.toString();
    }

    /** 产物匹配(宽松:item + meta,忽略 NBT)。{@code b} 为 null = 正向枚举的全匹配(只看 a 有物品)。 */
    static boolean matches(ItemStack a, ItemStack b) {
        if (a == null || a.getItem() == null) return false;
        if (b == null) return true;
        return b.getItem() != null && a.isItemEqual(b);
    }

    // ---------- vanilla 工作台 ----------
    private static void vanillaCraft(ItemStack product, List<Recipe> out) {
        @SuppressWarnings("unchecked")
        List<IRecipe> list = CraftingManager.getInstance().getRecipeList();
        for (int i = 0; i < list.size(); i++) {
            IRecipe r = list.get(i);
            ItemStack res = r.getRecipeOutput();
            if (!matches(res, product)) continue;
            List<Recipe.Ing> inputs = new ArrayList<Recipe.Ing>();
            if (!recipeInputs(r, inputs)) continue;
            if (!inputs.isEmpty()) out.add(new Recipe("工作台", inputs, res.copy()));
        }
    }

    /** 正向枚举用:把一条 vanilla/Forge IRecipe 的输入位解析成 Ing(解析不出返回 false)。
     *  vanillaCraft 与 station/StationIndex 共用同一套解析语义。 */
    public static boolean recipeInputs(IRecipe r, List<Recipe.Ing> inputs) {
        if (r instanceof ShapedRecipes) {
            ItemStack[] items = ((ShapedRecipes) r).recipeItems;
            for (int j = 0; j < items.length; j++) addIng(inputs, items[j]);
        } else if (r instanceof ShapelessRecipes) {
            @SuppressWarnings("unchecked")
            List<ItemStack> items = ((ShapelessRecipes) r).recipeItems;
            for (int j = 0; j < items.size(); j++) addIng(inputs, items.get(j));
        } else if (r.getClass().getName().equals("net.minecraftforge.oredict.ShapedOreRecipe")) {
            return oreRecipeInputs(r, inputs);
        } else if (r.getClass().getName().equals("net.minecraftforge.oredict.ShapelessOreRecipe")) {
            return oreRecipeInputs(r, inputs);
        } else {
            return reflectRecipeItems(r, inputs);
        }
        return !inputs.isEmpty();
    }

    /** ShapedOreRecipe/ShapelessOreRecipe: getInput() Object[] → ItemStack 直收;矿辞 List 取第一变体代表。
     *  (类名字符串匹配而非 instanceof:主树编译路径无 forge-oredict 类之外问题——两类在 forgeBin,直接 import 亦可;
     *  统一用反射避免直接引用导致类加载顺序问题不必要——此处保留反射与 mod 侧同模式。) */
    private static boolean oreRecipeInputs(IRecipe r, List<Recipe.Ing> inputs) {
        try {
            Object arr = invoke(r, "getInput");
            if (!(arr instanceof Object[])) return false;
            Object[] a = (Object[]) arr;
            for (int i = 0; i < a.length; i++) addOreElement(a[i], inputs);
            return !inputs.isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    /** ore 配方的一个元素位:ItemStack 直收;矿辞 List = 候选变体集,任一满足即可,每格 1 个。 */
    private static void addOreElement(Object e, List<Recipe.Ing> inputs) {
        if (e instanceof ItemStack) {
            addIng(inputs, (ItemStack) e);
        } else if (e instanceof List) {
            List<ItemStack> vs = new ArrayList<ItemStack>();
            for (Object o : (List<?>) e) if (o instanceof ItemStack) vs.add((ItemStack) o);
            if (!vs.isEmpty()) inputs.add(Recipe.Ing.ofVariants(vs, 1));
        }
    }

    /** 非标准 IRecipe 兜底:反射找 recipeItems 字段(ItemStack[] 或 List)。 */
    private static boolean reflectRecipeItems(IRecipe r, List<Recipe.Ing> inputs) {
        try {
            Field f = null;
            Class<?> c = r.getClass();
            while (f == null && c != null) {
                try { f = c.getDeclaredField("recipeItems"); } catch (NoSuchFieldException e) { c = c.getSuperclass(); }
            }
            if (f == null) return false;
            f.setAccessible(true);
            Object val = f.get(r);
            if (val instanceof ItemStack[]) {
                ItemStack[] arr = (ItemStack[]) val;
                for (int i = 0; i < arr.length; i++) addIng(inputs, arr[i]);
            } else if (val instanceof List) {
                List<?> l = (List<?>) val;
                for (int i = 0; i < l.size(); i++) {
                    if (l.get(i) instanceof ItemStack) addIng(inputs, (ItemStack) l.get(i));
                }
            }
            return !inputs.isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------- vanilla 熔炉 ----------
    private static void vanillaFurnace(ItemStack product, List<Recipe> out) {
        Map<?, ?> smelting = FurnaceRecipes.smelting().getSmeltingList();
        for (Map.Entry<?, ?> e : smelting.entrySet()) {
            Object key = e.getKey();
            if (!(key instanceof ItemStack)) continue;
            ItemStack in = (ItemStack) key;
            Object val = e.getValue();
            if (!(val instanceof ItemStack)) continue;
            ItemStack res = (ItemStack) val;
            if (!matches(res, product)) continue;
            List<Recipe.Ing> inputs = new ArrayList<Recipe.Ing>();
            addIng(inputs, in);
            out.add(new Recipe("熔炉", inputs, res.copy()));
        }
    }

    // ---------- IC2:12 类标准电机(打粉/提取/压缩/离心/切割/烧结/成型×3/洗矿/回收/物质增幅器;装罐×2 含流体不收) ----------
    private static void ic2(ItemStack product, List<Recipe> out) {
        Class<?> recipes;
        try {
            recipes = Class.forName("ic2.api.recipe.Recipes");
        } catch (Throwable t) {
            return; // IC2 缺席
        }
        String[] managers = { "macerator", "extractor", "compressor", "centrifuge", "blockcutter",
                "blastfurance", "metalformerExtruding", "metalformerCutting", "metalformerRolling", "oreWashing",
                "recycler", "matterAmplifier" };
        String[] names = { "IC2 打粉机", "IC2 提取机", "IC2 压缩机", "IC2 离心机", "IC2 切割机",
                "IC2 烧结炉", "IC2 成型(挤压)", "IC2 成型(剪切)", "IC2 成型(轧制)", "IC2 洗矿机",
                "IC2 回收机", "IC2 物质增幅器" };
        for (int m = 0; m < managers.length; m++) {
            try {
                Field f = recipes.getField(managers[m]);
                Object mgr = f.get(null);
                Method getRecipes = mgr.getClass().getMethod("getRecipes");
                Map<?, ?> map = (Map<?, ?>) getRecipes.invoke(mgr);
                if (map == null) continue;
                for (Map.Entry<?, ?> e : map.entrySet()) {
                    Object input = e.getKey();
                    Object output = e.getValue();
                    // output: RecipeOutput.items (List<ItemStack>)
                    List<?> items = (List<?>) fieldOf(output, "items");
                    if (items == null) continue;
                    ItemStack hit = null;
                    for (int i = 0; i < items.size(); i++) {
                        if (items.get(i) instanceof ItemStack && matches((ItemStack) items.get(i), product)) {
                            hit = (ItemStack) items.get(i);
                            break;
                        }
                    }
                    if (hit == null) continue;
                    // input: IRecipeInput.getInputs() = 候选变体集(任一满足),getAmount() = 每份个数
                    List<?> variants = (List<?>) invoke(input, "getInputs");
                    Integer amount = (Integer) invoke(input, "getAmount");
                    if (variants == null || variants.isEmpty() || amount == null) continue;
                    List<ItemStack> vs = new ArrayList<ItemStack>();
                    for (int v = 0; v < variants.size(); v++) {
                        if (variants.get(v) instanceof ItemStack) vs.add((ItemStack) variants.get(v));
                    }
                    Recipe.Ing ing = Recipe.Ing.ofVariants(vs, amount.intValue());
                    if (ing == null) continue;
                    List<Recipe.Ing> inputs = new ArrayList<Recipe.Ing>();
                    inputs.add(ing);
                    out.add(new Recipe(names[m], inputs, hit.copy()));
                }
            } catch (Throwable t) {
                // 该 manager 反射失败(版本移位等):跳过该机器,不打断其余
            }
        }
    }

    // ---------- Mekanism:19 机器枚举(仅纯 ItemStack in/out,气体/流体/化学系跳过) ----------
    private static void mekanism(ItemStack product, List<Recipe> out) {
        Class<?> recipeEnum;
        try {
            recipeEnum = Class.forName("mekanism.common.recipe.RecipeHandler$Recipe");
        } catch (Throwable t) {
            return;
        }
        try {
            Object[] constants = (Object[]) recipeEnum.getMethod("values").invoke(null);
            for (int c = 0; c < constants.length; c++) {
                Object en = constants[c];
                try {
                    String name = String.valueOf(invoke(en, "getRecipeName"));
                    HashMapRaw map = readMap(invoke(en, "get"));
                    if (map == null) continue;
                    Collection<?> values = map.values();
                    for (Object machine : values) {
                        try {
                            Object in = fieldOf(machine, "recipeInput");
                            Object res = fieldOf(machine, "recipeOutput");
                            if (in == null || res == null) continue;
                            Object inStack = fieldOf(in, "ingredient");
                            Object outStack = fieldOf(res, "output");
                            if (!(inStack instanceof ItemStack) || !(outStack instanceof ItemStack)) continue;
                            if (!matches((ItemStack) outStack, product)) continue;
                            List<Recipe.Ing> inputs = new ArrayList<Recipe.Ing>();
                            addIng(inputs, (ItemStack) inStack);
                            if (inputs.isEmpty()) continue;
                            out.add(new Recipe("Mek " + name, inputs, ((ItemStack) outStack).copy()));
                        } catch (Throwable t2) {
                            // 非纯物品条目(气体/化学对):跳过
                        }
                    }
                } catch (Throwable t1) {
                    // 该枚举项读取失败:跳过
                }
            }
        } catch (Throwable t) {
        }
    }

    /** Map 读取辅助(避免泛型擦除直转)。 */
    @SuppressWarnings("rawtypes")
    private static HashMapRaw readMap(Object o) {
        if (!(o instanceof Map)) return null;
        return new HashMapRaw((Map) o);
    }
    @SuppressWarnings("rawtypes")
    private static final class HashMapRaw {
        private final Map map;
        HashMapRaw(Map map) { this.map = map; }
        Collection<?> values() { return map.values(); }
    }

    // ---------- ThermalExpansion:6 个纯物品 Manager(4.1.5-248,均 static RecipeXxx[] getRecipeList();
    //           岩浆埚埚/挤压/沉淀/灌注 4 表含 FluidStack 出入,归 P5) ----------
    private static void thermal(ItemStack product, List<Recipe> out) {
        String[][] mgrs = {
                { "PulverizerManager", "TE 磨矿机" }, { "SawmillManager", "TE 锯木机" }, { "FurnaceManager", "TE 红石炉" },
                { "ChargerManager", "TE 充电器" }, { "SmelterManager", "TE 感应炉" }, { "InsolatorManager", "TE 辐照器" } };
        for (String[] m : mgrs) {
            try {
                Class<?> mgr = Class.forName("cofh.thermalexpansion.util.crafting." + m[0]);
                Object[] list = (Object[]) mgr.getMethod("getRecipeList").invoke(null);
                if (list == null) continue;
                for (int i = 0; i < list.length; i++) {
                    Object r = list[i];
                    ItemStack res = (ItemStack) invoke(r, "getPrimaryOutput"); // 磨矿/锯木机
                    if (res == null) res = (ItemStack) invoke(r, "getOutput"); // 红石炉/充电器/感应炉/辐照器
                    if (!matches(res, product)) continue;
                    List<Recipe.Ing> inputs = new ArrayList<Recipe.Ing>();
                    ItemStack in = (ItemStack) invoke(r, "getInput"); // 单输入
                    if (in != null) {
                        addIng(inputs, in);
                    } else { // 感应炉/辐照器双输入
                        addIng(inputs, (ItemStack) invoke(r, "getPrimaryInput"));
                        addIng(inputs, (ItemStack) invoke(r, "getSecondaryInput"));
                    }
                    if (!inputs.isEmpty()) out.add(new Recipe(m[1], inputs, res.copy()));
                }
            } catch (Throwable t) {
                // 该 Manager 反射失败:跳过,不打断其余
            }
        }
    }

    // ---------- EnderIO:ManyToOne 家族(合金炉/切片拼接) + IRecipe 表(SAG/VAT;带流体输入的条目归 P5;
    //           灵魂绑定/附魔器/暗钢升级产物动态 NBT 不收) ----------
    private static void enderio(ItemStack product, List<Recipe> out) {
        enderioManyToOne("crazypants.enderio.machine.alloy.AlloyRecipeManager", "EIO 合金炉", product, out);
        enderioManyToOne("crazypants.enderio.machine.slicensplice.SliceAndSpliceRecipeManager", "EIO 切片拼接", product, out);
        enderioIRecipe("crazypants.enderio.machine.crusher.CrusherRecipeManager", "EIO SAG 磨机", product, out);
        enderioIRecipe("crazypants.enderio.machine.vat.VatRecipeManager", "EIO VAT", product, out);
    }

    /** ManyToOneRecipeManager 家族:条目 getOutput() + getInputStacks(): List<ItemStack>。 */
    private static void enderioManyToOne(String cn, String name, ItemStack product, List<Recipe> out) {
        try {
            Class<?> mgr = Class.forName(cn);
            Object inst = mgr.getMethod("getInstance").invoke(null);
            List<?> recipes = (List<?>) mgr.getMethod("getRecipes").invoke(inst);
            if (recipes == null) return;
            for (int i = 0; i < recipes.size(); i++) {
                Object r = recipes.get(i);
                ItemStack res = (ItemStack) invoke(r, "getOutput");
                if (!matches(res, product)) continue;
                List<Recipe.Ing> inputs = ingFromStacks((List<?>) invoke(r, "getInputStacks"));
                if (!inputs.isEmpty()) out.add(new Recipe(name, inputs, res.copy()));
            }
        } catch (Throwable t) {
        }
    }

    /** EIO IRecipe 表(SAG/VAT):主产 getOutputs()[0].getOutput();有流体输入的条目跳过。 */
    private static void enderioIRecipe(String cn, String name, ItemStack product, List<Recipe> out) {
        try {
            Class<?> mgr = Class.forName(cn);
            Object inst = mgr.getMethod("getInstance").invoke(null);
            List<?> recipes = (List<?>) mgr.getMethod("getRecipes").invoke(inst);
            if (recipes == null) return;
            for (int i = 0; i < recipes.size(); i++) {
                Object r = recipes.get(i);
                List<?> fluids = (List<?>) invoke(r, "getInputFluidStacks");
                if (fluids != null && !fluids.isEmpty()) continue;
                Object[] outs = (Object[]) invoke(r, "getOutputs");
                ItemStack res = outs == null || outs.length == 0 ? null : (ItemStack) invoke(outs[0], "getOutput");
                if (!matches(res, product)) continue;
                List<Recipe.Ing> inputs = ingFromStacks((List<?>) invoke(r, "getInputStacks"));
                if (!inputs.isEmpty()) out.add(new Recipe(name, inputs, res.copy()));
            }
        } catch (Throwable t) {
        }
    }

    /** List<ItemStack> → 输入位(非 ItemStack 元素忽略)。 */
    private static List<Recipe.Ing> ingFromStacks(List<?> stacks) {
        List<Recipe.Ing> inputs = new ArrayList<Recipe.Ing>();
        if (stacks == null) return inputs;
        for (int j = 0; j < stacks.size(); j++) {
            if (stacks.get(j) instanceof ItemStack) addIng(inputs, (ItemStack) stacks.get(j));
        }
        return inputs;
    }

    // ---------- Botania:魔力池/花药台/符文祭坛/精灵交易/纯雏菊(1.12.5-GTNH,BotaniaAPI public static List;
    //           酿造 getBrew() 动态 NBT 不收) ----------
    private static void botania(ItemStack product, List<Recipe> out) {
        String[][] tables = {
                { "manaInfusionRecipes", "Botania 魔力池" }, { "petalRecipes", "Botania 花药台" },
                { "runeAltarRecipes", "Botania 符文祭坛" }, { "elvenTradeRecipes", "Botania 精灵交易" },
                { "pureDaisyRecipes", "Botania 纯雏菊" } };
        try {
            Class<?> api = Class.forName("vazkii.botania.api.BotaniaAPI");
            for (String[] t : tables) {
                try {
                    Field f = api.getField(t[0]);
                    List<?> recipes = (List<?>) f.get(null);
                    if (recipes == null) continue;
                    for (int i = 0; i < recipes.size(); i++) {
                        Object r = recipes.get(i);
                        ItemStack res = botaniaOutput(r, t[0]);
                        if (!matches(res, product)) continue;
                        List<Recipe.Ing> inputs = new ArrayList<Recipe.Ing>();
                        // 魔力:符文祭坛 getManaUsage() / 魔力池 getManaToConsume() → 扣资源账本 mana
                        Integer mana = (Integer) invoke(r, t[0].equals("runeAltarRecipes") ? "getManaUsage"
                                : t[0].equals("manaInfusionRecipes") ? "getManaToConsume" : "none");
                        if (mana != null && mana.intValue() > 0) inputs.add(Recipe.Ing.mana(mana.intValue()));
                        Object many = invoke(r, "getInputs"); // 花药台/符文祭坛/精灵交易: List<Object>
                        if (many instanceof List) botaniaIng((List<?>) many, inputs);
                        else botaniaIng(Collections.singletonList(invoke(r, "getInput")), inputs); // 魔力池/纯雏菊: 单 Object
                        if (!inputs.isEmpty()) out.add(new Recipe(t[1], inputs, res.copy()));
                    }
                } catch (Throwable t2) {
                    // 该表读取失败:跳过
                }
            }
        } catch (Throwable t) {
        }
    }

    /** Botania 产物:纯雏菊 getOutput(): Block + getOutputMeta();其余 getOutput(): ItemStack。 */
    private static ItemStack botaniaOutput(Object r, String table) throws Exception {
        if (table.equals("pureDaisyRecipes")) {
            Object blk = invoke(r, "getOutput");
            if (!(blk instanceof Block)) return null;
            Integer meta = (Integer) invoke(r, "getOutputMeta");
            return new ItemStack((Block) blk, 1, meta == null ? 0 : meta.intValue());
        }
        return (ItemStack) invoke(r, "getOutput");
    }

    /** Botania 输入元素:ItemStack 直收;矿辞 String 展开为全部注册变体(任一满足)。 */
    private static void botaniaIng(List<?> objs, List<Recipe.Ing> inputs) {
        if (objs == null) return;
        for (Object o : objs) {
            if (o instanceof ItemStack) {
                addIng(inputs, (ItemStack) o);
            } else if (o instanceof String) {
                List<?> ores = OreDictionary.getOres((String) o);
                List<ItemStack> vs = new ArrayList<ItemStack>();
                for (Object v : ores) if (v instanceof ItemStack) vs.add((ItemStack) v);
                Recipe.Ing ing = Recipe.Ing.ofVariants(vs, 1);
                if (ing != null) inputs.add(ing);
            }
        }
    }

    // ---------- AE2:压印器 ----------
    private static void ae2(ItemStack product, List<Recipe> out) {
        try {
            Class<?> aeapi = Class.forName("appeng.api.AEApi");
            Object api = aeapi.getMethod("instance").invoke(null);
            Object registries = invoke(api, "registries");
            // 压印器 IInscriberRecipe:getInputs() 中间 5 格(消耗);顶/底模具(getTopOptional/getBottomOptional)
            // 不消耗 → CATALYST 输入(参与不扣料)
            Object inscriber = invoke(registries, "inscriber");
            Collection<?> recipes = (Collection<?>) invoke(inscriber, "getRecipes");
            if (recipes != null) {
                for (Object r : recipes) {
                    List<?> inputs = (List<?>) invoke(r, "getInputs");
                    ItemStack res = (ItemStack) invoke(r, "getOutput");
                    if (!matches(res, product)) continue;
                    if (inputs == null) continue;
                    List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                    for (int j = 0; j < inputs.size(); j++) {
                        if (inputs.get(j) instanceof ItemStack) addIng(ins, (ItemStack) inputs.get(j));
                    }
                    addInscriberMold(ins, r, "getTopOptional");
                    addInscriberMold(ins, r, "getBottomOptional");
                    if (!ins.isEmpty()) out.add(new Recipe("AE2 压印器", ins, res.copy()));
                }
            }
            // 磨具 IGrinderEntry:getInput/getOutput(2 可选副产不给)
            Object grinder = invoke(registries, "grinder");
            Collection<?> grecipes = (Collection<?>) invoke(grinder, "getRecipes");
            if (grecipes != null) {
                for (Object r : grecipes) {
                    ItemStack res = (ItemStack) invoke(r, "getOutput");
                    if (!matches(res, product)) continue;
                    List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                    addIng(ins, (ItemStack) invoke(r, "getInput"));
                    if (!ins.isEmpty()) out.add(new Recipe("AE2 磨具", ins, res.copy()));
                }
            }
        } catch (Throwable t) {
        }
    }

    /** 压印器模具:getTopOptional()/getBottomOptional() 返回 Guava Optional<ItemStack>(javap IInscriberRecipe 实证),
     *  不消耗 → 作为 CATALYST 输入(只要求有 1 个,不扣料)。读不到模具不阻断主体配方。 */
    private static void addInscriberMold(List<Recipe.Ing> ins, Object r, String getter) {
        try {
            Object opt = invoke(r, getter);
            if (opt == null || !Boolean.TRUE.equals(invoke(opt, "isPresent"))) return;
            Object st = invoke(opt, "get");
            if (!(st instanceof ItemStack)) return;
            Recipe.Ing c = Recipe.Ing.catalyst((ItemStack) st);
            if (c != null) ins.add(c);
        } catch (Throwable t) {
            // 模具读取失败:跳过该模具,不阻断主体配方
        }
    }

    // ---------- Thaumcraft 4:奥术台/坩埚/注魔祭坛 —— 同一张表 ThaumcraftApi.getCraftingRecipes() 按元素类型分流
    //           (4.2.3.5-SaraFix javap 2026-12-28;不进 vanilla CraftingManager;神秘酿造台复用坩埚表;
    //           InfusionEnchantmentRecipe 动态附魔 / InfusionRunicAugmentRecipe 护符强化等 InfusionRecipe 子类产物 NBT 动态,不收) ----------
    private static void thaumcraft(ItemStack product, List<Recipe> out) {
        try {
            List<?> all = (List<?>) Class.forName("thaumcraft.api.ThaumcraftApi")
                    .getMethod("getCraftingRecipes").invoke(null);
            if (all == null) return;
            for (int i = 0; i < all.size(); i++) {
                try {
                    thaumcraftOne(all.get(i), product, out);
                } catch (Throwable t2) {
                    // 单条读取失败(版本移位等):跳过
                }
            }
        } catch (Throwable t) {
            // Thaumcraft 缺席
        }
    }

    private static void thaumcraftOne(Object r, ItemStack product, List<Recipe> out) throws Exception {
        String cn = r.getClass().getName();
        boolean shaped = cn.equals("thaumcraft.api.crafting.ShapedArcaneRecipe");
        boolean shapeless = cn.equals("thaumcraft.api.crafting.ShapelessArcaneRecipe");
        boolean crucible = cn.equals("thaumcraft.api.crafting.CrucibleRecipe");
        boolean infusion = cn.equals("thaumcraft.api.crafting.InfusionRecipe"); // 恰等于基类:排除动态子类
        if (!shaped && !shapeless && !crucible && !infusion) return;
        Object resObj = invoke(r, "getRecipeOutput");
        if (!(resObj instanceof ItemStack) || !matches((ItemStack) resObj, product)) return;
        List<Recipe.Ing> inputs = new ArrayList<Recipe.Ing>();
        if (shaped) {
            Object[] in = (Object[]) invoke(r, "getInput");
            if (in != null) for (int i = 0; i < in.length; i++) addOreElement(in[i], inputs);
        } else if (shapeless) {
            Object in = fieldOf(r, "input"); // private ArrayList
            if (in instanceof List) for (Object e : (List<?>) in) addOreElement(e, inputs);
        } else if (crucible) {
            // catalyst = 被溶解的输入(消耗 1):ItemStack / 矿辞 String / 候选 List
            Object cat = fieldOf(r, "catalyst");
            if (cat instanceof ItemStack) addIng(inputs, (ItemStack) cat);
            else if (cat instanceof String) addOreElement(OreDictionary.getOres((String) cat), inputs);
            else addOreElement(cat, inputs);
        } else {
            addIng(inputs, (ItemStack) invoke(r, "getRecipeInput")); // 中心物品 → 产物
            Object[] comps = (Object[]) invoke(r, "getComponents"); // 全消耗(matches 字节码无“不消耗”特判)
            if (comps != null) for (int i = 0; i < comps.length; i++) if (comps[i] instanceof ItemStack) addIng(inputs, (ItemStack) comps[i]);
        }
        addAspects(r, inputs); // 奥术 vis / 坩埚要素 / 注魔要素 → aspect:<tag>
        if (!inputs.isEmpty()) {
            out.add(new Recipe(crucible ? "TC 坩埚" : infusion ? "TC 注魔祭坛" : "TC 奥术台", inputs,
                    ((ItemStack) resObj).copy()));
        }
    }

    /** TC 要素维度:IArcaneRecipe/InfusionRecipe.getAspects(),CrucibleRecipe 走 public 字段 aspects;均为 AspectList
     *  (public LinkedHashMap<Aspect,Integer>)→ 每种要素一个 RES 输入 "aspect:<tag>" × amount。复合要素按配方原样记,不拆基要素。 */
    private static void addAspects(Object r, List<Recipe.Ing> inputs) throws Exception {
        Object al = invoke(r, "getAspects");
        if (al == null) al = fieldOf(r, "aspects");
        Object map = fieldOf(al, "aspects");
        if (!(map instanceof Map)) return;
        for (Map.Entry<?, ?> e : ((Map<?, ?>) map).entrySet()) {
            Object tag = e.getKey() == null ? null : invoke(e.getKey(), "getTag");
            if (tag instanceof String && e.getValue() instanceof Integer && ((Integer) e.getValue()).intValue() > 0) {
                inputs.add(Recipe.Ing.res(Recipe.RES_ASPECT + tag, ((Integer) e.getValue()).intValue()));
            }
        }
    }

    // ---------- Alfheim(Kotlin,Botania 扩展):魔力灌注器 AlfheimAPI.INSTANCE.getManaInfuserRecipes();
    //           条目 extends RecipePetals(getInputs(): List<Object>)+ getManaUsage(): int。精灵钢砧=纯修复无表(P3b);
    //           贸易传送门复用 Botania elvenTradeRecipes(已建);世界树产物=方块实体结构不收 ----------
    private static void alfheim(ItemStack product, List<Recipe> out) {
        try {
            Object inst = Class.forName("alfheim.api.AlfheimAPI").getField("INSTANCE").get(null);
            List<?> recipes = (List<?>) invoke(inst, "getManaInfuserRecipes");
            if (recipes == null) return;
            for (int i = 0; i < recipes.size(); i++) {
                Object r = recipes.get(i);
                ItemStack res = (ItemStack) invoke(r, "getOutput");
                if (!matches(res, product)) continue;
                List<Recipe.Ing> inputs = new ArrayList<Recipe.Ing>();
                Integer mana = (Integer) invoke(r, "getManaUsage");
                if (mana != null && mana.intValue() > 0) inputs.add(Recipe.Ing.mana(mana.intValue()));
                Object many = invoke(r, "getInputs");
                if (many instanceof List) botaniaIng((List<?>) many, inputs);
                if (!inputs.isEmpty()) out.add(new Recipe("Alfheim 魔力灌注器", inputs, res.copy()));
            }
        } catch (Throwable t) {
            // Alfheim 缺席
        }
    }

    // ---------- Avaritia:极端工作台 9×9 ExtremeCraftingManager.getInstance().getRecipeList(): List<IRecipe>
    //           (独立于 vanilla CraftingManager)+ 中子压缩机 CompressorManager.getRecipes()(中子收集器=纯时间归设施) ----------
    private static void avaritia(ItemStack product, List<Recipe> out) {
        try {
            Object mgr = Class.forName("fox.spiteful.avaritia.crafting.ExtremeCraftingManager")
                    .getMethod("getInstance").invoke(null);
            List<?> recipes = (List<?>) invoke(mgr, "getRecipeList");
            if (recipes != null) {
                for (int i = 0; i < recipes.size(); i++) {
                    Object r = recipes.get(i);
                    if (!(r instanceof IRecipe)) continue;
                    IRecipe ir = (IRecipe) r;
                    ItemStack res = ir.getRecipeOutput();
                    if (!matches(res, product)) continue;
                    List<Recipe.Ing> inputs = new ArrayList<Recipe.Ing>();
                    if (r.getClass().getName().equals("fox.spiteful.avaritia.crafting.ExtremeShapedOreRecipe")) {
                        Object arr = fieldOf(r, "input"); // private Object[]:ItemStack 或矿辞 List
                        if (!(arr instanceof Object[])) continue;
                        for (Object e : (Object[]) arr) addOreElement(e, inputs);
                    } else if (!reflectRecipeItems(ir, inputs) && !oreRecipeInputs(ir, inputs)) {
                        continue; // Shaped/Shapeless 的 public recipeItems;addShapelessOreRecipe 落的是 vanilla ShapelessOreRecipe
                    }
                    if (!inputs.isEmpty()) out.add(new Recipe("Avaritia 极端工作台", inputs, res.copy()));
                }
            }
        } catch (Throwable t) {
            // Avaritia 缺席
        }
        try {
            List<?> recipes = (List<?>) Class.forName("fox.spiteful.avaritia.crafting.CompressorManager")
                    .getMethod("getRecipes").invoke(null);
            if (recipes == null) return;
            for (int i = 0; i < recipes.size(); i++) {
                Object r = recipes.get(i);
                ItemStack res = (ItemStack) invoke(r, "getOutput");
                if (!matches(res, product)) continue;
                Integer cost = (Integer) invoke(r, "getCost"); // 每份输入个数
                Object ing = invoke(r, "getIngredient"); // ItemStack 或矿辞 String
                if (cost == null || cost.intValue() <= 0) continue;
                List<ItemStack> vs = new ArrayList<ItemStack>();
                if (ing instanceof ItemStack) {
                    vs.add((ItemStack) ing);
                } else if (ing instanceof String) {
                    for (Object o : OreDictionary.getOres((String) ing)) if (o instanceof ItemStack) vs.add((ItemStack) o);
                }
                Recipe.Ing input = Recipe.Ing.ofVariants(vs, cost.intValue());
                if (input == null) continue;
                List<Recipe.Ing> inputs = new ArrayList<Recipe.Ing>();
                inputs.add(input);
                out.add(new Recipe("Avaritia 中子压缩机", inputs, res.copy()));
            }
        } catch (Throwable t) {
            // 压缩机表读取失败
        }
    }

    // ---------- Advanced Solar Panels:分子重组仪 advsolar.utils.MTRecipeManager.transformerRecipes
    //           (public static List<MTRecipeRecord>;public inputStack/outputStack/energyPerOperation) ----------
    private static void asp(ItemStack product, List<Recipe> out) {
        try {
            List<?> recipes = (List<?>) Class.forName("advsolar.utils.MTRecipeManager")
                    .getField("transformerRecipes").get(null);
            if (recipes == null) return;
            for (int i = 0; i < recipes.size(); i++) {
                Object r = recipes.get(i);
                ItemStack in = (ItemStack) fieldOf(r, "inputStack");
                ItemStack res = (ItemStack) fieldOf(r, "outputStack");
                if (in == null || in.getItem() == null || !matches(res, product)) continue; // 矿辞条目 inputStack 无 item
                List<Recipe.Ing> inputs = new ArrayList<Recipe.Ing>();
                addIng(inputs, in);
                if (!inputs.isEmpty()) out.add(new Recipe("ASP 分子重组仪", inputs, res.copy()));
            }
        } catch (Throwable t) {
            // ASP 缺席
        }
    }

    // ---------- P5 流体/气体维度(javap TE 4.1.5-248 / IC2 2.2.827 / Mek CE 9.10.37,2026-12-28) ----------
    /** FluidStack → {"fluid:<Fluid.getName()>", amount}(反射:getFluid().getName() + 字段 amount);拿不到 → null。 */
    private static Object[] fluidIng(Object fs) throws Exception {
        Object fluid = invoke(fs, "getFluid");
        String name = fluid == null ? null : (String) invoke(fluid, "getName");
        Object amt = fieldOf(fs, "amount");
        if (name == null || !(amt instanceof Integer)) return null;
        return new Object[]{ "fluid:" + name, Long.valueOf(((Integer) amt).intValue()) };
    }

    /** GasStack → {"gas:<Gas.getName()>", amount}。 */
    private static Object[] gasIng(Object gs) throws Exception {
        Object gas = invoke(gs, "getGas");
        String name = gas == null ? null : (String) invoke(gas, "getName");
        Object amt = fieldOf(gs, "amount");
        if (name == null || !(amt instanceof Integer)) return null;
        return new Object[]{ "gas:" + name, Long.valueOf(((Integer) amt).intValue()) };
    }

    /** TE 产物为物品的流体表:TransposerManager fill(input+fluid→output)/extraction(input→output,流体为副产物不入账)、
     *  PrecipitatorManager(任一流体→outputs[0],多产物跳过,每流体一条)、ExtruderManager(hot+cold→outputs[0])。 */
    private static void thermalFluid(ItemStack product, List<Recipe> out) {
        try {
            Class<?> mgr = Class.forName("cofh.thermalexpansion.util.crafting.TransposerManager");
            String[] lists = { "getFillRecipeList", "getExtractionRecipeList" };
            String[] names = { "TE 流体灌注机(填充)", "TE 流体灌注机(抽取)" };
            for (int k = 0; k < 2; k++) {
                Object[] list = (Object[]) mgr.getMethod(lists[k]).invoke(null);
                if (list == null) continue;
                for (int i = 0; i < list.length; i++) {
                    try {
                        Object r = list[i];
                        ItemStack res = (ItemStack) invoke(r, "getOutput");
                        if (!matches(res, product)) continue;
                        List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                        addIng(ins, (ItemStack) invoke(r, "getInput"));
                        if (k == 0) {
                            Object[] fl = fluidIng(invoke(r, "getFluid"));
                            if (fl == null) continue;
                            ins.add(Recipe.Ing.res((String) fl[0], ((Long) fl[1]).longValue()));
                        }
                        if (!ins.isEmpty()) out.add(new Recipe(names[k], ins, res.copy()));
                    } catch (Throwable t) { /* 单条跳过 */ }
                }
            }
            Object[] pr = (Object[]) Class.forName("cofh.thermalexpansion.util.crafting.PrecipitatorManager")
                    .getMethod("getRecipeList").invoke(null);
            for (int i = 0; pr != null && i < pr.length; i++) {
                try {
                    Object r = pr[i];
                    Object[] outs = (Object[]) invoke(r, "getOutputs");
                    if (outs == null || outs.length != 1 || !matches((ItemStack) outs[0], product)) continue;
                    Object[] fluids = (Object[]) invoke(r, "getInputs");
                    for (int j = 0; fluids != null && j < fluids.length; j++) {
                        Object[] fl = fluidIng(fluids[j]);
                        if (fl == null) continue;
                        List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                        ins.add(Recipe.Ing.res((String) fl[0], ((Long) fl[1]).longValue()));
                        out.add(new Recipe("TE 流体沉淀器", ins, ((ItemStack) outs[0]).copy()));
                    }
                } catch (Throwable t) { /* 单条跳过 */ }
            }
            Object[] ex = (Object[]) Class.forName("cofh.thermalexpansion.util.crafting.ExtruderManager")
                    .getMethod("getRecipeList").invoke(null);
            for (int i = 0; ex != null && i < ex.length; i++) {
                try {
                    Object r = ex[i];
                    Object[] outs = (Object[]) invoke(r, "getOutputs");
                    if (outs == null || outs.length != 1 || !matches((ItemStack) outs[0], product)) continue;
                    Object[] hot = fluidIng(invoke(r, "getHotInput"));
                    Object[] cold = fluidIng(invoke(r, "getColdInput"));
                    if (hot == null || cold == null) continue;
                    List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                    ins.add(Recipe.Ing.res((String) hot[0], ((Long) hot[1]).longValue()));
                    ins.add(Recipe.Ing.res((String) cold[0], ((Long) cold[1]).longValue()));
                    out.add(new Recipe("TE 流体挤出机", ins, ((ItemStack) outs[0]).copy()));
                } catch (Throwable t) { /* 单条跳过 */ }
            }
        } catch (Throwable t) {
            // TE 缺席
        }
    }

    /** TE 岩浆埚 CrucibleManager.getRecipeList(): RecipeCrucible.getInput() → getOutput(): FluidStack(RES 产物)。 */
    private static void thermalFluidRes(String resKey, List<Recipe> out) {
        try {
            Object[] list = (Object[]) Class.forName("cofh.thermalexpansion.util.crafting.CrucibleManager")
                    .getMethod("getRecipeList").invoke(null);
            for (int i = 0; list != null && i < list.length; i++) {
                try {
                    Object r = list[i];
                    Object[] fl = fluidIng(invoke(r, "getOutput"));
                    if (fl == null || !resKey.equals(fl[0])) continue;
                    List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                    addIng(ins, (ItemStack) invoke(r, "getInput"));
                    if (!ins.isEmpty()) out.add(new Recipe("TE 岩浆埚", ins, resKey, ((Long) fl[1]).longValue()));
                } catch (Throwable t) { /* 单条跳过 */ }
            }
        } catch (Throwable t) {
            // TE 缺席
        }
    }

    /** IC2 装瓶 Recipes.cannerBottle.getRecipes(): Map<Input{container:IRecipeInput, fill:IRecipeInput}, RecipeOutput.items>。 */
    private static void ic2Canner(ItemStack product, List<Recipe> out) {
        try {
            Object mgr = Class.forName("ic2.api.recipe.Recipes").getField("cannerBottle").get(null);
            Map<?, ?> map = (Map<?, ?>) mgr.getClass().getMethod("getRecipes").invoke(mgr);
            if (map == null) return;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                try {
                    List<?> items = (List<?>) fieldOf(e.getValue(), "items");
                    if (items == null) continue;
                    ItemStack hit = null;
                    for (int i = 0; i < items.size(); i++) {
                        if (items.get(i) instanceof ItemStack && matches((ItemStack) items.get(i), product)) { hit = (ItemStack) items.get(i); break; }
                    }
                    if (hit == null) continue;
                    List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                    ic2Input(ins, fieldOf(e.getKey(), "container"));
                    ic2Input(ins, fieldOf(e.getKey(), "fill"));
                    if (ins.size() == 2) out.add(new Recipe("IC2 装罐机(装瓶)", ins, hit.copy()));
                } catch (Throwable t) { /* 单条跳过 */ }
            }
        } catch (Throwable t) {
            // IC2 缺席
        }
    }

    /** IC2 富集 Recipes.cannerEnrich.getRecipes(): Map<Input{fluid:FluidStack, additive:IRecipeInput}, FluidStack>(RES 产物)。 */
    private static void ic2CannerRes(String resKey, List<Recipe> out) {
        try {
            Object mgr = Class.forName("ic2.api.recipe.Recipes").getField("cannerEnrich").get(null);
            Map<?, ?> map = (Map<?, ?>) mgr.getClass().getMethod("getRecipes").invoke(mgr);
            if (map == null) return;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                try {
                    Object[] res = fluidIng(e.getValue());
                    if (res == null || !resKey.equals(res[0])) continue;
                    Object[] in = fluidIng(fieldOf(e.getKey(), "fluid"));
                    if (in == null) continue;
                    List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                    ins.add(Recipe.Ing.res((String) in[0], ((Long) in[1]).longValue()));
                    ic2Input(ins, fieldOf(e.getKey(), "additive"));
                    if (ins.size() == 2) out.add(new Recipe("IC2 装罐机(富集)", ins, resKey, ((Long) res[1]).longValue()));
                } catch (Throwable t) { /* 单条跳过 */ }
            }
        } catch (Throwable t) {
            // IC2 缺席
        }
    }

    /** IC2 IRecipeInput → 输入位(getInputs(): 变体 + getAmount());失败不加。 */
    private static void ic2Input(List<Recipe.Ing> ins, Object input) throws Exception {
        if (input == null) return;
        List<?> variants = (List<?>) invoke(input, "getInputs");
        Object amount = invoke(input, "getAmount");
        if (variants == null || variants.isEmpty() || !(amount instanceof Integer)) return;
        List<ItemStack> vs = new ArrayList<ItemStack>();
        for (int v = 0; v < variants.size(); v++) if (variants.get(v) instanceof ItemStack) vs.add((ItemStack) variants.get(v));
        Recipe.Ing ing = Recipe.Ing.ofVariants(vs, ((Integer) amount).intValue());
        if (ing != null) ins.add(ing);
    }

    /** Mek 单维流体/气体:MachineRecipe.recipeInput 为 FluidInput/GasInput(字段 ingredient)时收;输出 ItemStackOutput.output /
     *  ChanceOutput.primaryOutput / FluidOutput.output / GasOutput.output。ChemicalPair / Pressurized / Infusion / AdvancedMachine
     *  (多维或气体无量)不收。itemMode=true 按物品产物匹配,否则按资源 key 匹配。 */
    private static void mekanismFluid(ItemStack product, List<Recipe> out) { mekanismFluidOrRes(product, null, out); }

    private static void mekanismRes(String resKey, List<Recipe> out) { mekanismFluidOrRes(null, resKey, out); }

    private static void mekanismFluidOrRes(ItemStack product, String resKey, List<Recipe> out) {
        Class<?> recipeEnum;
        try {
            recipeEnum = Class.forName("mekanism.common.recipe.RecipeHandler$Recipe");
        } catch (Throwable t) {
            return;
        }
        try {
            Object[] constants = (Object[]) recipeEnum.getMethod("values").invoke(null);
            for (int c = 0; c < constants.length; c++) {
                Object en = constants[c];
                try {
                    String name = String.valueOf(invoke(en, "getRecipeName"));
                    HashMapRaw map = readMap(invoke(en, "get"));
                    if (map == null) continue;
                    for (Object machine : map.values()) {
                        try {
                            Object in = fieldOf(machine, "recipeInput");
                            Object outObj = fieldOf(machine, "recipeOutput");
                            if (in == null || outObj == null) continue;
                            String inCn = in.getClass().getSimpleName();
                            String outCn = outObj.getClass().getSimpleName();
                            List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                            Object[] fl = "FluidInput".equals(inCn) ? fluidIng(fieldOf(in, "ingredient"))
                                    : "GasInput".equals(inCn) ? gasIng(fieldOf(in, "ingredient")) : null;
                            if (fl == null) continue; // ItemStackInput 已由 mekanism() 收;其余多维不收
                            ins.add(Recipe.Ing.res((String) fl[0], ((Long) fl[1]).longValue()));
                            if (resKey == null) { // 物品产物
                                ItemStack res = null;
                                if ("ItemStackOutput".equals(outCn)) res = (ItemStack) fieldOf(outObj, "output");
                                else if ("ChanceOutput".equals(outCn)) res = (ItemStack) fieldOf(outObj, "primaryOutput");
                                if (!matches(res, product)) continue;
                                out.add(new Recipe("Mek " + name, ins, res.copy()));
                            } else { // 资源产物
                                Object[] res = "FluidOutput".equals(outCn) ? fluidIng(fieldOf(outObj, "output"))
                                        : "GasOutput".equals(outCn) ? gasIng(fieldOf(outObj, "output")) : null;
                                if (res == null || !resKey.equals(res[0])) continue;
                                out.add(new Recipe("Mek " + name, ins, resKey, ((Long) res[1]).longValue()));
                            }
                        } catch (Throwable t) { /* 单条跳过 */ }
                    }
                } catch (Throwable t) { /* 该机器跳过 */ }
            }
        } catch (Throwable t) {
            // Mek 缺席 / 版本移位
        }
    }

    // ---------- ManaMetalMod 7.5.0-2(P4;javap 2026-12-28) ----------
    /** 通用机器 tiles + 两张合成台 + 宝石炼金 + 矿石提纯(类注释有表结构)。不收:TileEntityManaMetalInjection.list(坐标 int[])、
     *  ManaMetalAPI.DecompositionList(语义未证)、core.CastingRecipe(无引用)、铸币机(实例内硬编码)。mod 缺席静默;在场但结构不符跳过不炸。 */
    private static void manametal(ItemStack product, List<Recipe> out) {
        Class<?> api;
        try {
            api = Class.forName("project.studio.manametalmod.ManaMetalAPI");
        } catch (Throwable t) {
            return; // mod absent
        }
        try {
            Object tiles = Class.forName("project.studio.manametalmod.utils.TileEntityCore").getField("tiles").get(null);
            if (tiles instanceof List) {
                for (Object blk : (List<?>) tiles) {
                    List<?> recipes = (List<?>) fieldOf(blk, "recipe");
                    String name = String.valueOf(fieldOf(blk, "TileName"));
                    if (recipes == null) continue;
                    for (Object r : recipes) {
                        try {
                            ItemStack o = (ItemStack) invoke(r, "getOut");
                            if (!matches(o, product)) continue;
                            List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                            addMmmOre(ins, invoke(r, "getImp1"));
                            if (Boolean.TRUE.equals(invoke(r, "isTwoComponent"))) addMmmOre(ins, invoke(r, "getImp2"));
                            if (!ins.isEmpty()) out.add(new Recipe("MMM " + name, ins, o.copy()));
                        } catch (Throwable t) { /* 单条坏数据跳过 */ }
                    }
                }
            }
            mmmTable(api, "ManaCraftTableRecipes", "MMM 魔力合成台", product, out);
            mmmTable(api, "MetalCraftTableRecipes", "MMM 金属合成台", product, out);
            List<?> alchemy = (List<?>) api.getField("GemAlchemyRecipe").get(null);
            if (alchemy != null) {
                for (Object r : alchemy) {
                    ItemStack o = (ItemStack) fieldOf(r, "out");
                    if (!matches(o, product)) continue;
                    List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                    addIng(ins, (ItemStack) fieldOf(r, "imp"));
                    String[] gems = { "gem1", "gem2", "gem3", "gem4" };
                    for (int i = 0; i < gems.length; i++) addIng(ins, (ItemStack) fieldOf(r, gems[i]));
                    if (!ins.isEmpty()) out.add(new Recipe("MMM 宝石炼金炉", ins, o.copy()));
                }
            }
            Map<?, ?> smelt = (Map<?, ?>) Class.forName("project.studio.manametalmod.tileentity.TileEntityOrePurification")
                    .getField("smeltingList").get(null);
            if (smelt != null) {
                for (Map.Entry<?, ?> e : smelt.entrySet()) {
                    if (!(e.getKey() instanceof ItemStack) || !(e.getValue() instanceof ItemStack)) continue;
                    if (!matches((ItemStack) e.getValue(), product)) continue;
                    Recipe.Ing in = Recipe.Ing.of((ItemStack) e.getKey());
                    if (in != null) {
                        List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                        ins.add(in);
                        out.add(new Recipe("MMM 矿石提纯", ins, ((ItemStack) e.getValue()).copy()));
                    }
                }
            }
        } catch (Throwable t) {
            // 版本移位等:跳过剩余 MMM 表,不打断其它来源
        }
    }

    /** 合成台表:items[0..8] 输入([9] 产物),orenames[i] 非 null = 矿辞名(每位 1 个)。 */
    private static void mmmTable(Class<?> api, String field, String system, ItemStack product, List<Recipe> out) throws Exception {
        List<?> table = (List<?>) api.getField(field).get(null);
        if (table == null) return;
        for (Object t : table) {
            ItemStack[] items = (ItemStack[]) fieldOf(t, "items");
            String[] ores = (String[]) fieldOf(t, "orenames");
            if (items == null || items.length < 10 || !matches(items[9], product)) continue;
            List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
            for (int i = 0; i < 9; i++) {
                if (ores != null && ores[i] != null) {
                    @SuppressWarnings("unchecked")
                    List<ItemStack> vs = OreDictionary.getOres(ores[i]);
                    Recipe.Ing ing = Recipe.Ing.ofVariants(vs, 1);
                    if (ing != null) ins.add(ing);
                } else {
                    addIng(ins, items[i]);
                }
            }
            if (!ins.isEmpty()) out.add(new Recipe(system, ins, items[9].copy()));
        }
    }

    /** core.ItemStackOre.getItem(): List<ItemStack> 变体 → 一个输入位(每位 1 个)。 */
    public static void addMmmOre(List<Recipe.Ing> ins, Object ore) throws Exception {
        if (ore == null) return;
        List<?> items = (List<?>) invoke(ore, "getItem");
        if (items == null) return;
        List<ItemStack> vs = new ArrayList<ItemStack>();
        for (Object s : items) if (s instanceof ItemStack) vs.add((ItemStack) s);
        Recipe.Ing ing = Recipe.Ing.ofVariants(vs, 1);
        if (ing != null) ins.add(ing);
    }

    // ---------- 反射小件 ----------
    public static Object invoke(Object target, String method) throws Exception {
        Method m = null;
        Class<?> c = target.getClass();
        while (m == null && c != null) {
            try { m = c.getMethod(method); } catch (NoSuchMethodException e) { c = c.getSuperclass(); }
        }
        if (m == null) return null;
        m.setAccessible(true);
        return m.invoke(target);
    }

    public static Object fieldOf(Object target, String name) {
        if (target == null) return null;
        try {
            Field f = null;
            Class<?> c = target.getClass();
            while (f == null && c != null) {
                try { f = c.getDeclaredField(name); } catch (NoSuchFieldException e) { c = c.getSuperclass(); }
            }
            if (f == null) return null;
            f.setAccessible(true);
            return f.get(target);
        } catch (Throwable t) {
            return null;
        }
    }
}
