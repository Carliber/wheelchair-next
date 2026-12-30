package carliber.schematic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import org.junit.Test;

/** SchematicReader.parse 纯函数(无注册表):palette / 数字 id / AddBlocks 两种编码 / 空气 / 截断 / 缺映射 / TE 计数。 */
public class SchematicReaderTest {

    private static NBTTagCompound alpha(byte[] blocks, byte[] data, int w, int l, int h) {
        NBTTagCompound nbt = new NBTTagCompound();
        nbt.setString("Materials", "Alpha");
        nbt.setShort("Width", (short) w);
        nbt.setShort("Length", (short) l);
        nbt.setShort("Height", (short) h);
        nbt.setByteArray("Blocks", blocks);
        nbt.setByteArray("Data", data);
        return nbt;
    }

    @Test
    public void paletteSampleCountsEveryBlock() {
        SchematicReader.Materials m = SchematicReader.parse(SchematicReader.sample("minecraft:stonebrick", 3, 3, 3));
        assertEquals(3, m.width);
        assertEquals(27, m.size());
        assertEquals(1, m.counts.size());
        assertEquals(27L, m.counts.get("minecraft:stonebrick@0").longValue());
    }

    @Test
    public void numericIdsWithoutPaletteGroupByMetaAndSkipAir() {
        NBTTagCompound nbt = alpha(new byte[]{1, 1, 2, 0}, new byte[]{0, 1, 0, 0}, 2, 2, 1);
        SchematicReader.Materials m = SchematicReader.parse(nbt);
        assertEquals(3, m.counts.size());
        assertEquals(1L, m.counts.get("#1@0").longValue());
        assertEquals(1L, m.counts.get("#1@1").longValue());
        assertEquals(1L, m.counts.get("#2@0").longValue());
        assertTrue(m.counts.containsKey("#2@0") && !m.counts.containsKey("#0@0"));
    }

    @Test
    public void addBlocksDecodeNibbleAndPerByte() {
        byte[] ones = {1, 1, 1, 1};
        // MCEdit 半字节:长度 ⌈n/2⌉ = 2 → [0x21] = 低半字节 1、高半字节 2
        NBTTagCompound n1 = alpha(ones, new byte[4], 4, 1, 1);
        n1.setByteArray("AddBlocks", new byte[]{0x21});
        SchematicReader.Materials nib = SchematicReader.parse(n1);
        assertEquals(1L, nib.counts.get("#257@0").longValue()); // 0x101
        assertEquals(1L, nib.counts.get("#513@0").longValue()); // 0x201
        assertEquals(2L, nib.counts.get("#1@0").longValue()); // 后两个高位半字节为 0
        // schematicplus 每字节:长度 = n → 高位依次 1,2,3,4
        NBTTagCompound n2 = alpha(ones, new byte[4], 4, 1, 1);
        n2.setByteArray("AddBlocks", new byte[]{1, 2, 3, 4});
        SchematicReader.Materials per = SchematicReader.parse(n2);
        assertEquals(4, per.counts.size());
        assertEquals(1L, per.counts.get("#1025@0").longValue()); // 0x401
        assertEquals(1L, per.counts.get("#257@0").longValue()); // 0x101
    }

    @Test
    public void blocksLongerThanSizeAreTruncated() {
        SchematicReader.Materials m = SchematicReader.parse(alpha(new byte[]{1, 1, 1}, new byte[3], 1, 1, 1));
        assertEquals(1L, m.counts.get("#1@0").longValue());
    }

    @Test
    public void missingPaletteEntryIsFlagged() {
        NBTTagCompound nbt = SchematicReader.sample("a:b", 2, 1, 1);
        byte[] blocks = nbt.getByteArray("Blocks");
        blocks[1] = 5;
        nbt.setByteArray("Blocks", blocks);
        SchematicReader.Materials m = SchematicReader.parse(nbt);
        assertEquals(1L, m.counts.get("a:b@0").longValue());
        assertEquals(1L, m.counts.get("?palette5@0").longValue());
    }

    @Test
    public void tileEntitiesAreCountedNotExpanded() {
        NBTTagCompound nbt = SchematicReader.sample("a:b", 1, 1, 1);
        NBTTagList list = new NBTTagList();
        list.appendTag(new NBTTagCompound());
        list.appendTag(new NBTTagCompound());
        nbt.setTag("TileEntities", list);
        assertEquals(2, SchematicReader.parse(nbt).tiles);
    }
}
