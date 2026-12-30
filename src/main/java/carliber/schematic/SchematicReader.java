package carliber.schematic;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import carliber.value.StorageData;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Schematica {@code .schematic}(SchematicAlpha)自读 + 材料清单(设计稿 doc/craft-design.md §9.2,P3c「A 形态」:
 * 不依赖 Schematica mod 在场,轮椅自己解析文件对账)。
 *
 * 格式(javap Schematica-1.12.6-GTNH {@code SchematicAlpha.readFromNBT},2026-12-28):gzip NBT;
 * {@code Materials="Alpha"};{@code Width/Length/Height}(short);{@code Blocks}(byte[],方块 id 低 8 位或 palette 索引);
 * {@code Data}(byte[],metadata);{@code AddBlocks}(byte[],可选,id 高位——GTNH fork 两种编码:每字节一个高位 / MCEdit
 * 半字节,原版按本地 cfg 选而非文件自描述,这里按长度判别 [INFERENCE]);{@code SchematicaMapping}(NBTTagCompound,
 * 方块注册名 → short palette id,可选;有则 Blocks 存 palette 索引);{@code TileEntities}(NBTTagList,FMP 部件在其中,
 * 首版不展开——只计数)。
 *
 * 两层:{@link #parse} 纯函数(NBT → 「方块 key@meta → 个数」,无注册表,可单测);{@link #resolve} 注册表层(方块 → ItemStack →
 * 账本 uid 聚合)。方块 → 物品:先 {@code Item.getItemFromBlock}(按数字 id,vanilla 对齐)再按注册名(mod 方块兜底),
 * + 少量 vanilla 特判(1.7.10 无子类覆写 getPickBlock,Forge 默认实现只做 id 对齐——javap 实证)。
 */
public final class SchematicReader {

    /** parse 结果:key = 方块注册名(有 SchematicaMapping)或 {@code #<id>}(无),后缀 {@code @meta};值 = 个数。 */
    public static final class Materials {
        public final LinkedHashMap<String, Long> counts = new LinkedHashMap<String, Long>();
        public int width;
        public int length;
        public int height;
        public int tiles;

        public int size() {
            return width * length * height;
        }
    }

    /** resolve 结果:uid → 需求(保序)+ 展示原型 + 跳过项(原因 → 个数)。 */
    public static final class Bill {
        public final LinkedHashMap<String, Long> need = new LinkedHashMap<String, Long>();
        public final LinkedHashMap<String, ItemStack> protos = new LinkedHashMap<String, ItemStack>();
        /** 解析不到 / 无物品(刷怪笼、传送门框架)/ 流体 / 双层植物上半 */
        public final LinkedHashMap<String, Integer> skipped = new LinkedHashMap<String, Integer>();
        public int tiles;
    }

    private SchematicReader() {}

