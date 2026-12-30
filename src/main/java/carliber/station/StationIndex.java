package carliber.station;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import carliber.recipe.Recipe;
import carliber.recipe.ReverseRecipeIndex;

/**
 * 站视图（design doc/virtual-machine-design.md §3「新增站视图」）：按 {@link Recipe#system} 分组的
 * 正向枚举结果，adapter 只枚举一次、缓存到配方表变动（{@link #invalidate()}）。
 *
 * V2 范围：vanilla/各 mod adapter 全部走 {@link ReverseRecipeIndex#allRecipes()} 正向枚举（TE/IC2/Mek/EIO/
 * Botania/TC/AE2/Avaritia/ASP/MMM tiles）；本类另补 adapter 没有的 MMM 静态表（三特殊合成台/暗魔法/石切/锅）。
 * MMM 表结构全部来自 javap 实证（`ManaMetalAPI` public static 字段）。
 */
public final class StationIndex {

    private static Map<String, List<Recipe>> cache;

    public static synchronized void invalidate() {
        cache = null;
    }

    public static synchronized Map<String, List<Recipe>> bySystem() {
        if (cache != null) return cache;
        List<Recipe> all = ReverseRecipeIndex.allRecipes();
        mmm(all);
        compat(all);
        Map<String, List<Recipe>> m = new LinkedHashMap<String, List<Recipe>>();
        for (int i = 0; i < all.size(); i++) {
            Recipe r = all.get(i);
            List<Recipe> l = m.get(r.system);
            if (l == null) {
                l = new ArrayList<Recipe>();
                m.put(r.system, l);
            }
            l.add(r);
        }
        cache = m;
        return m;
    }

    public static synchronized List<Recipe> recipesFor(String system) {
        List<Recipe> l = bySystem().get(system);
        return l == null ? new ArrayList<Recipe>() : l;
    }

    // ---------------- MMM（主打 mod；表结构 javap 实证）----------------

    private static void mmm(List<Recipe> out) {
        Class<?> api;
        try {
            api = Class.forName("project.studio.manametalmod.ManaMetalAPI");
        } catch (Throwable t) {
            return; // mod absent
        }
        xpTable(api, "DarkItemRecipeList", "MMM 暗能律令", out);
        xpTable(api, "BlueSkyRecipeList", "MMM 苍穹铭刻", out);
        xpTable(api, "AncientEmpireRecipeList", "MMM 渊界终焉", out);
        xpTable(api, "LaputaItemRecipeList", "MMM 苍穹制作", out); // 同 {out,need[],needXP}，与苍穹铭刻分开
        plainTable(api, "DarkMagicCreftList", "MMM 暗魔法合成", out);
        plainTable(api, "StonecutterList", "MMM 石切机", out);
        potTable(api, "MMM 烹饪锅", out);
        // `List<ItemStack[]>` 家族（各 NEI 处理器 javap 实证 2026-12-30）
        stackArrayTable(api, "SpinningWheel_RecipeList", "MMM 纺车", 5, out);
        stackArrayTable(api, "TextileMachine_RecipeList", "MMM 织布机", 5, out);
        stackArrayTable(api, "WandMakeRecipeList", "MMM 法杖融合", 5, out);
        stackArrayTable(api, "CookingTableList", "MMM 烹饪台", 6, out);
        stackArrayTable(api, "ManaMetalInjectionRecipeList", "MMM 魔力灌注", 9, out);
        // RecipesOreTable 家族（items[0..8] 输入 + [9] 产物 + orenames 矿辞）
        oreGridTable(api, "MagicUpdateList", "MMM 魔法升级", out);
        // 酒桶：WineFormula{type, item} → ItemWine_brewing @ type.ordinal()
        wineTable(api, out);
        // 铸造：CastingData.getRecipes
        castingTable(out);
        // 不在此接入：Food* 8 链 / BeeSeparateList —— ManaMetalMod.<clinit> 实证它们被注册成
        // 通用机器（TileName = juicer/grinding/bartending/baking/fermentation/kiln/fried/juicing/bee_separate，
        // addTileEntity 第三参就是该表）→ 已由 adapter 的 `TileEntityCore.tiles` 覆盖，再接就是重复。
    }

