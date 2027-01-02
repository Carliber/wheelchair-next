package carliber.value;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class EnergyTest {

    @Test
    public void tableMatchesDocDefaults() {
        assertEquals(1L, Energy.toEnergy(Energy.RF, 1));
        assertEquals(4L, Energy.toEnergy(Energy.EU, 1));
        assertEquals(2L, Energy.toEnergy(Energy.MEK, 5));
        assertEquals(0L, Energy.toEnergy(Energy.MEK, 1));
        assertEquals(2L, Energy.toEnergy(Energy.AE, 1));
        assertEquals(10L, Energy.toEnergy(Energy.MANA, 1));
        assertEquals(400L, Energy.toEnergy(Energy.MG, 1));
        assertEquals(1000000L, Energy.toEnergy(Energy.DARK, 1));
        assertEquals(200000000L, Energy.toEnergy(Energy.AETHER, 1));
        assertEquals(8000L, Energy.toEnergy(Energy.FIRE, 1));
        assertEquals(16000L, Energy.toEnergy(Energy.ENERGY, 1));
    }

    @Test
    public void reverseRoundsDown() {
        assertEquals(1L, Energy.fromEnergy(Energy.RF, 1));
        assertEquals(1L, Energy.fromEnergy(Energy.EU, 4));
        assertEquals(0L, Energy.fromEnergy(Energy.EU, 3));
        assertEquals(5L, Energy.fromEnergy(Energy.MEK, 2));
        assertEquals(2L, Energy.fromEnergy(Energy.MEK, 1)); // 1 转 = 2.5 J → 向下 2 J
        assertEquals(1L, Energy.fromEnergy(Energy.AE, 2));
        assertEquals(1L, Energy.fromEnergy(Energy.MANA, 10));
        assertEquals(1L, Energy.fromEnergy(Energy.AETHER, 200000000L));
        assertEquals(0L, Energy.fromEnergy(Energy.AETHER, 199999999L));
    }

    @Test
    public void nonPositiveIsZero() {
        assertEquals(0L, Energy.toEnergy(Energy.EU, 0));
        assertEquals(0L, Energy.toEnergy(Energy.EU, -5));
        assertEquals(0L, Energy.fromEnergy(Energy.EU, 0));
        assertEquals(0L, Energy.fromEnergy(Energy.EU, -5));
    }

    @Test
    public void overflowSaturates() {
        assertEquals(Long.MAX_VALUE, Energy.toEnergy(Energy.EU, Long.MAX_VALUE));
        assertEquals(Long.MAX_VALUE, Energy.fromEnergy(Energy.MEK, Long.MAX_VALUE));
        assertTrue(Energy.toEnergy(Energy.MEK, Long.MAX_VALUE) > 0L);
        assertTrue(Energy.fromEnergy(Energy.RF, Long.MAX_VALUE) == Long.MAX_VALUE);
    }
}
