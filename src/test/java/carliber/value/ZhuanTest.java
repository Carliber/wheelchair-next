package carliber.value;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ZhuanTest {

    @Test
    public void tableMatchesDocDefaults() {
        assertEquals(1L, Zhuan.toZhuan(Zhuan.RF, 1));
        assertEquals(4L, Zhuan.toZhuan(Zhuan.EU, 1));
        assertEquals(2L, Zhuan.toZhuan(Zhuan.MEK, 5));
        assertEquals(0L, Zhuan.toZhuan(Zhuan.MEK, 1));
        assertEquals(2L, Zhuan.toZhuan(Zhuan.AE, 1));
        assertEquals(10L, Zhuan.toZhuan(Zhuan.MANA, 1));
        assertEquals(400L, Zhuan.toZhuan(Zhuan.MG, 1));
        assertEquals(1000000L, Zhuan.toZhuan(Zhuan.DARK, 1));
        assertEquals(200000000L, Zhuan.toZhuan(Zhuan.AETHER, 1));
        assertEquals(8000L, Zhuan.toZhuan(Zhuan.FIRE, 1));
        assertEquals(16000L, Zhuan.toZhuan(Zhuan.ENERGY, 1));
    }

    @Test
    public void reverseRoundsDown() {
        assertEquals(1L, Zhuan.fromZhuan(Zhuan.RF, 1));
        assertEquals(1L, Zhuan.fromZhuan(Zhuan.EU, 4));
        assertEquals(0L, Zhuan.fromZhuan(Zhuan.EU, 3));
        assertEquals(5L, Zhuan.fromZhuan(Zhuan.MEK, 2));
        assertEquals(2L, Zhuan.fromZhuan(Zhuan.MEK, 1)); // 1 转 = 2.5 J → 向下 2 J
        assertEquals(1L, Zhuan.fromZhuan(Zhuan.AE, 2));
        assertEquals(1L, Zhuan.fromZhuan(Zhuan.MANA, 10));
        assertEquals(1L, Zhuan.fromZhuan(Zhuan.AETHER, 200000000L));
        assertEquals(0L, Zhuan.fromZhuan(Zhuan.AETHER, 199999999L));
    }

    @Test
    public void nonPositiveIsZero() {
        assertEquals(0L, Zhuan.toZhuan(Zhuan.EU, 0));
        assertEquals(0L, Zhuan.toZhuan(Zhuan.EU, -5));
        assertEquals(0L, Zhuan.fromZhuan(Zhuan.EU, 0));
        assertEquals(0L, Zhuan.fromZhuan(Zhuan.EU, -5));
    }

    @Test
    public void overflowSaturates() {
        assertEquals(Long.MAX_VALUE, Zhuan.toZhuan(Zhuan.EU, Long.MAX_VALUE));
        assertEquals(Long.MAX_VALUE, Zhuan.fromZhuan(Zhuan.MEK, Long.MAX_VALUE));
        assertTrue(Zhuan.toZhuan(Zhuan.MEK, Long.MAX_VALUE) > 0L);
        assertTrue(Zhuan.fromZhuan(Zhuan.RF, Long.MAX_VALUE) == Long.MAX_VALUE);
    }
}