    // ---------------- 其他 mod 静态表（javap 实证 2026-12-30）----------------
    //
    // 已核实「不可接」（无公开表 / 非物品→物品），别再翻：
    //  · TC 炼金炉（产物=要素，不是物品）· TC 离心机（无表）· TC 结晶器（TC 无此类）
    //  · TC 法杖核心操纵器 / 奥术钻探（无配方）· TE 装配器（玩家 NBT 自设）
    //  · EIO 灵魂绑定器 / 附魔器（NBT 动态）· Mek 数字采矿/激光钻（挖掘）· Mek FormulaicAssemblicator（走 vanilla）
    //  · ThH / TT / ThE / Gadomancy / ForbiddenMagic（全部注册进 vanilla/TC 表，已覆盖）
    //  · WG 切割台（宝石 + 要素 + 玩家选型，动态）· MMM 高级酿造（药水效果重写）· MMM DecompositionList（多产物）
    //  · IC2 发酵机/蒸馏器/Replicator/萃取机（`ic2.api.recipe.Recipes` 无对应表）

    private static void compat(List<Recipe> out) {
        advancedBotany(out);
        witchingGadgets(out);
    }

    /** Advanced Botany（javap 字段实证）：`RecipeAdvancedPlate{output, inputs: List&lt;ItemStack&gt;, mana}`
     *  + `RecipeAncientAlphirine{output, input, chance}`（chance = 概率，按名义产量收）。 */
    private static void advancedBotany(List<Recipe> out) {
        Class<?> api;
        try {
            api = Class.forName("ab.api.AdvancedBotanyAPI");
        } catch (Throwable t) {
            return; // mod absent
        }
        List<?> plates = list(api, "advancedPlateRecipes");
        if (plates != null) {
            for (int i = 0; i < plates.size(); i++) {
                try {
                    Object r = plates.get(i);
                    ItemStack o = (ItemStack) ReverseRecipeIndex.fieldOf(r, "output");
                    Object in = ReverseRecipeIndex.fieldOf(r, "inputs");
                    Object mana = ReverseRecipeIndex.fieldOf(r, "mana");
                    if (o == null || o.getItem() == null || !(in instanceof List)) continue;
                    List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                    List<?> l = (List<?>) in;
                    for (int j = 0; j < l.size(); j++) {
                        if (l.get(j) instanceof ItemStack) ReverseRecipeIndex.addIng(ins, (ItemStack) l.get(j));
                    }
                    long m = mana instanceof Number ? ((Number) mana).longValue() : 0L;
                    if (m > 0) ins.add(Recipe.Ing.res("mana", m));
                    if (ins.isEmpty()) continue;
                    out.add(new Recipe("Advanced Botany 高级符文板", ins, o.copy()));
                } catch (Throwable t) {
                    // 单条坏数据跳过
                }
            }
        }
        List<?> alph = list(api, "alphirineRecipes");
        if (alph != null) {
            for (int i = 0; i < alph.size(); i++) {
                try {
                    Object r = alph.get(i);
                    ItemStack o = (ItemStack) ReverseRecipeIndex.fieldOf(r, "output");
                    ItemStack in = (ItemStack) ReverseRecipeIndex.fieldOf(r, "input");
                    if (o == null || o.getItem() == null || in == null || in.getItem() == null) continue;
                    List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                    ReverseRecipeIndex.addIng(ins, in);
                    if (ins.isEmpty()) continue;
                    out.add(new Recipe("Advanced Botany 远古阿尔菲灵", ins, o.copy()));
                } catch (Throwable t) {
                    // 单条坏数据跳过
                }
            }
        }
    }

