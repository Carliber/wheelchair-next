package carliber.cheat;

import carliber.CarliberMod;
import cpw.mods.fml.common.IWorldGenerator;
import cpw.mods.fml.common.registry.GameRegistry;
import net.minecraft.world.World;
import net.minecraft.world.gen.MapGenBase;
import net.minecraft.world.gen.feature.WorldGenDungeons;
import net.minecraft.world.gen.structure.MapGenMineshaft;
import net.minecraft.world.gen.structure.MapGenScatteredFeature;
import net.minecraft.world.gen.structure.MapGenStronghold;
import net.minecraft.world.gen.structure.MapGenStructure;
import net.minecraft.world.gen.structure.MapGenVillage;
import net.minecraft.world.gen.structure.StructureBoundingBox;
import net.minecraft.world.gen.structure.StructureStart;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.Random;

/**
 * 作弊功能：现场召唤原版遗迹（/carliber cheat structure &lt;type&gt; [x z]），默认关闭，
 * carliber.cfg [cheat] structure=true 才开。
 *
 * 1.7.10 没有统一 structure 注册表：村庄/矿洞/要塞/神庙-女巫屋都是 MapGenStructure 子类，
 * protected getStructureStart(cx, cz) 只依赖 worldObj + rand 构造 StructureStart（原版
 * canSpawnStructureAtCoords 的概率/群系判定在 generateStructuresInChunk 路径上，这里绕开），
 * 再 StructureStart.generateStructure(world, rand, box) 写进世界。地牢是独立 WorldGenDungeons.generate。
 *
 * 反射只找 getStructureStart（MCP 名 / 生产 SRG func_75049_b）与 MapGenBase 的 worldObj/rand
 * 字段（SRG field_75039_c / field_75038_b）；StructureStart 的公开方法走正常编译引用（reobf 映射）。
 */
public final class StructureSummon {

    public static final String[] TYPES = {"village", "mineshaft", "stronghold", "scattered", "dungeon"};

    private StructureSummon() {}

    /** 结果文本（命令回执）；失败以 disabled/unknown/no/failed 开头。 */
    public static String summon(World world, String type, int x, int z) {
        if (!CarliberMod.cheatStructure)
            return "disabled: set [cheat] structure=true in carliber.cfg";
        if (world == null || world.isRemote) return "server side only";
        String t = type == null ? "" : type.toLowerCase();
        if (!t.equals("village") && !t.equals("mineshaft") && !t.equals("stronghold")
                && !t.equals("scattered") && !t.equals("temple") && !t.equals("witch") && !t.equals("dungeon"))
            return "unknown type '" + type + "', types=" + Arrays.toString(TYPES);
        int cx = x >> 4;
        int cz = z >> 4;
        try {
            world.getChunkProvider().provideChunk(cx, cz); // terrain first: Start reads biome/height
            if (t.equals("dungeon")) return dungeon(world, x, z);
            MapGenStructure gen;
            if (t.equals("village")) gen = new MapGenVillage();
            else if (t.equals("mineshaft")) gen = new MapGenMineshaft();
            else if (t.equals("stronghold")) gen = new MapGenStronghold();
            else gen = new MapGenScatteredFeature(); // temple/witch/scattered
            Random rand = new Random(world.getSeed() ^ ((long) cx * 341873128712L) ^ ((long) cz * 132897987541L));
            setField(gen, "worldObj", "field_75039_c", world);
            setField(gen, "rand", "field_75038_b", rand);
            Method m = findStructureStart(gen.getClass());
            m.setAccessible(true);
            StructureStart start = (StructureStart) m.invoke(gen, Integer.valueOf(cx), Integer.valueOf(cz));
            if (start == null) return "no start for " + t + " @ chunk " + cx + "," + cz;
            LinkedList comps = start.getComponents();
            int n = comps == null ? 0 : comps.size();
            if (n <= 0)
                return "no components for " + t + " @ chunk " + cx + "," + cz + " (biome not eligible?)";
            StructureBoundingBox box = start.getBoundingBox();
            start.generateStructure(world, rand, box);
            return "structure " + t + " @ chunk " + cx + "," + cz + ": components=" + n
                    + " box=" + box.minX + "," + box.minY + "," + box.minZ
                    + ".." + box.maxX + "," + box.maxY + "," + box.maxZ;
        } catch (Throwable e) {
            Throwable c = e;
            if (c instanceof InvocationTargetException && ((InvocationTargetException) c).getCause() != null)
                c = ((InvocationTargetException) c).getCause();
            return "failed " + t + " @ chunk " + cx + "," + cz + ": " + c;
        }
    }

