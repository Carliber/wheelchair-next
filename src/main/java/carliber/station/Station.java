package carliber.station;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

/**
 * 合成站元数据（design doc/virtual-machine-design.md §3）：一个 Recipe.system 对应哪台机器、
 * 解锁成本 = 控制器方块 ×1。控制器用「候选名」运行时反查 —— 支持注册名
 * （modid:name）与 unlocalized name（tile.xxx，即 lang 键去 .name），两种命名都试，
 * 避免把注册名硬编码进代码。
 *
 * V1 只列结构已实证的站（vanilla 3 + MMM 静态表 6）；其余 adapter 系统（TE/IC2/Mek/EIO/
 * Botania/TC/…）的控制器映射归 V2，见 doc/virtual-machine-scan.md。
 */
public final class Station {

    public final String id;        // 无空格 id（命令用，如 "mmm_darkitem"）
    public final String system;    // = Recipe.system
    public final String display;   // 显示名
    public final String[] blocks;  // 候选名（注册名或 unlocalized），第一个能解析到的即成本
    public final boolean multiBlock;

    Station(String id, String system, String display, String[] blocks, boolean multiBlock) {
        this.id = id;
        this.system = system;
        this.display = display;
        this.blocks = blocks;
        this.multiBlock = multiBlock;
    }

    public static final List<Station> ALL = build();

    private static List<Station> build() {
        List<Station> l = new ArrayList<Station>();
        l.add(new Station("workbench", "工作台", "工作台", new String[]{"minecraft:crafting_table", "tile.workbench"}, false));
        l.add(new Station("furnace", "熔炉", "熔炉", new String[]{"minecraft:furnace", "tile.furnace"}, false));
        l.add(new Station("brewing", "酿造台", "酿造台", new String[]{"minecraft:brewing_stand", "tile.brewingStand"}, false));
        // MMM（主打 mod）：三特殊合成台 + 暗魔法 + 石切 + 烹饪锅；javap/lang 实证见 virtual-machine-scan.md §3.6/§3.8
        l.add(new Station("mmm_darkitem", "MMM 暗能律令", "黑暗转换器（暗能律令）",
                new String[]{"tile.BlockTileEntityDarkItemMake", "BlockTileEntityDarkItemMake"}, false));
        l.add(new Station("mmm_bluesky", "MMM 苍穹铭刻", "苍穹铭刻台",
                new String[]{"tile.BlockTileEntityLaputaMain", "BlockTileEntityLaputaMain"}, false));
        l.add(new Station("mmm_ancient", "MMM 渊界终焉", "渊界终焉核心",
                new String[]{"tile.BlockTileEntityAncientEmpireCore", "BlockTileEntityAncientEmpireCore"}, false));
        l.add(new Station("mmm_laputa", "MMM 苍穹制作", "苍穹物品制作台",
                new String[]{"tile.BlockTileEntityLaputaMain", "BlockTileEntityLaputaMain"}, false));
        l.add(new Station("mmm_darkmagic", "MMM 暗魔法合成", "暗魔法合成台",
                new String[]{"tile.BlockTileEntityDarkMain", "BlockTileEntityDarkMain"}, false));
        l.add(new Station("mmm_stonecutter", "MMM 石切机", "石材切割机",
                new String[]{"tile.Stonecutter", "Stonecutter"}, false));
        l.add(new Station("mmm_pot", "MMM 烹饪锅", "烹饪锅",
                new String[]{"tile.MagicPot", "tile.MagicPot1", "tile.MagicPot2", "MagicPot"}, false));
        // MMM `List<ItemStack[]>` 表（各 NEI 处理器 javap 实证；方块名来自 mod lang）
        l.add(new Station("mmm_spinning", "MMM 纺车", "纺车", new String[]{"tile.BlockSpinningWheel"}, false));
        l.add(new Station("mmm_sewing", "MMM 织布机", "织布机", new String[]{"tile.BlockSpinningWheel"}, false));
        l.add(new Station("mmm_cookingtable", "MMM 烹饪台", "烹饪台",
                new String[]{"tile.BlockTileEntityCookingTable"}, false));
        l.add(new Station("mmm_injection", "MMM 魔力灌注", "魔力灌注核心",
                new String[]{"tile.BLOCKManaMetalInjection"}, false));
        // 法杖融合 / 魔法升级共用方块 `BlockMagicUpdates`（lang: tile.BlockMagicUpdates.name=法杖融合台）
        l.add(new Station("mmm_wand", "MMM 法杖融合", "法杖融合台", new String[]{"tile.BlockMagicUpdates"}, false));
        l.add(new Station("mmm_magicupdate", "MMM 魔法升级", "法杖融合台（升级）",
                new String[]{"tile.BlockMagicUpdates"}, false));
        // 酒桶三档（lang 实证）；产物 = ItemWine_brewing @ WineType.ordinal()
        l.add(new Station("mmm_wine", "MMM 酿酒桶", "酿酒桶",
                new String[]{"tile.BlockWineBarrel_0", "tile.BlockWineBarrel_1", "tile.BlockWineBarrel_2"}, false));
        // 铸造（铁砧/熔炉/磨石/焊接多台）：方块待核 -> 空 blocks = 动态站
        l.add(new Station("mmm_casting", "MMM 铸造", "铸造台", new String[0], false));
        // 共用 Block + meta 的机器（TE/IC2/Mek/TC）与多子类型方块（Botania 纯雏菊）暂不登记
        // -> 它们是动态站（免成本 + 明示），meta 精确映射归下一批。
        // 以下名字来自各 mod 的 lang key（去 .name），find() 走宽松归一 + 后缀匹配。
        // Botania（javap/lang 2026-12-30）：符文祭坛/精灵交易/魔力池/花药台
        l.add(new Station("botania_runealtar", "Botania 符文祭坛", "符文祭坛",
                new String[]{"tile.botania:runeAltar", "tile.runeAltar"}, false));
        l.add(new Station("botania_portal", "Botania 精灵交易", "精灵门（Elven Gateway Core）",
                new String[]{"tile.botania:alfheimPortal", "tile.alfheimPortal"}, true));
        l.add(new Station("botania_pool", "Botania 魔力池", "魔力池", new String[]{"tile.pool"}, false));
        l.add(new Station("botania_altar", "Botania 花药台", "花药台", new String[]{"tile.altar"}, false));
        // Avaritia（lang 实证）
        l.add(new Station("avaritia_extreme", "Avaritia 极端工作台", "极端工作台", new String[]{"tile.dire_crafting"}, false));
        l.add(new Station("avaritia_compressor", "Avaritia 中子压缩机", "中子压缩机", new String[]{"tile.neutronium_compressor"}, false));
        // Alfheim（lang 实证）
        l.add(new Station("alfheim_infuser", "Alfheim 魔力灌注器", "魔力灌注器", new String[]{"tile.alfheim:ManaInfuser"}, false));
        // AE2（lang 实证）
        l.add(new Station("ae2_inscriber", "AE2 压印器", "压印器", new String[]{"tile.appliedenergistics2.BlockInscriber"}, false));
        l.add(new Station("ae2_grinder", "AE2 磨具", "石英磨石", new String[]{"tile.appliedenergistics2.BlockGrinder"}, false));
        return l;
    }