    /** WitchingGadgets（javap 字段实证）：`SpinningRecipe.recipeList{output, input: Object[]}`
     *  + `InfernalBlastfurnaceRecipe.recipes{input: Object, output, time, bonus}`。 */
    private static void witchingGadgets(List<Recipe> out) {
        List<?> spin = classList("witchinggadgets.common.util.recipe.SpinningRecipe", "recipeList");
        if (spin != null) {
            for (int i = 0; i < spin.size(); i++) {
                try {
                    Object r = spin.get(i);
                    ItemStack o = (ItemStack) ReverseRecipeIndex.fieldOf(r, "output");
                    Object in = ReverseRecipeIndex.fieldOf(r, "input");
                    if (o == null || o.getItem() == null || !(in instanceof Object[])) continue;
                    Object[] arr = (Object[]) in;
                    List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                    for (int j = 0; j < arr.length; j++) addObj(ins, arr[j]);
                    if (ins.isEmpty()) continue;
                    out.add(new Recipe("WitchingGadgets 纺车", ins, o.copy()));
                } catch (Throwable t) {
                    // 单条坏数据跳过
                }
            }
        }
        List<?> blast = classList("witchinggadgets.common.util.recipe.InfernalBlastfurnaceRecipe", "recipes");
        if (blast != null) {
            for (int i = 0; i < blast.size(); i++) {
                try {
                    Object r = blast.get(i);
                    ItemStack o = (ItemStack) ReverseRecipeIndex.fieldOf(r, "output");
                    Object in = ReverseRecipeIndex.fieldOf(r, "input");
                    if (o == null || o.getItem() == null) continue;
                    List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                    addObj(ins, in);
                    if (ins.isEmpty()) continue;
                    out.add(new Recipe("WitchingGadgets 炼狱高炉", ins, o.copy()));
                } catch (Throwable t) {
                    // 单条坏数据跳过
                }
            }
        }
    }

    /** WG 表输入是裸 `Object`：ItemStack / Item / 矿辞 String。 */
    private static void addObj(List<Recipe.Ing> ins, Object o) {
        if (o instanceof ItemStack) {
            ReverseRecipeIndex.addIng(ins, (ItemStack) o);
        } else if (o instanceof Item) {
            ReverseRecipeIndex.addIng(ins, new ItemStack((Item) o, 1));
        } else if (o instanceof String) {
            List<ItemStack> vs = net.minecraftforge.oredict.OreDictionary.getOres((String) o);
            Recipe.Ing ing = Recipe.Ing.ofVariants(vs, 1);
            if (ing != null) ins.add(ing);
        }
    }

    private static List<?> classList(String className, String field) {
        try {
            return list(Class.forName(className), field);
        } catch (Throwable t) {
            return null; // mod absent
        }
    }

    /** 铸造（javap `ManaMetalAPI.addCastingRecipes` 字节码实证 2026-12-30）：表 = `items.craftingRecipes.CastingData.getRecipes:
     *  List<Object[]>`，每项 `[0]=Integer 金钱成本（不进账本）, [1]=ItemStack out, [2]=ItemStack[] need`。 */
    private static void castingTable(List<Recipe> out) {
        List<?> table;
        try {
            Object v = Class.forName("project.studio.manametalmod.items.craftingRecipes.CastingData")
                    .getField("getRecipes").get(null);
            if (!(v instanceof List)) return;
            table = (List<?>) v;
        } catch (Throwable t) {
            return;
        }
        for (int i = 0; i < table.size(); i++) {
            try {
                Object e = table.get(i);
                if (!(e instanceof Object[])) continue;
                Object[] a = (Object[]) e;
                if (a.length < 3 || !(a[1] instanceof ItemStack)) continue;
                ItemStack res = (ItemStack) a[1];
                if (res.getItem() == null) continue;
                ItemStack[] need = a[2] instanceof ItemStack[] ? (ItemStack[]) a[2] : null;
                List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                if (need != null) for (int j = 0; j < need.length; j++) ReverseRecipeIndex.addIng(ins, need[j]);
                if (ins.isEmpty()) continue;
                out.add(new Recipe("MMM 铸造", ins, res.copy()));
            } catch (Throwable t) {
                // 单条坏数据跳过
            }
        }
    }