    /** NBT → 清单(纯函数,无注册表)。Blocks 长度与尺寸不符时按较小者截断。 */
    public static Materials parse(NBTTagCompound nbt) {
        Materials m = new Materials();
        m.width = nbt.getShort("Width");
        m.length = nbt.getShort("Length");
        m.height = nbt.getShort("Height");
        byte[] blocks = nbt.getByteArray("Blocks");
        byte[] data = nbt.getByteArray("Data");
        byte[] add = nbt.getByteArray("AddBlocks");
        if (add.length == 0) add = nbt.getByteArray("Add"); // 旧式 MCEdit:每字节一个高位,与 schematicplus 同形
        if (nbt.hasKey("TileEntities")) m.tiles = nbt.getTagList("TileEntities", 10).tagCount(); // NBTTagList id=9,getTagList 的类型参数只是期望值
        int n = Math.min(blocks.length, m.size());
        if (data.length < n) throw new IllegalArgumentException("Data shorter than Blocks: " + data.length + " < " + n);
        HashMap<Short, String> palette = null;
        if (nbt.hasKey("SchematicaMapping", 10)) {
            palette = new HashMap<Short, String>();
            NBTTagCompound map = nbt.getCompoundTag("SchematicaMapping");
            for (Object o : map.func_150296_c()) {
                String name = (String) o;
                palette.put(Short.valueOf(map.getShort(name)), name);
            }
        }
        boolean perByte = add.length == n && n != 1; // schematicplus:每字节一个完整高位;否则 MCEdit 半字节
        for (int i = 0; i < n; i++) {
            int hi;
            if (perByte) {
                hi = add[i] & 0xFF;
            } else {
                hi = add.length > (i >> 1) ? (add[i >> 1] >> ((i & 1) << 2)) & 0x0F : 0;
            }
            int full = (hi << 8) | (blocks[i] & 0xFF);
            // 无 palette 时 id 0 = 空气;有 palette 时 0 是合法索引(除非 palette 没登记它)
            if (full == 0 && (palette == null || !palette.containsKey(Short.valueOf((short) 0)))) continue;
            String key = palette == null ? "#" + full : palette.get(Short.valueOf((short) full));
            if (key == null) key = "?palette" + full;
            if ("minecraft:air".equals(key)) continue;
            String k = key + "@" + (data[i] & 0x0F);
            Long prev = m.counts.get(k);
            m.counts.put(k, Long.valueOf((prev == null ? 0L : prev.longValue()) + 1L));
        }
        return m;
    }

    /** 清单 → 账本 uid 聚合(需注册表;dev / production 均可)。 */
    public static Bill resolve(Materials m) {
        Bill b = new Bill();
        b.tiles = m.tiles;
        for (Map.Entry<String, Long> e : m.counts.entrySet()) {
            String k = e.getKey();
            int at = k.lastIndexOf('@');
            int n = e.getValue().intValue();
            Block block = blockOf(k.substring(0, at));
            if (block == null || block == Blocks.air) {
                skip(b.skipped, "unknown " + k, n);
                continue;
            }
            ItemStack st = pick(block, Integer.parseInt(k.substring(at + 1)));
            if (st == null) {
                skip(b.skipped, "no item " + k, n);
                continue;
            }
            String uid = StorageData.uidOf(st);
            Long prev = b.need.get(uid);
            b.need.put(uid, Long.valueOf((prev == null ? 0L : prev.longValue()) + n));
            if (!b.protos.containsKey(uid)) b.protos.put(uid, st);
        }
        return b;
    }

    static Block blockOf(String key) {
        if (key.startsWith("#")) return Block.getBlockById(Integer.parseInt(key.substring(1)));
        return (Block) Block.blockRegistry.getObject(key);
    }

    /** 方块+meta → 对应物品(1 份);流体 / 无物品 / 双层植物上半 → null。 */
    static ItemStack pick(Block b, int meta) {
        Material mat = b.getMaterial();
        if (mat == Material.air || mat == Material.water || mat == Material.lava) return null;
        if (b == Blocks.double_plant && (meta & 8) != 0) return null; // 上半格随下半一起给
        int dmg = meta;
        Item it;
        if (b == Blocks.tallgrass) {
            it = Items.wheat_seeds;
        } else if (b == Blocks.unlit_redstone_torch) {
            it = Item.getItemFromBlock(Blocks.redstone_torch); // 红石火把是 ItemBlock,无 Items 静态字段
        } else if (b == Blocks.powered_repeater || b == Blocks.unpowered_repeater) {
            it = Items.repeater;
        } else if (b == Blocks.powered_comparator || b == Blocks.unpowered_comparator) {
            it = Items.comparator;
        } else if (b == Blocks.standing_sign || b == Blocks.wall_sign) {
            it = Items.sign;
        } else if (b == Blocks.redstone_wire) {
            it = Items.redstone;
        } else if (b == Blocks.tripwire) {
            it = Items.string;
        } else if (b == Blocks.cocoa) {
            it = Items.dye;
            dmg = 3;
        } else {
            if (b == Blocks.lit_pumpkin) b = Blocks.pumpkin;
            it = Item.getItemFromBlock(b); // 按数字 id(vanilla 方块 / 物品 id 对齐)
            if (it == null) {
                it = (Item) Item.itemRegistry.getObject(Block.blockRegistry.getNameForObject(b)); // mod 方块按注册名
            }
        }
        if (it == null) return null;
        if (!(it instanceof ItemBlock) || b == Blocks.bed || b == Blocks.skull) dmg = 0; // 非 ItemBlock 的 meta 不是物品 damage
        if (b == Blocks.double_plant) dmg = meta & 7;
        return new ItemStack(it, 1, dmg);
    }

