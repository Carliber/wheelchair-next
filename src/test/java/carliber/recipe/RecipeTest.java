package carliber.recipe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import org.junit.Test;
import carliber.CarliberMod;
import carliber.value.StorageData;

/** Recipe.craft 纯账本逻辑(无 registry):扣料 / 缺口零变动 / 变体择多与聚合 / INF 短路 / 倍乘 / journey / 魔力与要素资源维度。 */
public class RecipeTest {

    private static final Item A = (Item) new Item().setUnlocalizedName("t_a");
    private static final Item B = (Item) new Item().setUnlocalizedName("t_b");
    private static final Item P = (Item) new Item().setUnlocalizedName("t_p");

    private static String uid(Item i) {
        return StorageData.uidOf(new ItemStack(i, 1));
    }

    private static Recipe recipe(int outPerRun, Recipe.Ing... ins) {
        List<Recipe.Ing> l = new ArrayList<Recipe.Ing>();
        for (Recipe.Ing i : ins) l.add(i);
        return new Recipe("test", l, new ItemStack(P, outPerRun));
    }

    private static Recipe.Ing variants(long amount, ItemStack... vs) {
        List<ItemStack> l = new ArrayList<ItemStack>();
        for (ItemStack v : vs) l.add(v);
        return Recipe.Ing.ofVariants(l, amount);
    }

    @Test
    public void nullProductMatchesAnyOutputForForwardEnumeration() {
        ItemStack a = new ItemStack(A, 1);
        assertTrue(ReverseRecipeIndex.matches(a, null)); // 正向枚举(allRecipes) product=null = 全匹配
        assertFalse(ReverseRecipeIndex.matches(null, a)); // 产物必须有物品
        assertTrue(ReverseRecipeIndex.matches(a, new ItemStack(A, 3))); // 宽松:忽略数量
        assertFalse(ReverseRecipeIndex.matches(a, new ItemStack(B, 1)));
    }

    @Test
    public void craftTakesInputsAndStoresOutput() {
        StorageData d = new StorageData();
        assertNull(d.deposit(new ItemStack(A, 100)));
        String r = recipe(1, Recipe.Ing.of(new ItemStack(A, 4))).craft(d, 1);
        assertTrue(r, r.startsWith("crafted"));
        assertEquals(96L, d.count(uid(A)));
        assertEquals(1L, d.count(uid(P)));
    }

    @Test
    public void shortInputReportsMissingAndLeavesLedgerUntouched() {
        StorageData d = new StorageData();
        assertNull(d.deposit(new ItemStack(A, 3)));
        String r = recipe(1, Recipe.Ing.of(new ItemStack(A, 4))).craft(d, 1);
        assertTrue(r, r.startsWith("missing"));
        assertEquals(3L, d.count(uid(A)));
        assertEquals(0L, d.count(uid(P)));
    }

    @Test
    public void variantsDrainRichestCandidateFirst() {
        StorageData d = new StorageData();
        assertNull(d.deposit(new ItemStack(A, 2)));
        assertNull(d.deposit(new ItemStack(B, 10)));
        String r = recipe(1, variants(1, new ItemStack(A, 1), new ItemStack(B, 1))).craft(d, 1);
        assertTrue(r, r.startsWith("crafted"));
        assertEquals(2L, d.count(uid(A)));
        assertEquals(9L, d.count(uid(B)));
    }

    @Test
    public void variantsPoolAcrossCandidates() {
        StorageData d = new StorageData();
        assertNull(d.deposit(new ItemStack(A, 3)));
        assertNull(d.deposit(new ItemStack(B, 3)));
        String r = recipe(1, variants(6, new ItemStack(A, 1), new ItemStack(B, 1))).craft(d, 1);
        assertTrue(r, r.startsWith("crafted"));
        assertEquals(0L, d.count(uid(A)));
        assertEquals(0L, d.count(uid(B)));
    }

    @Test
    public void infInputNeverDrains() {
        StorageData d = new StorageData();
        d.counts.put(uid(A), Long.valueOf(StorageData.INF));
        String r = recipe(1, Recipe.Ing.of(new ItemStack(A, 4))).craft(d, 1);
        assertTrue(r, r.startsWith("crafted"));
        assertEquals(StorageData.INF, d.count(uid(A)));
        assertEquals(1L, d.count(uid(P)));
    }