    /** RecipesOreTable 表（`items[0..8]` 输入，`[9]` 产物，`orenames[i]` 非 null = 矿辞位）。 */
    private static void oreGridTable(Class<?> api, String field, String system, List<Recipe> out) {
        List<?> table = list(api, field);
        if (table == null) return;
        for (int i = 0; i < table.size(); i++) {
            try {
                Object t = table.get(i);
                ItemStack[] items = (ItemStack[]) ReverseRecipeIndex.fieldOf(t, "items");
                String[] ores = (String[]) ReverseRecipeIndex.fieldOf(t, "orenames");
                if (items == null || items.length < 10) continue;
                ItemStack res = items[9];
                if (res == null || res.getItem() == null) continue;
                List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                for (int j = 0; j < 9; j++) {
                    if (ores != null && ores[j] != null) {
                        List<ItemStack> vs = net.minecraftforge.oredict.OreDictionary.getOres(ores[j]);
                        Recipe.Ing ing = Recipe.Ing.ofVariants(vs, 1);
                        if (ing != null) ins.add(ing);
                    } else {
                        ReverseRecipeIndex.addIng(ins, items[j]);
                    }
                }
                if (ins.isEmpty()) continue;
                out.add(new Recipe(system, ins, res.copy()));
            } catch (Throwable t) {
                // 单条坏数据跳过
            }
        }
    }

    /** 酒桶（javap `BlockWineBarrel` 字节码 513-529 实证）：产物 `new ItemStack(BrewingCore.ItemWine_brewing, 1,
     *  winetype.ordinal())`；`WineFormula.item` = 原料。 */
    private static void wineTable(Class<?> api, List<Recipe> out) {
        List<?> table = list(api, "WineFormulaList");
        if (table == null) return;
        Item wine;
        try {
            Object it = Class.forName("project.studio.manametalmod.produce.brewing.BrewingCore")
                    .getField("ItemWine_brewing").get(null);
            if (!(it instanceof Item)) return;
            wine = (Item) it;
        } catch (Throwable t) {
            return;
        }
        for (int i = 0; i < table.size(); i++) {
            try {
                Object r = table.get(i);
                ItemStack in = (ItemStack) ReverseRecipeIndex.fieldOf(r, "item");
                Object type = ReverseRecipeIndex.fieldOf(r, "type");
                Object ord = ReverseRecipeIndex.invoke(type, "ordinal");
                if (in == null || in.getItem() == null || !(ord instanceof Integer)) continue;
                List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                ReverseRecipeIndex.addIng(ins, in);
                if (ins.isEmpty()) continue;
                out.add(new Recipe("MMM 酿酒桶", ins, new ItemStack(wine, 1, ((Integer) ord).intValue())));
            } catch (Throwable t) {
                // 单条坏数据跳过
            }
        }
    }

    /** `List<ItemStack[]>` 家族：`arr[0..outIdx-1]` = 输入格（null = 空位），`arr[outIdx]` = 产物。
     *  实证：NEIManaSpinningWheel / NEIManaSewingMachine / NEIWandMake 均 `isItemStackEqual(product, arr[5])`
     *  且把 0..4 摆输入位；NEICooktable$SmeltingPair 取 `arr[6]` 作 out、0..5 摆输入；
     *  NEIManaMetalInjectionHandler 把 0..9 全传、产物比较用 `arr[9]`（与合成台同布局）。 */
    private static void stackArrayTable(Class<?> api, String field, String system, int outIdx, List<Recipe> out) {
        List<?> table = list(api, field);
        if (table == null) return;
        for (int i = 0; i < table.size(); i++) {
            try {
                Object o = table.get(i);
                if (!(o instanceof ItemStack[])) continue;
                ItemStack[] arr = (ItemStack[]) o;
                if (arr.length <= outIdx) continue;
                ItemStack res = arr[outIdx];
                if (res == null || res.getItem() == null) continue;
                List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                for (int j = 0; j < outIdx; j++) ReverseRecipeIndex.addIng(ins, arr[j]);
                if (ins.isEmpty()) continue;
                out.add(new Recipe(system, ins, res.copy()));
            } catch (Throwable t) {
                // 单条坏数据跳过
            }
        }
    }

