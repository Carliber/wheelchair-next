package carliber.value;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import net.minecraft.nbt.NBTTagCompound;
import org.junit.Test;

/** 撤销快照纯数据层（不碰 World/Block registry）：NBT 往返、限额钳制、infoText、空快照保护。 */
public class UndoHubTest {

    @Test
    public void nbtRoundtripKeepsRecordsAndDrops() {
        UndoHub hub = new UndoHub("t_undo_a");
        hub.begin("挖空", "tester");
        UndoHub.Rec r = new UndoHub.Rec();
        r.kind = UndoHub.KIND_CLEAR;
        r.dim = 0; r.x = 10; r.y = 64; r.z = -5;
        r.block = "minecraft:stone"; r.meta = 0;
        r.xp = 5;
        r.out.put("minecraft:cobblestone@0", Long.valueOf(3L));
        hub.recs.add(r);
        UndoHub.Rec f = new UndoHub.Rec();
        f.kind = UndoHub.KIND_FILL;
        f.dim = 0; f.x = 10; f.y = 63; f.z = -5;
        f.block = "minecraft:water"; f.meta = 0;
        hub.recs.add(f);

        NBTTagCompound nbt = new NBTTagCompound();
        hub.writeToNBT(nbt);

        UndoHub back = new UndoHub("t_undo_a");
        back.readFromNBT(nbt);
        assertEquals("挖空", back.label);
        assertEquals("tester", back.who);
        assertFalse(back.incomplete);
        assertEquals(2, back.recs.size());
        assertEquals(1, back.clearCount());
        assertEquals(1, back.fillCount());
        UndoHub.Rec br = back.recs.get(0);
        assertEquals("minecraft:stone", br.block);
        assertEquals(5, br.xp);
        assertEquals(Long.valueOf(3L), br.out.get("minecraft:cobblestone@0"));
        assertEquals("minecraft:water", back.recs.get(1).block);
    }

    @Test
    public void maxBlocksClamped() {
        try {
            UndoHub.setMaxBlocks(1);
            assertEquals(64, UndoHub.getMaxBlocks());
            UndoHub.setMaxBlocks(Integer.MAX_VALUE);
            assertEquals(65536, UndoHub.getMaxBlocks());
            UndoHub.setMaxBlocks(4096);
            assertEquals(4096, UndoHub.getMaxBlocks());
        } finally {
            UndoHub.setMaxBlocks(4096);
        }
    }

    @Test
    public void emptyStateAndNullGuards() {
        UndoHub hub = new UndoHub("t_undo_b");
        assertEquals("undo: no snapshot", hub.infoText());
        assertEquals("undo: nothing to undo", hub.undo(null, null));
        hub.begin("整地", "x");
        assertTrue(hub.infoText().indexOf("整地") >= 0);
        assertNull(hub.addClear(0, 0, 0, 0, null, 0));
        assertNull(hub.addFill(0, 0, 0, 0, null, 0));
        hub.recordDrop(null, "u", 1); // 不抛
        hub.recordXp(null, 1);
    }

    @Test
    public void incompleteBlocksUndo() {
        UndoHub hub = new UndoHub("t_undo_c");
        hub.begin("挖空", "x");
        hub.recs.add(new UndoHub.Rec());
        hub.incomplete = true;
        assertTrue(hub.infoText().indexOf("INCOMPLETE") >= 0);
        assertTrue(hub.undo(null, null).startsWith("undo: refused"));
    }
}
