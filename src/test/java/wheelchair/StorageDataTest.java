package wheelchair;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import org.junit.Test;
import wheelchair.value.StorageData;

/**
 * Pure data-layer tests (no World, no Bootstrap/FML needed):
 * deposit/withdraw, INF sentinel paths, resources.
 * The water/stone INF rules need the item registry and are verified in game.
 */
public class StorageDataTest {

    /** one plain unregistered item: PriceRegistry.key falls back to a stable id */
    private static final Item ITEM = new Item();
    private static final Item ITEM2 = new Item();

    private static ItemStack stack(Item item, int n) {
        return new ItemStack(item, n);
    }

    @Test
    public void depositThenWithdrawPartialKeepsRemainder() {
        StorageData d = new StorageData();
        String uid = StorageData.uidOf(stack(ITEM, 1));
        assertNull(d.deposit(stack(ITEM, 100)));
        assertEquals(100L, d.count(uid));
        assertEquals(40L, d.withdraw(uid, 40));
        assertEquals(60L, d.count(uid));
    }

    @Test
    public void withdrawMoreThanStoredYieldsOnlyWhatExists() {
        StorageData d = new StorageData();
        String uid = StorageData.uidOf(stack(ITEM, 1));
        assertNull(d.deposit(stack(ITEM, 5)));
        assertEquals(5L, d.withdraw(uid, 10));
        assertEquals(0L, d.count(uid));
        assertFalse(d.counts.containsKey(uid));
        assertEquals(0L, d.withdraw(uid, 1));
    }

    @Test
    public void depositNullOrEmptyIsNoop() {
        StorageData d = new StorageData();
        assertNull(d.deposit(null));
        assertTrue(d.counts.isEmpty());
    }

    @Test
    public void depositOverflowSaturatesOntoInf() {
        StorageData d = new StorageData();
        String uid = StorageData.uidOf(stack(ITEM, 1));
        d.counts.put(uid, Long.valueOf(Long.MAX_VALUE - 3));
        assertNull(d.deposit(stack(ITEM, 10)));
        assertEquals(StorageData.INF, d.count(uid));
    }

    @Test
    public void infNeverDrainsOnWithdrawOrTakeRes() {
        StorageData d = new StorageData();
        String uid = StorageData.uidOf(stack(ITEM, 1));
        d.counts.put(uid, Long.valueOf(StorageData.INF));
        assertEquals(7L, d.withdraw(uid, 7));
        assertEquals(StorageData.INF, d.count(uid));
        // further deposits keep it saturated
        assertNull(d.deposit(stack(ITEM, 1)));
        assertEquals(StorageData.INF, d.count(uid));

        assertTrue(d.addRes("rf", 5));
        d.resources.put("rf", Long.valueOf(StorageData.INF));
        assertEquals(100L, d.takeRes("rf", 100));
        assertEquals(StorageData.INF, d.countRes("rf"));
    }

    @Test
    public void distinctItemsKeepDistinctUids() {
        StorageData d = new StorageData();
        String a = StorageData.uidOf(stack(ITEM, 1));
        String b = StorageData.uidOf(stack(ITEM2, 1));
        assertFalse(a.equals(b));
        assertNull(d.deposit(stack(ITEM, 3)));
        assertNull(d.deposit(stack(ITEM2, 4)));
        assertEquals(3L, d.count(a));
        assertEquals(4L, d.count(b));
    }

    @Test
    public void resourcesAddTakeClamp() {
        StorageData d = new StorageData();
        assertFalse(d.addRes("rf", 0));
        assertFalse(d.addRes("rf", -5));
        assertTrue(d.addRes("rf", 100));
        assertEquals(100L, d.countRes("rf"));
        assertEquals(30L, d.takeRes("rf", 30));
        assertEquals(70L, d.countRes("rf"));
        assertEquals(70L, d.takeRes("rf", 1000));
        assertEquals(0L, d.countRes("rf"));
        assertEquals(0L, d.takeRes("rf", 1));
    }

    @Test
    public void unknownUidCountsZero() {
        StorageData d = new StorageData();
        assertEquals(0L, d.count("no:such@0"));
        assertEquals(0L, d.countRes("nope"));
        assertEquals(0L, d.withdraw("no:such@0", 5));
        assertEquals(0L, d.takeRes("nope", 5));
    }
}
