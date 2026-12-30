package carliber.value;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/** 加速黑名单的名单解析（纯字符串，不碰 World）：
 *  默认必含自家能源方块、大小写/空白归一、注释与空行丢弃、null 不抛。 */
public class AccelDenyTest {

    @Test
    public void defaultsAlwaysDenyOurBattery() {
        AccelHub.setDeny(null);
        assertTrue(AccelHub.denyContains("carliber:battery"));
        assertFalse(AccelHub.denyContains("minecraft:furnace"));
    }

    @Test
    public void listIsNormalizedAndCommentsSkipped() {
        AccelHub.setDeny(new String[]{" MineFactoryReloaded:Machine ", "", "# comment", null, "Forestry:Engine"});
        assertTrue(AccelHub.denyContains("minefactoryreloaded:machine"));
        assertTrue(AccelHub.denyContains("FORESTRY:ENGINE"));
        assertFalse(AccelHub.denyContains("# comment"));
        assertFalse(AccelHub.denyContains(""));
        assertFalse(AccelHub.denyContains(null));
        AccelHub.setDeny(null); // restore the default for other tests
    }

    @Test
    public void batteryIsForcedBackIn() {
        AccelHub.setDeny(new String[]{"minecraft:furnace"});
        assertTrue(AccelHub.denyContains("carliber:battery"));
        AccelHub.setDeny(null);
    }
}
