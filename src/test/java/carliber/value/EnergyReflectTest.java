package carliber.value;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import org.junit.Test;

/** P2 反射协议在 dev (mod 缺席) 下必须静默降级: 不抛异常、回 0/false/-1。 */
public class EnergyReflectTest {

    @Test
    public void absentModsReportUnavailable() {
        for (int k = Energy.MEK; k <= Energy.AETHER; k++) {
            assertFalse("kind " + Energy.name(k), EnergyReflect.available(k));
        }
    }

    @Test
    public void unknownTargetIsNotAMachine() {
        assertEquals(-1, EnergyReflect.kindOf(null));
        assertEquals(-1, EnergyReflect.kindOf("not a tile"));
        assertFalse(EnergyReflect.defaultStore(Energy.MG, new Object()));
    }

    @Test
    public void callsOnAbsentModsAreQuietZeros() {
        Object o = new Object();
        for (int k = Energy.MEK; k <= Energy.AETHER; k++) {
            assertEquals(0L, EnergyReflect.amount(k, null));
            assertEquals(0L, EnergyReflect.capacity(k, o));
            assertEquals(0L, EnergyReflect.pull(k, o, 1000000L));
            assertEquals(0L, EnergyReflect.push(k, o, 1000000L));
            assertEquals(0L, EnergyReflect.pull(k, o, 0L));
            assertEquals(0L, EnergyReflect.push(k, o, -1L));
        }
    }

    @Test
    public void highValueUnitBudgetFloorsToOneUnit() {
        // ramp=32 转 对高价值单位不足 1 单位 → 预算 floor 0 (主循环会至少试 1 单位)
        assertEquals(0L, Energy.fromEnergy(Energy.MG, 32L));
        assertEquals(1L, Energy.fromEnergy(Energy.MG, 400L));
        assertEquals(0L, Energy.fromEnergy(Energy.AETHER, 32L));
        assertEquals(1L, Energy.fromEnergy(Energy.AETHER, 200000000L));
    }
}
