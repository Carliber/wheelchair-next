package carliber.value;

import net.minecraft.block.Block;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import net.minecraft.world.WorldSavedData;
import net.minecraftforge.common.DimensionManager;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 挖空/整地撤销快照 (T555): 全局单份 WorldSavedData (overworld perWorldStorage,
 * AccelHub law)。永远只保留最近一次「挖空」(手杖 mode 2) 或「整地」(top mode 3)
 * 的改动: 每块被清掉的方块 (注册名+meta) + 实际进存储的产物 uid 计数 + xp,
 * 以及整地填土前该位置的原方块 (air/water)。限额 undo.maxBlocks (默认 4096):
 * 超过后置 incomplete, 撤销拒绝 (不半还原/不吞产物)。
 *
 * undo 是「全或不做」: 先检查存储够不够扣回全部产物 (含 xp)、所有维度世界已
 * 加载、所有方块注册名可解析 —— 任一不满足就拒绝且世界/存储零改动; 全部通过
 * 才扣产物 → 还原方块 → 清空快照 (一次性, 防重复刷)。
 * 产物按「实际进存储的量」记 (deposit 失败掉地上的不记也不扣)。
 */
public final class UndoHub extends WorldSavedData {

    public static final String KEY = "carliber.undo";
    public static final int KIND_CLEAR = 0, KIND_FILL = 1;
    private static int maxBlocks = 4096;

    public static void setMaxBlocks(int n) {
        maxBlocks = Math.max(64, Math.min(65536, n));
    }

    public static int getMaxBlocks() { return maxBlocks; }

    /** 一条改动记录 */
    public static final class Rec {
        public int kind, dim, x, y, z, meta;
        /** clear: 被挖掉的方块; fill: 填土前原方块 */
        public String block;
        /** clear: 实际进存储的 xp 总数 */
        public int xp;
        /** clear: uid -> 实际进存储的数量（deposit 成功的部分） */
        public LinkedHashMap<String, Long> out = new LinkedHashMap<String, Long>();
    }

    public String label, who;
    public long stamp;
    /** 记录数超过 maxBlocks（快照不全）→ 撤销拒绝 */
    public boolean incomplete;
    public final ArrayList<Rec> recs = new ArrayList<Rec>();

    public UndoHub(String key) {
        super(key);
    }

    public static UndoHub get() {
        World w0 = DimensionManager.getWorld(0);
        if (w0 == null) return null;
        UndoHub h = (UndoHub) w0.perWorldStorage.loadData(UndoHub.class, KEY);
        if (h == null) {
            h = new UndoHub(KEY);
            w0.perWorldStorage.setData(KEY, h);
        }
        return h;
    }

    /** 开始一次新快照（替换上一条） */
    public void begin(String label, String who) {
        recs.clear();
        this.label = label;
        this.who = who;
        this.stamp = System.currentTimeMillis();
        this.incomplete = false;
        markDirty();
    }

    private boolean room() {
        if (recs.size() >= maxBlocks) {
            if (!incomplete) { incomplete = true; markDirty(); }
            return false;
        }
        return true;
    }

    /** 记一块被清掉的方块（挖之前调用）; null = 超限/无法记录 */
    public Rec addClear(int dim, int x, int y, int z, Block b, int meta) {
        if (b == null || !room()) return null;
        String name = Block.blockRegistry.getNameForObject(b);
        if (name == null) return null;
        Rec r = new Rec();
        r.kind = KIND_CLEAR; r.dim = dim; r.x = x; r.y = y; r.z = z;
        r.block = name; r.meta = meta;
        recs.add(r);
        markDirty();
        return r;
    }

