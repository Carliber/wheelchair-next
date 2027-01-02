package carliber.value;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/** 加速黑名单的名单解析（纯字符串，不碰 World）：
 *  默认空、大小写/空白归一、注释与空行丢弃、null 不抛。
 *  （原先「自家能源方块永远禁加速」两条断言随 carliber:battery 删除 2026-12-30 移除。） */
public class AccelDenyTest {

    @Test
    public void emptyByDefault() {
        AccelHub.setDeny(null);
        assertFalse(AccelHub.denyContains("carliber:battery"));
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
}
