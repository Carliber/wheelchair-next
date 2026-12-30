package carliber.mm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import org.junit.Test;
import carliber.value.StorageData;

/** 商店目录的纯汇总逻辑(无 MMM 类):同 uid 取最低价、代表 stack 保首见、shops 计数;mod 缺席时空目录不抛。 */
public class NpcShopIndexTest {

    private static final Item A = (Item) new Item().setUnlocalizedName("t_shop_a");

    private static String uid() {
        return StorageData.uidOf(new ItemStack(A, 1));
    }

    @Test
    public void firstEntryKeepsSingleStackAndStartsShopCount() {
        Map<String, NpcShopIndex.Entry> m = new LinkedHashMap<String, NpcShopIndex.Entry>();
        NpcShopIndex.merge(m, uid(), new ItemStack(A, 16), 100L);
        NpcShopIndex.Entry e = m.get(uid());
        assertNotNull(e);
        assertEquals(100L, e.price);
        assertEquals(1, e.shops);
        assertEquals(1, e.stack.stackSize); // 代表 stack 归一 1
    }

    @Test
    public void cheaperOfferWinsAndKeepsFirstStackInstance() {
        Map<String, NpcShopIndex.Entry> m = new LinkedHashMap<String, NpcShopIndex.Entry>();
        NpcShopIndex.merge(m, uid(), new ItemStack(A, 1), 100L);
        ItemStack rep = m.get(uid()).stack;
        NpcShopIndex.merge(m, uid(), new ItemStack(A, 1), 50L);
        NpcShopIndex.Entry e = m.get(uid());
        assertEquals(50L, e.price);
        assertEquals(2, e.shops);
        assertSame(rep, e.stack);
    }

    @Test
    public void pricierOfferKeepsLowestButCountsShop() {
        Map<String, NpcShopIndex.Entry> m = new LinkedHashMap<String, NpcShopIndex.Entry>();
        NpcShopIndex.merge(m, uid(), new ItemStack(A, 1), 80L);
        NpcShopIndex.merge(m, uid(), new ItemStack(A, 1), 200L);
        NpcShopIndex.Entry e = m.get(uid());
        assertEquals(80L, e.price);
        assertEquals(2, e.shops);
    }

    @Test
    public void catalogIsEmptyWhenModAbsentAndQueriesAreSafe() {
        // dev 环境无 MMM:catalog 为空且 error 静默;整合包内跑也只需不抛
        Map<String, NpcShopIndex.Entry> all = NpcShopIndex.catalog();
        assertNotNull(all);
        assertNull(NpcShopIndex.find("no.such:item"));
        assertNull(NpcShopIndex.find(null));
        assertTrue(NpcShopIndex.page(9999, 10).isEmpty());
        assertTrue(NpcShopIndex.page(-1, 10).isEmpty());
        assertEquals(all.size(), NpcShopIndex.size());
    }
}