    /** 记整地填土前的原方块（填之前调用） */
    public Rec addFill(int dim, int x, int y, int z, Block oldB, int oldMeta) {
        if (oldB == null || !room()) return null;
        String name = Block.blockRegistry.getNameForObject(oldB);
        if (name == null) return null;
        Rec r = new Rec();
        r.kind = KIND_FILL; r.dim = dim; r.x = x; r.y = y; r.z = z;
        r.block = name; r.meta = oldMeta;
        recs.add(r);
        markDirty();
        return r;
    }

    public void recordDrop(Rec r, String uid, long n) {
        if (r == null || uid == null || n <= 0) return;
        Long cur = r.out.get(uid);
        r.out.put(uid, Long.valueOf((cur == null ? 0L : cur.longValue()) + n));
        markDirty();
    }

    public void recordXp(Rec r, int xp) {
        if (r == null || xp <= 0) return;
        r.xp += xp;
        markDirty();
    }

    public int clearCount() {
        int c = 0;
        for (int i = 0; i < recs.size(); i++) if (recs.get(i).kind == KIND_CLEAR) c++;
        return c;
    }

    public int fillCount() {
        int c = 0;
        for (int i = 0; i < recs.size(); i++) if (recs.get(i).kind == KIND_FILL) c++;
        return c;
    }

    public String infoText() {
        if (recs.isEmpty() && (label == null || label.length() == 0)) return "undo: no snapshot";
        String s = "undo snapshot: " + label + " by " + who
                + " | clear=" + clearCount() + " fill=" + fillCount();
        if (incomplete) s += " INCOMPLETE (cap " + maxBlocks + " reached -> undo disabled)";
        return s;
    }

    /** 扣回全部产物并还原方块（全或不做）; 返回给玩家/日志的结果文本 */
    public String undo(StorageData st, MinecraftServer srv) {
        if (recs.isEmpty()) return "undo: nothing to undo";
        if (incomplete) return "undo: refused - snapshot incomplete (record cap " + maxBlocks + " reached)";
        if (st == null) return "undo: refused - no storage";

        // 1) 产物需求汇总 (uid -> 总扣回量, xp 累计)
        LinkedHashMap<String, Long> need = new LinkedHashMap<String, Long>();
        long needXp = 0;
        for (int i = 0; i < recs.size(); i++) {
            Rec r = recs.get(i);
            if (r.kind != KIND_CLEAR) continue;
            needXp += r.xp;
            for (Iterator<Map.Entry<String, Long>> it = r.out.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<String, Long> e = it.next();
                Long cur = need.get(e.getKey());
                need.put(e.getKey(), Long.valueOf((cur == null ? 0L : cur.longValue()) + e.getValue().longValue()));
            }
        }

        // 2) 全有才动: 存储 / 世界已加载 / 方块名可解析
        ArrayList<String> problems = new ArrayList<String>();
        int shortTypes = 0;
        for (Iterator<Map.Entry<String, Long>> it = need.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Long> e = it.next();
            long have = st.count(e.getKey());
            if (have < e.getValue().longValue()) {
                shortTypes++;
                if (problems.size() < 4) {
                    problems.add(e.getKey() + " need " + e.getValue() + " have " + have);
                }
            }
        }
        if (needXp > 0 && st.countRes("xp") < needXp) {
            problems.add("xp need " + needXp + " have " + st.countRes("xp"));
        }
        for (int i = 0; i < recs.size(); i++) {
            Rec r = recs.get(i);
            if (DimensionManager.getWorld(r.dim) == null) {
                problems.add("dim " + r.dim + " not loaded");
                break;
            }
        }
        for (int i = 0; i < recs.size(); i++) {
            Rec r = recs.get(i);
            if (Block.getBlockFromName(r.block) == null) {
                if (problems.size() < 8) problems.add("unknown block " + r.block);
            }
        }
        if (!problems.isEmpty()) {
            StringBuilder sb = new StringBuilder("undo: refused - ");
            for (int i = 0; i < problems.size(); i++) {
                if (i > 0) sb.append("; ");
                sb.append(problems.get(i));
            }
            if (shortTypes > 4) sb.append("; ... (").append(shortTypes).append(" short item types)");
            return sb.toString();
        }

        // 3) 扣回产物（存储已检查够，withdraw 会全扣；INF/journey 短路属既有语义）
        long deducted = 0;
        for (Iterator<Map.Entry<String, Long>> it = need.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Long> e = it.next();
            deducted += st.withdraw(e.getKey(), e.getValue().longValue());
        }
        if (needXp > 0) st.takeRes("xp", needXp);

        // 4) 还原方块
        int restored = 0, fills = 0;
        for (int i = 0; i < recs.size(); i++) {
            Rec r = recs.get(i);
            World w = DimensionManager.getWorld(r.dim);
            Block b = Block.getBlockFromName(r.block);
            if (w == null || b == null) continue; // checked above; paranoia
            w.setBlock(r.x, r.y, r.z, b, r.meta, 3);
            if (r.kind == KIND_FILL) fills++; else restored++;
        }

        // 5) 快照一次性消费
        String lab = label;
        recs.clear();
        incomplete = false;
        label = null; who = null; stamp = 0L;
        markDirty();
        return "undo (" + lab + "): restored " + restored + " block(s), reverted " + fills
                + " fill(s), deducted " + deducted + " item(s) in " + need.size() + " type(s)"
                + (needXp > 0 ? ", xp " + needXp : "");
    }