    /** 按 system 名取站：静态表命中返回登记项，否则按 mod 规则动态构造（id = system 名，成本由
     *  {@link #controller()} 运行时解析）。Mek/MMM 通用机器这类 system 名是运行时生成的（机器名 121+19 个），
     *  静态表列不完，走这里。 */
    public static Station ofSystem(String system) {
        if (system == null) return null;
        for (int i = 0; i < ALL.size(); i++) {
            if (ALL.get(i).system.equals(system)) return ALL.get(i);
        }
        return new Station(system, system, system, new String[0], false);
    }

    /** 按 id 或 system 名查找（id 优先，命令用 id；中文 system 名兼容旧口径；都没有 → 动态站）。 */
    public static Station of(String key) {
        if (key == null) return null;
        for (int i = 0; i < ALL.size(); i++) {
            if (ALL.get(i).id.equals(key)) return ALL.get(i);
        }
        for (int i = 0; i < ALL.size(); i++) {
            if (ALL.get(i).system.equals(key)) return ALL.get(i);
        }
        return ofSystem(key);
    }

    /** 动态站（无静态方块名，且 blocks 空）。 */
    public boolean isDynamic() {
        return blocks.length == 0;
    }

    /** 运行时把候选名解析成方块物品；拿不到 null（调用方按「免成本解锁 + 明确告知」处理）。 */
    public ItemStack controller() {
        for (int i = 0; i < blocks.length; i++) {
            Block b = find(blocks[i]);
            if (b == null) continue;
            Item it = Item.getItemFromBlock(b);
            if (it == null) continue;
            return new ItemStack(it, 1);
        }
        return dynamicController(system);
    }

    /** 无静态方块名时的运行时解析（只认结构已实证的 mod）：MMM 通用机器 system = "MMM <TileName>"，
     *  `utils.TileEntityCore.tiles` 的元素 `BlockTileEntityBase` 本身就是 Block（javap 2026-12-30）+ public
     *  `TileName` 字段 → 按名字取方块物品，零手写。 */
    private static ItemStack dynamicController(String system) {
        if (system == null || !system.startsWith("MMM ")) return null;
        String tile = system.substring(4);
        try {
            Object tiles = Class.forName("project.studio.manametalmod.utils.TileEntityCore")
                    .getField("tiles").get(null);
            if (!(tiles instanceof java.util.List)) return null;
            for (Object blk : (java.util.List<?>) tiles) {
                if (!(blk instanceof Block)) continue;
                Object name = blk.getClass().getField("TileName").get(blk);
                if (!tile.equals(name)) continue;
                Item it = Item.getItemFromBlock((Block) blk);
                if (it != null) return new ItemStack(it, 1);
            }
        } catch (Throwable t) {
            // MMM 缺席 / 字段移位：退回免成本
        }
        return null;
    }

    /** 注册名（modid:name）优先；否则按 unlocalized name 全表扫。宽松归一（去 modid:/tile 前缀、点、
     *  下划线，小写）+ 后缀匹配：mod 的 lang key 常带 modid 前缀（GTNH 习惯
     *  `tile.appliedenergistics2.BlockInscriber`），而 {@code getUnlocalizedName()} 不带。 */
    private static Block find(String name) {
        Block b = Block.getBlockFromName(name);
        if (b != null) return b;
        String want = normalize(name);
        if (want.length() < 4) return null;
        for (Object o : Block.blockRegistry) {
            if (!(o instanceof Block)) continue;
            Block x = (Block) o;
            String got = normalize(x.getUnlocalizedName());
            if (got.length() >= 4 && (got.equals(want) || got.endsWith(want) || want.endsWith(got))) return x;
        }
        return null;
    }

    private static String normalize(String n) {
        if (n == null) return "";
        String s = n.toLowerCase();
        int c = s.lastIndexOf(':');
        if (c >= 0) s = s.substring(c + 1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')) sb.append(ch);
        }
        String r = sb.toString();
        return r.startsWith("tile") ? r.substring(4) : r;
    }
}
