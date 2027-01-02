package carliber.facility;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

/** 钓鱼加权抽取（纯函数）：前缀和落点、0 权重跳过、越界与空表不产出。 */
public class FishWeightTest {

    @Test
    public void prefixSumHitsTheRightSlot() {
        int[] w = {10, 0, 5};
        assertEquals(0, FishWeight.pick(w, 0));
        assertEquals(0, FishWeight.pick(w, 9));
        assertEquals(2, FishWeight.pick(w, 10));   // 跳过 0 权重那格
        assertEquals(2, FishWeight.pick(w, 14));
    }

    @Test
    public void outOfRangeYieldsNothing() {
        assertEquals(-1, FishWeight.pick(new int[]{10, 0, 5}, 15));
        assertEquals(-1, FishWeight.pick(new int[]{10, 0, 5}, -1));
        assertEquals(-1, FishWeight.pick(null, 0));
        assertEquals(-1, FishWeight.pick(new int[]{0, 0}, 0));
        assertEquals(-1, FishWeight.pick(new int[0], 0));
    }

    @Test
    public void sumIgnoresZeroAndNull() {
        assertEquals(15, FishWeight.sum(new int[]{10, 0, 5}));
        assertEquals(0, FishWeight.sum(new int[]{0, 0}));
        assertEquals(0, FishWeight.sum(null));
    }
}