    // ---------------- NBT ----------------

    @Override
    public void readFromNBT(NBTTagCompound nbt) {
        label = nbt.getString("label");
        who = nbt.getString("who");
        stamp = nbt.getLong("stamp");
        incomplete = nbt.getBoolean("incomplete");
        recs.clear();
        NBTTagList l = nbt.getTagList("recs", 10);
        for (int i = 0; i < l.tagCount(); i++) {
            NBTTagCompound t = l.getCompoundTagAt(i);
            Rec r = new Rec();
            r.kind = t.getByte("k");
            r.dim = t.getInteger("dim");
            r.x = t.getInteger("x"); r.y = t.getInteger("y"); r.z = t.getInteger("z");
            r.block = t.getString("b");
            r.meta = t.getInteger("m");
            r.xp = t.getInteger("xp");
            NBTTagList ol = t.getTagList("out", 10);
            for (int j = 0; j < ol.tagCount(); j++) {
                NBTTagCompound ot = ol.getCompoundTagAt(j);
                r.out.put(ot.getString("u"), Long.valueOf(ot.getLong("n")));
            }
            recs.add(r);
        }
    }

    @Override
    public void writeToNBT(NBTTagCompound nbt) {
        nbt.setString("label", label == null ? "" : label);
        nbt.setString("who", who == null ? "" : who);
        nbt.setLong("stamp", stamp);
        nbt.setBoolean("incomplete", incomplete);
        NBTTagList l = new NBTTagList();
        for (int i = 0; i < recs.size(); i++) {
            Rec r = recs.get(i);
            NBTTagCompound t = new NBTTagCompound();
            t.setByte("k", (byte) r.kind);
            t.setInteger("dim", r.dim);
            t.setInteger("x", r.x); t.setInteger("y", r.y); t.setInteger("z", r.z);
            t.setString("b", r.block == null ? "" : r.block);
            t.setInteger("m", r.meta);
            t.setInteger("xp", r.xp);
            if (!r.out.isEmpty()) {
                NBTTagList ol = new NBTTagList();
                for (Iterator<Map.Entry<String, Long>> it = r.out.entrySet().iterator(); it.hasNext(); ) {
                    Map.Entry<String, Long> e = it.next();
                    NBTTagCompound ot = new NBTTagCompound();
                    ot.setString("u", e.getKey());
                    ot.setLong("n", e.getValue().longValue());
                    ol.appendTag(ot);
                }
                t.setTag("out", ol);
            }
            l.appendTag(t);
        }
        nbt.setTag("recs", l);
    }
}