    @Test
    public void runsScaleInputsAndOutputs() {
        StorageData d = new StorageData();
        assertNull(d.deposit(new ItemStack(A, 100)));
        String r = recipe(2, Recipe.Ing.of(new ItemStack(A, 4))).craft(d, 3);
        assertTrue(r, r.startsWith("crafted"));
        assertEquals(88L, d.count(uid(A)));
        assertEquals(6L, d.count(uid(P)));
    }

    @Test
    public void journeyModeGivesWithoutDraining() {
        StorageData d = new StorageData();
        assertNull(d.deposit(new ItemStack(A, 5)));
        CarliberMod.journeyMode = true;
        String r;
        try {
            r = recipe(1, Recipe.Ing.of(new ItemStack(A, 4))).craft(d, 1);
        } finally {
            CarliberMod.journeyMode = false;
        }
        assertTrue(r, r.startsWith("crafted"));
        assertEquals(5L, d.count(uid(A)));
        assertEquals(1L, d.count(uid(P)));
    }

    @Test
    public void wildcardMatchesAnyMetaOfThatItemInLedger() {
        // vanilla registers boat as planks@32767 (CraftingManager.addRecipe Block branch, javap 实证);
        // dedicated server getSubItems only yields one @0 (smoke 实证 2026-12-28) -> wildcard is resolved
        // against the LEDGER by item-key prefix, any meta, never through client-side sub-item listing
        Item w = new Item();
        Recipe.Ing ing = Recipe.Ing.of(new ItemStack(w, 5, net.minecraftforge.oredict.OreDictionary.WILDCARD_VALUE));
        assertEquals(1, ing.wildcards.size());
        assertTrue(ing.uids.isEmpty());
        assertEquals(0, ing.repr.getItemDamage());
        assertEquals(5L, ing.amount);
        StorageData d = new StorageData();
        assertNull(d.deposit(new ItemStack(w, 3, 0)));
        assertNull(d.deposit(new ItemStack(w, 2, 1)));
        assertNull(d.deposit(new ItemStack(A, 100))); // a different item never counts
        String r = recipe(1, ing).craft(d, 1); // need 5 = 3 (meta 0) + 2 (meta 1)
        assertTrue(r, r.startsWith("crafted"));
        assertEquals(0L, d.count(StorageData.uidOf(new ItemStack(w, 1, 0))));
        assertEquals(0L, d.count(StorageData.uidOf(new ItemStack(w, 1, 1))));
        assertEquals(100L, d.count(uid(A)));
    }

    @Test
    public void manaInputDrawsFromResourceLedger() {
        StorageData d = new StorageData();
        assertTrue(d.addRes(Recipe.RES_MANA, 1000));
        assertNull(d.deposit(new ItemStack(A, 4)));
        String r = recipe(1, Recipe.Ing.mana(500), Recipe.Ing.of(new ItemStack(A, 4))).craft(d, 1);
        assertTrue(r, r.startsWith("crafted"));
        assertEquals(500L, d.countRes(Recipe.RES_MANA));
        assertEquals(0L, d.count(uid(A)));
        assertEquals(1L, d.count(uid(P)));
    }

    @Test
    public void manaShortReportsMissingAndLeavesLedgerUntouched() {
        StorageData d = new StorageData();
        assertTrue(d.addRes(Recipe.RES_MANA, 300));
        assertNull(d.deposit(new ItemStack(A, 4)));
        String r = recipe(1, Recipe.Ing.mana(500), Recipe.Ing.of(new ItemStack(A, 4))).craft(d, 1);
        assertTrue(r, r.startsWith("missing"));
        assertEquals(300L, d.countRes(Recipe.RES_MANA));
        assertEquals(4L, d.count(uid(A))); // the item input was not touched either
        assertEquals(0L, d.count(uid(P)));
    }

    @Test
    public void manaIngIsExcludedFromDismantleView() {
        ReverseRecipeIndex.Source s = recipe(1, Recipe.Ing.mana(500), Recipe.Ing.of(new ItemStack(A, 4))).toSource();
        assertEquals(1, s.inputs.size());
        assertEquals(4, s.inputs.get(0).stackSize);
    }