    private static void skip(LinkedHashMap<String, Integer> m, String reason, int n) {
        Integer prev = m.get(reason);
        m.put(reason, Integer.valueOf((prev == null ? 0 : prev.intValue()) + n));
    }

    // ---------- 文件 ----------

    /** 服务端运行目录下的 schematics/(Schematica 客户端默认目录名;单人游戏两端同一目录,专用服务器需玩家自放文件)。 */
    public static File dir() {
        return new File(MinecraftServer.getServer().getFile("schematics"), "");
    }

    /** schematics/ 下的 .schematic 名(去扩展名,排序)。 */
    public static List<String> list() {
        String[] fs = dir().list();
        List<String> out = new ArrayList<String>();
        if (fs == null) return out;
        for (int i = 0; i < fs.length; i++) {
            if (fs[i].toLowerCase().endsWith(".schematic")) out.add(fs[i].substring(0, fs[i].length() - ".schematic".length()));
        }
        Collections.sort(out);
        return out;
    }

    /** 读 schematics/&lt;name&gt;.schematic(gzip NBT,格式必须 Alpha)。 */
    public static Materials read(String name) throws IOException {
        File f = new File(dir(), name + ".schematic");
        if (!f.isFile()) throw new IOException("no schematic: " + name);
        FileInputStream in = new FileInputStream(f);
        try {
            NBTTagCompound nbt = CompressedStreamTools.readCompressed(in);
            String fmt = nbt.getString("Materials");
            if (!"Alpha".equals(fmt)) throw new IOException("unsupported schematic format: " + fmt);
            return parse(nbt);
        } finally {
            in.close();
        }
    }

    /** 写 schematics/&lt;name&gt;.schematic(gzip NBT;smoke 造样例用,亦供后续上传包落盘)。 */
    public static void write(String name, NBTTagCompound nbt) throws IOException {
        File d = dir();
        if (!d.isDirectory() && !d.mkdirs()) throw new IOException("cannot create " + d);
        FileOutputStream out = new FileOutputStream(new File(d, name + ".schematic"));
        try {
            CompressedStreamTools.writeCompressed(nbt, out);
        } finally {
            out.close();
        }
    }

    /** 构造一份全同方块的 Alpha 样例(smoke 用):palette 映射 {注册名 → 0},Blocks 全 0,meta 全 0。 */
    public static NBTTagCompound sample(String blockName, int w, int l, int h) {
        int n = w * l * h;
        NBTTagCompound nbt = new NBTTagCompound();
        nbt.setString("Materials", "Alpha");
        nbt.setShort("Width", (short) w);
        nbt.setShort("Length", (short) l);
        nbt.setShort("Height", (short) h);
        nbt.setByteArray("Blocks", new byte[n]);
        nbt.setByteArray("Data", new byte[n]);
        NBTTagCompound map = new NBTTagCompound();
        map.setShort(blockName, (short) 0);
        nbt.setTag("SchematicaMapping", map);
        return nbt;
    }

    /** 便于日志的一行:尺寸 / 清单条数 / 跳过项。 */
    public static String summary(Materials m, Bill b) {
        return m.width + "x" + m.length + "x" + m.height + "=" + m.size() + ", " + b.need.size() + " item(s), skipped "
                + b.skipped + (m.tiles > 0 ? ", tile entities " + m.tiles + " (FMP parts not expanded)" : "");
    }
}