    /** `{out, need[], needXP}` 家族：暗能律令 / 苍穹铭刻 / 渊界终焉 —— XP 成本进资源账本 `xp`。 */
    private static void xpTable(Class<?> api, String field, String system, List<Recipe> out) {
        List<?> table = list(api, field);
        if (table == null) return;
        for (int i = 0; i < table.size(); i++) {
            Object r = table.get(i);
            try {
                ItemStack o = (ItemStack) ReverseRecipeIndex.fieldOf(r, "out");
                ItemStack[] need = (ItemStack[]) ReverseRecipeIndex.fieldOf(r, "need");
                Object xpObj = ReverseRecipeIndex.fieldOf(r, "needXP");
                long xp = xpObj instanceof Number ? ((Number) xpObj).longValue() : 0L;
                List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                if (need != null) for (int j = 0; j < need.length; j++) ReverseRecipeIndex.addIng(ins, need[j]);
                if (xp > 0) ins.add(Recipe.Ing.res("xp", xp));
                if (ins.isEmpty() || o == null || o.getItem() == null) continue;
                out.add(new Recipe(system, ins, o.copy()));
            } catch (Throwable t) {
                // 单条坏数据跳过
            }
        }
    }

    /** `{out, need[]}` 家族：暗魔法合成 / 石切机。 */
    private static void plainTable(Class<?> api, String field, String system, List<Recipe> out) {
        List<?> table = list(api, field);
        if (table == null) return;
        for (int i = 0; i < table.size(); i++) {
            Object r = table.get(i);
            try {
                ItemStack o = (ItemStack) ReverseRecipeIndex.fieldOf(r, "out");
                ItemStack[] need = (ItemStack[]) ReverseRecipeIndex.fieldOf(r, "need");
                List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                if (need != null) for (int j = 0; j < need.length; j++) ReverseRecipeIndex.addIng(ins, need[j]);
                if (ins.isEmpty() || o == null || o.getItem() == null) continue;
                out.add(new Recipe(system, ins, o.copy()));
            } catch (Throwable t) {
                // 单条坏数据跳过
            }
        }
    }

    /** `PotRecipe{output, keyFood: Object[], foodDate, recipe, weight, needPotBlock}`：
     *  keyFood 每项可能是 ItemStack / Item；weight = 概率（忽略，按名义产量）；foodDate 是保质期元数据。 */
    private static void potTable(Class<?> api, String system, List<Recipe> out) {
        List<?> table = list(api, "PotFoodRecipe");
        if (table == null) return;
        for (int i = 0; i < table.size(); i++) {
            Object r = table.get(i);
            try {
                ItemStack o = (ItemStack) ReverseRecipeIndex.fieldOf(r, "output");
                Object[] key = (Object[]) ReverseRecipeIndex.fieldOf(r, "keyFood");
                if (o == null || o.getItem() == null) continue;
                List<Recipe.Ing> ins = new ArrayList<Recipe.Ing>();
                if (key != null) {
                    for (int j = 0; j < key.length; j++) {
                        Object k = key[j];
                        if (k instanceof ItemStack) ReverseRecipeIndex.addIng(ins, (ItemStack) k);
                        else if (k instanceof Item) ReverseRecipeIndex.addIng(ins, new ItemStack((Item) k, 1));
                    }
                }
                if (ins.isEmpty()) continue;
                out.add(new Recipe(system, ins, o.copy()));
            } catch (Throwable t) {
                // 单条坏数据跳过
            }
        }
    }

    private static List<?> list(Class<?> api, String field) {
        try {
            Object v = api.getField(field).get(null);
            return v instanceof List ? (List<?>) v : null;
        } catch (Throwable t) {
            return null; // mod 缺席 / 版本字段移位
        }
    }
}