    @Test
    public void aspectInputDrawsFromResourceLedgerByKey() {
        // TC 奥术 vis / 坩埚 / 注魔要素:每 tag 一个 RES 输入,uid "aspect:<tag>"(StorageData 前缀约定,GUI 显示「源质」)
        StorageData d = new StorageData();
        assertTrue(d.addRes(Recipe.RES_ASPECT + "Aer", 10));
        assertTrue(d.addRes(Recipe.RES_ASPECT + "Ignis", 10));
        assertNull(d.deposit(new ItemStack(A, 4)));
        String r = recipe(1, Recipe.Ing.res(Recipe.RES_ASPECT + "Aer", 6), Recipe.Ing.of(new ItemStack(A, 4))).craft(d, 1);
        assertTrue(r, r.startsWith("crafted"));
        assertEquals(4L, d.countRes(Recipe.RES_ASPECT + "Aer"));
        assertEquals(10L, d.countRes(Recipe.RES_ASPECT + "Ignis")); // other aspect keys untouched
        assertEquals(0L, d.count(uid(A)));
        assertEquals(1L, d.count(uid(P)));
    }

    @Test
    public void aspectShortReportsMissingAndLeavesLedgerUntouched() {
        StorageData d = new StorageData();
        assertTrue(d.addRes(Recipe.RES_ASPECT + "Aer", 5));
        assertNull(d.deposit(new ItemStack(A, 4)));
        Recipe rec = recipe(1, Recipe.Ing.of(new ItemStack(A, 4)), Recipe.Ing.res(Recipe.RES_ASPECT + "Aer", 6));
        String r = rec.craft(d, 1);
        assertTrue(r, r.startsWith("missing") && r.contains("aspect:Aer"));
        assertEquals(5L, d.countRes(Recipe.RES_ASPECT + "Aer"));
        assertEquals(4L, d.count(uid(A))); // the item input was not touched either
        assertEquals(0L, d.count(uid(P)));
    }

    @Test
    public void aspectIngIsExcludedFromDismantleView() {
        ReverseRecipeIndex.Source s = recipe(1, Recipe.Ing.res(Recipe.RES_ASPECT + "Terra", 3), Recipe.Ing.of(new ItemStack(A, 4))).toSource();
        assertEquals(1, s.inputs.size());
        assertEquals(4, s.inputs.get(0).stackSize);
    }

    // ---------- P3b 手写边表语法(CustomEdges.parseLine 纯函数,无 registry) ----------

    @Test
    public void customEdgeLineParsesItemsOresAndResources() {
        CustomEdges.Line l = CustomEdges.parseLine(
                " 测试台 | minecraft:cobblestone*3, ore:logWood, res:mana*50, mod:item@5*2, mod:any@**2 | minecraft:gravel*2 ");
        assertEquals("测试台", l.carrier);
        assertEquals(5, l.inputs.size());
        CustomEdges.Tok t = l.inputs.get(0);
        assertEquals('I', t.kind);
        assertEquals("minecraft:cobblestone", t.name);
        assertEquals(0, t.meta);
        assertEquals(3L, t.n);
        assertEquals('O', l.inputs.get(1).kind);
        assertEquals("logWood", l.inputs.get(1).name);
        assertEquals(1L, l.inputs.get(1).n);
        assertEquals('R', l.inputs.get(2).kind);
        assertEquals("mana", l.inputs.get(2).name);
        assertEquals(50L, l.inputs.get(2).n);
        assertEquals(5, l.inputs.get(3).meta);
        assertEquals(2L, l.inputs.get(3).n);
        assertEquals(net.minecraftforge.oredict.OreDictionary.WILDCARD_VALUE, l.inputs.get(4).meta);
        assertEquals(2L, l.inputs.get(4).n); // '@**2' = wildcard × 2
        assertEquals('I', l.output.kind);
        assertEquals("minecraft:gravel", l.output.name);
        assertEquals(2L, l.output.n);
    }

    @Test
    public void customEdgeCommentAndBlankLinesAreSkipped() {
        assertNull(CustomEdges.parseLine("# carrier | a:b | c:d"));
        assertNull(CustomEdges.parseLine("   "));
        assertNull(CustomEdges.parseLine(null));
    }