    /** RC（RecurrentComplex）已注册结构名（排序）；类缺席返回 null。 */
    public static List<String> recNames() {
        try {
            Class<?> reg = Class.forName("ivorius.reccomplex.structures.StructureRegistry");
            Object inst = reg.getField("INSTANCE").get(null);
            Object names = reg.getMethod("getAllStructureNames").invoke(inst);
            if (names instanceof java.util.Set) {
                List<String> out = new ArrayList<String>();
                for (Object o : (java.util.Set) names) if (o != null) out.add(o.toString());
                java.util.Collections.sort(out);
                return out;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /** 走 RC 自带的 gen 命令处理器（ICommand.processCommand，权限由 carliber 命令层的 op2 沙管）生成 RC 结构；name 为 random/* 按坐标种子选一个。 */
    public static String summonRec(World world, net.minecraft.command.ICommandSender sender, String name, int x, int z) {
        if (!CarliberMod.cheatStructure)
            return "disabled: set [cheat] structure=true in carliber.cfg";
        if (world == null || world.isRemote) return "server side only";
        List<String> names = recNames();
        if (names == null) return "RecurrentComplex not installed";
        if (names.isEmpty()) return "no RC structures registered";
        String actual = name == null ? "" : name;
        if (actual.length() == 0 || actual.equalsIgnoreCase("random") || actual.equals("*")) {
            actual = names.get(new Random(world.getSeed() ^ ((long) x * 341873128712L) ^ ((long) z * 132897987541L)).nextInt(names.size()));
        } else if (!names.contains(actual)) {
            String found = null;
            for (int i = 0; i < names.size(); i++)
                if (names.get(i).equalsIgnoreCase(actual)) { found = names.get(i); break; }
            if (found == null) return "no RC structure '" + actual + "' (try: cheat structure rec list)";
            actual = found;
        }
        net.minecraft.command.ICommand gen = null;
        try {
            java.util.Map cmds = net.minecraft.server.MinecraftServer.getServer().getCommandManager().getCommands();
            java.util.Iterator it = cmds.values().iterator();
            while (it.hasNext()) {
                Object o = it.next();
                if (o != null && o.getClass().getName().equals("ivorius.reccomplex.commands.CommandGenerateStructure")) {
                    gen = (net.minecraft.command.ICommand) o;
                    break;
                }
            }
        } catch (Throwable ignored) { }
        if (gen == null) return "RC gen command not registered";
        long before = regionHash(world, x >> 4, z >> 4);
        try {
            gen.processCommand(sender, new String[]{actual, Integer.toString(x), Integer.toString(z)});
        } catch (Throwable t) {
            Throwable c = t;
            if (c instanceof InvocationTargetException && ((InvocationTargetException) c).getCause() != null)
                c = ((InvocationTargetException) c).getCause();
            return "failed RC gen " + actual + ": " + c;
        }
        boolean changed = regionHash(world, x >> 4, z >> 4) != before;
        return "RC structure " + actual + " @ " + x + "," + z + (changed ? ": changed" : ": no change");
    }

    /** 已注册 mod 世界生成器（GameRegistry.sortedGeneratorList，权重升序；首次访问按需 computeSortedGeneratorList）。 */
    public static List<String> listMods() {
        List<String> out = new ArrayList<String>();
        List gens = modGenerators();
        if (gens.isEmpty()) {
            out.add("mod generators: none registered");
            return out;
        }
        out.add("mod generators(" + gens.size() + "):");
        for (int i = 0; i < gens.size(); i++) {
            Object g = gens.get(i);
            out.add("  " + i + ") " + (g == null ? "null" : g.getClass().getName()));
        }
        return out;
    }

    /** 按序号或类名片段选一个已注册 mod 生成器（原版 Forge chunkSeed 种子算法，失败换 salt 重试）。 */
    public static String summonMod(World world, String selector, int x, int z) {
        if (!CarliberMod.cheatStructure)
            return "disabled: set [cheat] structure=true in carliber.cfg";
        if (world == null || world.isRemote) return "server side only";
        List gens = modGenerators();
        if (gens.isEmpty()) return "no mod generators registered";
        if (selector == null || selector.length() == 0)
            return "usage: cheat structure mod <index|class-substring> [x z]";
        int sel = -1;
        try { sel = Integer.parseInt(selector); } catch (NumberFormatException ignored) { }
        int idx = -1;
        if (sel >= 0 && sel < gens.size()) idx = sel;
        if (idx < 0) {
            String want = selector.toLowerCase();
            for (int i = 0; i < gens.size(); i++) {
                Object g = gens.get(i);
                if (g != null && g.getClass().getName().toLowerCase().indexOf(want) >= 0) { idx = i; break; }
            }
        }
        if (idx < 0) return "no generator matches '" + selector + "' (try: cheat structure list)";
        Object g = gens.get(idx);
        if (!(g instanceof IWorldGenerator)) return "not a world generator: " + g;
        IWorldGenerator gen = (IWorldGenerator) g;
        int cx = x >> 4;
        int cz = z >> 4;
        try {
            world.getChunkProvider().provideChunk(cx, cz);
            long seed = world.getSeed();
            Random sr = new Random(seed);
            long k = sr.nextLong() >>> 3;
            long l = sr.nextLong() >>> 3;
            long chunkSeed = k * (long) cx + l * (long) cz ^ seed;
            long before = regionHash(world, cx, cz);
            int tries = 24;
            for (int t = 0; t < tries; t++) {
                Random rand = new Random(chunkSeed + (long) t * 0x9E3779B97F4A7C15L);
                gen.generate(rand, cx, cz, world, world.getChunkProvider(), world.getChunkProvider());
                if (regionHash(world, cx, cz) != before)
                    return "mod structure " + gen.getClass().getName() + " @ chunk " + cx + "," + cz
                            + ": changed on try " + (t + 1) + "/" + tries;
            }
            return "no change from " + gen.getClass().getName() + " @ chunk " + cx + "," + cz + " after "
                    + tries + " seeds (mod's own chance/biome conditions)";
        } catch (Throwable e) {
            return "failed " + gen.getClass().getName() + " @ chunk " + cx + "," + cz + ": " + e;
        }
    }

    /** Forge 的 GameRegistry.sortedGeneratorList（按权重排好）；未初始化时反射 computeSortedGeneratorList。 */
    private static List modGenerators() {
        try {
            Field f = GameRegistry.class.getDeclaredField("sortedGeneratorList");
            f.setAccessible(true);
            Object v = f.get(null);
            if (v == null) {
                Method m = GameRegistry.class.getDeclaredMethod("computeSortedGeneratorList");
                m.setAccessible(true);
                m.invoke(null);
                v = f.get(null);
            }
            if (v instanceof List) return (List) v;
        } catch (Throwable ignored) { }
        return new ArrayList();
    }

    /** 3x3 区块全部 ExtendedBlockStorage 的低 8 位 id + 高位移位 nibble 的哈希（检测生成器是否改动世界）。 */
    private static long regionHash(World world, int ccx, int ccz) {
        long h = 1125899906842597L;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                net.minecraft.world.chunk.Chunk c = world.getChunkFromChunkCoords(ccx + dx, ccz + dz);
                if (c == null) continue;
                net.minecraft.world.chunk.storage.ExtendedBlockStorage[] arr = c.getBlockStorageArray();
                for (int i = 0; i < arr.length; i++) {
                    net.minecraft.world.chunk.storage.ExtendedBlockStorage s = arr[i];
                    if (s == null) continue;
                    byte[] lsb = s.getBlockLSBArray();
                    for (int j = 0; j < lsb.length; j++) h = h * 31L + (lsb[j] & 0xFF);
                    net.minecraft.world.chunk.NibbleArray msb = s.getBlockMSBArray();
                    if (msb != null) {
                        byte[] md = msb.data;
                        for (int j = 0; j < md.length; j++) h = h * 31L + (md[j] & 0xFF);
                    }
                }
            }
        }
        return h;
    }

    /** 地牢：WorldGenDungeons.generate 现场放一间（随机 y 在表下，需石/土包围）。 */
    private static String dungeon(World world, int x, int z) {
        Random rand = new Random(world.getSeed() ^ ((long) x * 341873128712L) ^ ((long) z * 132897987541L));
        int top = world.getHeightValue(x, z);
        for (int i = 0; i < 12; i++) {
            int y = top - 4 - rand.nextInt(20);
            if (y < 1) break;
            if (new WorldGenDungeons().generate(world, rand, x, y, z))
                return "structure dungeon @ " + x + "," + y + "," + z + ": components=1";
            rand.nextInt(); // advance even on miss so retries differ
        }
        return "failed dungeon @ " + x + "," + z + " (no solid surround)";
    }

    private static Method findStructureStart(Class<?> k) throws NoSuchMethodException {
        try {
            return k.getDeclaredMethod("getStructureStart", int.class, int.class);
        } catch (NoSuchMethodException e) {
            return k.getDeclaredMethod("func_75049_b", int.class, int.class); // production SRG
        }
    }

    private static void setField(Object target, String mcpName, String srgName, Object value) throws Exception {
        Field f;
        try {
            f = MapGenBase.class.getDeclaredField(mcpName);
        } catch (NoSuchFieldException e) {
            f = MapGenBase.class.getDeclaredField(srgName); // production SRG
        }
        f.setAccessible(true);
        f.set(target, value);
    }
}
