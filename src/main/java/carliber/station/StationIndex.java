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

    // ---------------- MMM 静态表（adapter 之外；主打 mod）----------------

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
        plainTable(api, "DarkMagicCreftList", "MMM 暗魔法合成", out);
        plainTable(api, "StonecutterList", "MMM 石切机", out);
        potTable(api, "MMM 烹饪锅", out);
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
