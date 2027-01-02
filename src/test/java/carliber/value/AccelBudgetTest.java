package carliber.value;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/** 加速每 tick 预算曲线（纯函数，不碰 World/MinecraftServer）：
 *  空闲满预算 → 25ms 起线性收缩 → 42ms 到 2ms → 48ms 起 0（暂停额外 tick）。 */
public class AccelBudgetTest {

    private static final long MS = 1000000L;

    @Test
    public void fullBudgetBelowSoft() {
        assertEquals(8 * MS, AccelHub.budgetNanos(0L, 8 * MS));
        assertEquals(8 * MS, AccelHub.budgetNanos(25 * MS, 8 * MS));
    }

    @Test
    public void linearShrinkBetweenSoftAndHard() {
        long b = AccelHub.budgetNanos(30 * MS, 8 * MS);
        // span 17ms, excess 5ms, floor 2ms: 8 - 6*5/17 = 6.23ms
        assertTrue("mid budget should shrink: " + b, b < 8 * MS && b > 2 * MS);
        long nearHard = AccelHub.budgetNanos(41 * MS, 8 * MS);
        assertTrue("near hard should approach 2ms: " + nearHard, nearHard >= 2 * MS && nearHard < 3 * MS);
    }

    @Test
    public void floorAndZero() {
        assertEquals(1 * MS, AccelHub.budgetNanos(42 * MS, 8 * MS));
        assertEquals(1 * MS, AccelHub.budgetNanos(47 * MS, 8 * MS));
        assertEquals(0L, AccelHub.budgetNanos(48 * MS, 8 * MS));
        assertEquals(0L, AccelHub.budgetNanos(100 * MS, 8 * MS));
    }

    @Test
    public void smallMaxBudgetClamped() {
        assertEquals(1 * MS, AccelHub.budgetNanos(42 * MS, 1 * MS));
        assertEquals(0L, AccelHub.budgetNanos(0L, 0L));
    }

    @Test
    public void setBudgetMsClampsAndRoundTrips() {
        try {
            AccelHub.setBudgetMs(0);
            assertEquals(0, AccelHub.getBudgetMs());
            AccelHub.setBudgetMs(999);
            assertEquals(50, AccelHub.getBudgetMs());
            AccelHub.setBudgetMs(-5);
            assertEquals(0, AccelHub.getBudgetMs());
            AccelHub.setBudgetMs(8);
            assertEquals(8, AccelHub.getBudgetMs());
        } finally {
            AccelHub.setBudgetMs(8); // restore default for other tests
        }
    }
}