    @Test
    public void customEdgeBadLinesAreRejectedWithReason() {
        String[] bad = {
            "only-two | minecraft:cobblestone",                 // 缺一列
            " | minecraft:cobblestone | minecraft:gravel",      // 空载体
            "c | | minecraft:gravel",                           // 无输入
            "c | minecraft:cobblestone | ore:gravel",           // 输出是矿辞(P5 起 res: 输出合法)
            "c | minecraft:cobblestone | minecraft:gravel@*",   // 输出 wildcard
            "c | minecraft:cobblestone*0 | minecraft:gravel",   // 数量 0
            "c | minecraft:cobblestone*x | minecraft:gravel",   // 数量非数字
            "c | minecraft:cobblestone* | minecraft:gravel",    // 尾部裸星
            "c | cobblestone | minecraft:gravel",               // 物品 token 无 modid
            "c | minecraft:cobblestone@-1 | minecraft:gravel",  // 负 meta
            "c | minecraft:cobblestone |",                      // 空输出
        };
        for (String s : bad) {
            try {
                CustomEdges.parseLine(s);
                fail("accepted: " + s);
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage(), expected.getMessage().length() > 0);
            }
        }
    }

    @Test
    public void irreversibleRecipeStaysOutOfDismantleView() {
        Recipe r = new Recipe("铁砧修复", Collections.singletonList(Recipe.Ing.of(new ItemStack(A, 2))), new ItemStack(P, 1), false);
        assertFalse(r.dismantlable);
        assertTrue(recipe(1, Recipe.Ing.of(new ItemStack(A, 1))).dismantlable); // 配方表来源默认可逆
        assertEquals(2, r.toSource().inputs.get(0).stackSize); // 视图仍可展示(craft 列表)
    }

    @Test
    public void wildcardInputSkipsExcludedUids() {
        // 修复边:2 件同物品任意 meta → 1 件满耐久;账本里的满耐久那件(exclude)与带 NBT 的附魔件都不是候选
        Item w = new Item();
        String pristine = StorageData.uidOf(new ItemStack(w, 1, 0));
        Recipe.Ing worn = Recipe.Ing.ofVariants(
                Collections.singletonList(new ItemStack(w, 1, net.minecraftforge.oredict.OreDictionary.WILDCARD_VALUE)), 2,
                Collections.singletonList(pristine));
        StorageData d = new StorageData();
        assertNull(d.deposit(new ItemStack(w, 1, 0))); // decoy
        ItemStack ench = new ItemStack(w, 1, 0);
        ench.setTagCompound(new net.minecraft.nbt.NBTTagCompound());
        assertNull(d.deposit(ench));
        assertNull(d.deposit(new ItemStack(w, 2, 100))); // 两件磨损
        String r = new Recipe("铁砧修复", Collections.singletonList(worn), new ItemStack(w, 1), false).craft(d, 1);
        assertTrue(r, r.startsWith("crafted"));
        assertEquals(0L, d.count(StorageData.uidOf(new ItemStack(w, 1, 100))));
        assertEquals(2L, d.count(pristine)); // decoy 未动 + 产物 1
        assertEquals(1L, d.count(StorageData.uidOf(ench)));
    }

    // ---------- P5 资源产物(流体 / 气体进账本) ----------

    @Test
    public void resOutputCraftsIntoResourceLedger() {
        StorageData d = new StorageData();
        assertNull(d.deposit(new ItemStack(A, 100)));
        Recipe r = new Recipe("test", Collections.singletonList(Recipe.Ing.of(new ItemStack(A, 2))), "fluid:water", 250L);
        assertEquals(250L, r.perRun());
        assertEquals("fluid:water", r.outputName());
        assertFalse(r.dismantlable); // dismantle 对象是物品
        String s = r.craft(d, 2);
        assertTrue(s, s.startsWith("crafted") && s.contains("500x fluid:water"));
        assertEquals(500L, d.countRes("fluid:water"));
        assertEquals(96L, d.count(uid(A)));
        assertEquals("250x fluid:water", r.toSource().outputText());
    }

    @Test
    public void resOutputShortLeavesLedgerUntouched() {
        StorageData d = new StorageData();
        assertNull(d.deposit(new ItemStack(A, 1)));
        Recipe r = new Recipe("test", Collections.singletonList(Recipe.Ing.of(new ItemStack(A, 2))), "fluid:water", 250L);
        String s = r.craft(d, 1);
        assertTrue(s, s.startsWith("missing"));
        assertEquals(0L, d.countRes("fluid:water"));
        assertEquals(1L, d.count(uid(A)));
    }

    @Test
    public void customEdgeLineAcceptsResOutput() {
        CustomEdges.Line l = CustomEdges.parseLine("c | minecraft:cobblestone | res:fluid:water*250");
        assertEquals('R', l.output.kind);
        assertEquals("fluid:water", l.output.name);
        assertEquals(250L, l.output.n);
        try {
            CustomEdges.parseLine("c | minecraft:cobblestone | ore:cobblestone");
            fail("ore output accepted");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("output"));
        }
    }

    // ---------- 催化剂(CATALYST 材料角色,参与不消耗) ----------

    @Test
    public void catalystIsRequiredOnceButNeverDrained() {
        StorageData d = new StorageData();
        assertNull(d.deposit(new ItemStack(A, 100)));
        assertNull(d.deposit(new ItemStack(B, 1))); // 模具
        Recipe r = recipe(1, Recipe.Ing.catalyst(new ItemStack(B, 1)), Recipe.Ing.of(new ItemStack(A, 4)));
        String s = r.craft(d, 3); // 3 份:催化剂只要 1 个,不随 runs 倍增
        assertTrue(s, s.startsWith("crafted"));
        assertEquals(1L, d.count(uid(B))); // 未被扣
        assertEquals(88L, d.count(uid(A)));
        assertEquals(3L, d.count(uid(P)));
    }

    @Test
    public void catalystMissingReportsMissingAndLeavesLedgerUntouched() {
        StorageData d = new StorageData();
        assertNull(d.deposit(new ItemStack(A, 4)));
        Recipe r = recipe(1, Recipe.Ing.catalyst(new ItemStack(B, 1)), Recipe.Ing.of(new ItemStack(A, 4)));
        String s = r.craft(d, 1);
        assertTrue(s, s.startsWith("missing"));
        assertEquals(4L, d.count(uid(A))); // 其他输入也未动
        assertEquals(0L, d.count(uid(P)));
    }

    @Test
    public void catalystIsExcludedFromDismantleView() {
        ReverseRecipeIndex.Source s = recipe(1, Recipe.Ing.catalyst(new ItemStack(B, 1)),
                Recipe.Ing.of(new ItemStack(A, 4))).toSource();
        assertEquals(1, s.inputs.size());
        assertEquals(4, s.inputs.get(0).stackSize);
    }

    // ---------- 递归规划器:替代配方择优 + 循环保护 ----------

    @Test
    public void chooseSubPrefersCandidateWhoseInputsAreAlreadyStocked() {
        // 候选 1 要 A(无存量),候选 2 要 B(有存量) → 选 2
        Recipe c1 = recipe(1, Recipe.Ing.of(new ItemStack(A, 1)));
        Recipe c2 = new Recipe("alt", Collections.singletonList(Recipe.Ing.of(new ItemStack(B, 1))), new ItemStack(P, 1));
        StorageData d = new StorageData();
        assertNull(d.deposit(new ItemStack(B, 5)));
        Recipe pick = Recipe.chooseSub(java.util.Arrays.asList(c1, c2), d, new ArrayList<String>());
        assertEquals("alt", pick.system);
    }

    @Test
    public void chooseSubSkipsCandidatesThatWouldCycle() {
        // 产物 key 已在递归路径上的候选会被跳过(防环);全部成环 → null(不递归,交回本层报 missing)
        Recipe loop = recipe(1, Recipe.Ing.of(new ItemStack(A, 1))); // 产物 P
        Recipe ok = new Recipe("ok", Collections.singletonList(Recipe.Ing.of(new ItemStack(B, 1))), new ItemStack(A, 1));
        StorageData d = new StorageData();
        List<String> path = new ArrayList<String>();
        path.add(uid(P));
        Recipe pick = Recipe.chooseSub(java.util.Arrays.asList(loop, ok), d, path);
        assertEquals("ok", pick.system);
        List<String> path2 = new ArrayList<String>();
        path2.add(uid(P));
        path2.add(uid(A));
        assertNull(Recipe.chooseSub(java.util.Arrays.asList(loop, ok), d, path2));
    }
}
