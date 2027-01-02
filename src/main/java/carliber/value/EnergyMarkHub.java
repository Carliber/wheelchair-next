package carliber.value;

import java.util.ArrayList;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.WorldSavedData;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.ForgeDirection;

/**
 * Energy mark hub (能源标记): the list of marked energy machines + the transfer
 * engine. GLOBAL per save (stored on the overworld's perWorldStorage — marks
 * from other dims all live in one list, the pool ledger is per-save too).
 *
 * mark semantics (user call 2026-10-25):
 *  - store (存, GREEN): machine → pool. RF provider: extractEnergy (real pull);
 *    EU source: getOfferedEnergy + drawEnergy, ×euToRf into the ledger.
 *  - take (取, RED): pool → machine, adaptive ramp (32 RF start, doubled up to
 *    what the machine actually accepted — the battery law; packet voltage is
 *    then never more than an amount already proven safe, no explosions).
 *  - direction toggle ONLY via staff Shift+right-click on the machine; the
 *    energy GUI is read-only + [X] unmark.
 *  - dead machine (no TE / no longer an energy face) → mark auto-removed.
 *  - chunk/dim not loaded → mark kept but skipped this tick.
 */
public final class EnergyMarkHub extends WorldSavedData {

    private static final String KEY = "carliber.emarks";
    private static final int RAMP_START = 32;      // RF per tick, LV-safe in EU too (32EU)
    private static final int RAMP_MAX = 1 << 20;   // hard cap: 1M RF/t (cheat mod, but not infinite)
    private static final int RATE_WINDOW = 20;     // ticks per rate sample

    public static final class Mark {
        public int dim, x, y, z;
        public boolean store;      // true 存 (machine→pool) / false 取 (pool→machine)
        public int kind;           // 能量种类: Energy.RF/EU + P2 反射协议 (MEK/MANA/AE/MG/DARK/AETHER)
        public int ramp = RAMP_START;   // take-direction ramp state (转 units)
        // rate telemetry (display units: 源单位/t, 由 转/t 反算)
        private long sum;
        private int ticks;
        public int rate;

        Mark() {}

        public Mark(int dim, int x, int y, int z, boolean store, int kind) {
            this.dim = dim; this.x = x; this.y = y; this.z = z;
            this.store = store; this.kind = kind;
        }
    }

    public final ArrayList<Mark> marks = new ArrayList<Mark>();
    /** bumped on every change — packet pushers watch it to re-broadcast */
    public int version;

    public EnergyMarkHub(String key) {
        super(key);
    }

    /** the save's hub — always the overworld copy so cross-dim marks share one list */
    public static EnergyMarkHub get() {
        World w0 = DimensionManager.getWorld(0);
        if (w0 == null) return null; // too early / shutting down — callers must null-check
        EnergyMarkHub h = (EnergyMarkHub) w0.perWorldStorage.loadData(EnergyMarkHub.class, KEY);
        if (h == null) {
            h = new EnergyMarkHub(KEY);
            w0.perWorldStorage.setData(KEY, h);
        }
        return h;
    }

    // ---------------- machine detection (protocol-agnostic) ----------------

    /** 识别可标记能量种类（-1 = 不可标记）。P1: RF/EU 桩接口；P2 在此扩反射协议。
     *  RF: any cofh face; EU: any ic2 face (API classes are embedded — with no
     *  IC2 installed nothing implements them, zero risk); 双协议块按 RF 计。 */
    public static int kindOf(TileEntity te) {
        if (te == null) return -1;
        if (te instanceof cofh.api.energy.IEnergyReceiver
                || te instanceof cofh.api.energy.IEnergyProvider
                || te instanceof cofh.api.energy.IEnergyHandler) return Energy.RF;
        if (te instanceof ic2.api.energy.tile.IEnergySink
                || te instanceof ic2.api.energy.tile.IEnergySource) return Energy.EU;
        return EnergyReflect.kindOf(te);
    }

    public static boolean isMachine(TileEntity te) {
        return kindOf(te) >= 0;
    }

    /** default direction for a fresh mark: can it produce? → 存, else 取 */
    public static boolean defaultStore(TileEntity te) {
        if (te instanceof cofh.api.energy.IEnergyProvider
                || te instanceof ic2.api.energy.tile.IEnergySource) return true;
        int k = EnergyReflect.kindOf(te);
        return k >= 0 && EnergyReflect.defaultStore(k, te);
    }

    // ---------------- mark ops (server side only) ----------------

    /** staff right-click in 设置电力 mode (user call 2026-10-25):
     *  returns 0 no-op (not a machine), 1 marked, 3 toggled direction.
     *  Unmark lives on the energy page [X] — no gesture for it (the old
     *  Shift gesture now cycles the staff top mode). */
    public int staffClick(World w, int x, int y, int z) {
        TileEntity te = w.getTileEntity(x, y, z);
        if (!isMachine(te)) return 0;
        Mark m = find(w.provider.dimensionId, x, y, z);
        if (m != null) {
            if (m.store) { // 存 -> 取
                m.store = false;
                m.ramp = RAMP_START;
                m.sum = 0; m.ticks = 0; m.rate = 0;
                markDirty(); version++;
                return 3;
            }
            // 取 -> 取消标记 (cycle: 无 -> 存/取 -> 取 -> 无)
            marks.remove(m);
            markDirty(); version++;
            return 4;
        }
        marks.add(new Mark(w.provider.dimensionId, x, y, z, defaultStore(te), kindOf(te)));
        markDirty(); version++;
        return 1;
    }

    /** GUI [X] unmark */
    public boolean unmark(int dim, int x, int y, int z) {
        Mark m = find(dim, x, y, z);
        if (m == null) return false;
        marks.remove(m);
        markDirty(); version++;
        return true;
    }

    public Mark find(int dim, int x, int y, int z) {
        for (int i = 0; i < marks.size(); i++) {
            Mark m = marks.get(i);
            if (m.dim == dim && m.x == x && m.y == y && m.z == z) return m;
        }
        return null;
    }

    // ---------------- transfer engine (one server tick) ----------------

    public void tick() {
        if (marks.isEmpty()) return;
        MinecraftServer srv = MinecraftServer.getServer();
        if (srv == null) return;
        World w0 = srv.worldServers[0];
        StorageData pool = StorageData.get(w0);
        boolean changed = false;

        for (int i = marks.size() - 1; i >= 0; i--) {
            Mark m = marks.get(i);
            World w = m.dim == 0 ? w0 : DimensionManager.getWorld(m.dim);
            if (w == null || !w.blockExists(m.x, m.y, m.z)) continue; // unloaded — keep the mark
            TileEntity te = w.getTileEntity(m.x, m.y, m.z);
            if (!isMachine(te)) { // machine gone/replaced → auto-unmark (user call)
                marks.remove(i);
                markDirty(); changed = true;
                continue;
            }
            long moved = m.store ? pullFrom(te, m, pool) : pushTo(te, m, pool);
            m.sum += moved;
            m.ticks++;
            if (m.ticks >= RATE_WINDOW) {
                // display units: 转/t 反算回源单位/t (EU ÷4, RF ×1)
                long r = Energy.fromEnergy(m.kind, m.sum / RATE_WINDOW);
                m.rate = r > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) r;
                m.sum = 0; m.ticks = 0;
            }
        }
        if (changed) version++;
    }

    /** 存: machine → 转池. returns 转 moved */
    private long pullFrom(TileEntity te, Mark m, StorageData pool) {
        if (m.kind != Energy.RF && m.kind != Energy.EU) return pullOther(m, te, pool);
        long got = 0;
        if (te instanceof cofh.api.energy.IEnergyProvider) {
            cofh.api.energy.IEnergyProvider p = (cofh.api.energy.IEnergyProvider) te;
            int r = p.extractEnergy(ForgeDirection.UNKNOWN, m.ramp, false);
            if (r > 0) {
                got = Energy.toEnergy(Energy.RF, r);
                // providers: ramp follows what was actually available (up), decay on idle
                m.ramp = r >= m.ramp ? Math.min(m.ramp * 2, RAMP_MAX) : Math.max(RAMP_START, r * 2);
            } else {
                m.ramp = Math.max(RAMP_START, m.ramp / 2);
            }
        }
        if (te instanceof ic2.api.energy.tile.IEnergySource) {
            ic2.api.energy.tile.IEnergySource src = (ic2.api.energy.tile.IEnergySource) te;
            double offered = src.getOfferedEnergy();
            if (offered > 0) {
                src.drawEnergy(offered);
                got += Energy.toEnergy(Energy.EU, (long) offered);
            }
        }
        if (got > 0) pool.addRes(Energy.KEY, got);
        return got;
    }

    /** 取: 转池 → machine, adaptive ramp (the battery law). returns 转 moved */
    private long pushTo(TileEntity te, Mark m, StorageData pool) {
        if (m.kind != Energy.RF && m.kind != Energy.EU) return pushOther(m, te, pool);
        long moved = 0;
        if (te instanceof cofh.api.energy.IEnergyReceiver) {
            cofh.api.energy.IEnergyReceiver r = (cofh.api.energy.IEnergyReceiver) te;
            long energyCap = Math.min(m.ramp, pool.countRes(Energy.KEY));
            int cap = (int) Math.min(Integer.MAX_VALUE, Energy.fromEnergy(Energy.RF, energyCap));
            if (cap > 0) {
                int acc = r.receiveEnergy(ForgeDirection.UNKNOWN, cap, false);
                if (acc > 0) {
                    moved = Energy.toEnergy(Energy.RF, acc);
                    m.ramp = acc >= cap ? Math.min(m.ramp * 2, RAMP_MAX) : Math.max(RAMP_START, acc * 2);
                } else {
                    m.ramp = Math.max(RAMP_START, m.ramp / 2);
                }
            }
        }
        if (te instanceof ic2.api.energy.tile.IEnergySink) {
            ic2.api.energy.tile.IEnergySink sink = (ic2.api.energy.tile.IEnergySink) te;
            // ramp 以转计; EU 预算 = fromEnergy(EU, 转) (÷4); 电压钳 LV 安全 (32 EU)
            long energyAvail = pool.countRes(Energy.KEY);
            double euCap = (double) Energy.fromEnergy(Energy.EU, Math.min(m.ramp, energyAvail));
            double demanded = sink.getDemandedEnergy();
            double give = Math.min(euCap, demanded);
            if (give > 0) {
                // amount and voltage are decoupled: feeding give as voltage exceeds the
                // sink tier once the ramp grows and would explode the machine
                double voltage = Math.min(give, 32.0D);
                double left = sink.injectEnergy(ForgeDirection.UNKNOWN, give, voltage);
                double acc = give - left;
                if (acc > 0) {
                    moved = Energy.toEnergy(Energy.EU, (long) acc);
                    m.ramp = acc >= give ? Math.min(m.ramp * 2, RAMP_MAX)
                                         : Math.max(RAMP_START, (int) Energy.toEnergy(Energy.EU, (long) (acc * 2)));
                } else {
                    m.ramp = Math.max(RAMP_START, m.ramp / 2);
                }
            }
        }
        if (moved > 0) pool.takeRes(Energy.KEY, moved);
        return moved;
    }

    // ---------------- P2 反射协议 (Mek/Botania/AE2/MMM 三能) ----------------

    /** 高价值单位 (MG/DARK/AETHER) 的 ramp 上限: 至少 8 源单位/t, 受 int 限制 */
    private static long rampMax(int kind) {
        long r = RAMP_MAX;
        long e8 = Energy.toEnergy(kind, 8);
        if (e8 > r) r = e8;
        return Math.min(r, Integer.MAX_VALUE);
    }

    /** P2 存: machine → 转池 (ramp 计 转/t) */
    private long pullOther(Mark m, TileEntity te, StorageData pool) {
        long budget = Energy.fromEnergy(m.kind, m.ramp);
        if (budget <= 0) budget = 1; // 高价值单位: 至少试 1 源单位
        long src = EnergyReflect.pull(m.kind, te, budget);
        long got = Energy.toEnergy(m.kind, src);
        if (got > 0) pool.addRes(Energy.KEY, got);
        long max = rampMax(m.kind);
        if (src > 0) {
            if (src >= budget) {
                m.ramp = (int) Math.min(max, (long) m.ramp * 2);
            } else {
                long next = got > max / 2 ? max : got * 2;
                m.ramp = (int) Math.max(RAMP_START, Math.min(max, next));
            }
        } else {
            m.ramp = Math.max(RAMP_START, m.ramp / 2);
        }
        return got;
    }

    /** P2 取: 转池 → machine (ramp 计 转/t) */
    private long pushOther(Mark m, TileEntity te, StorageData pool) {
        long avail = pool.countRes(Energy.KEY);
        if (avail <= 0) return 0;
        long budget = Energy.fromEnergy(m.kind, Math.min((long) m.ramp, avail));
        if (budget <= 0 && avail >= Energy.toEnergy(m.kind, 1)) budget = 1;
        if (budget <= 0) return 0;
        long src = EnergyReflect.push(m.kind, te, budget);
        long moved = Energy.toEnergy(m.kind, src);
        if (moved > 0) pool.takeRes(Energy.KEY, moved);
        long max = rampMax(m.kind);
        if (src > 0) {
            if (src >= budget) {
                m.ramp = (int) Math.min(max, (long) m.ramp * 2);
            } else {
                long next = moved > max / 2 ? max : moved * 2;
                m.ramp = (int) Math.max(RAMP_START, Math.min(max, next));
            }
        } else {
            m.ramp = Math.max(RAMP_START, m.ramp / 2);
        }
        return moved;
    }

    // ---------------- persistence ----------------

    @Override
    public void readFromNBT(NBTTagCompound nbt) {
        marks.clear();
        NBTTagList l = nbt.getTagList("marks", 10);
        for (int i = 0; i < l.tagCount(); i++) {
            NBTTagCompound t = l.getCompoundTagAt(i);
            int kind = t.hasKey("kind") ? t.getInteger("kind")
                    : (t.getBoolean("eu") ? Energy.EU : Energy.RF);
            Mark m = new Mark(t.getInteger("dim"), t.getInteger("x"), t.getInteger("y"),
                    t.getInteger("z"), t.getBoolean("store"), kind);
            m.ramp = Math.max(RAMP_START, t.getInteger("ramp"));
            marks.add(m);
        }
    }

    @Override
    public void writeToNBT(NBTTagCompound nbt) {
        NBTTagList l = new NBTTagList();
        for (int i = 0; i < marks.size(); i++) {
            Mark m = marks.get(i);
            NBTTagCompound t = new NBTTagCompound();
            t.setInteger("dim", m.dim);
            t.setInteger("x", m.x);
            t.setInteger("y", m.y);
            t.setInteger("z", m.z);
            t.setBoolean("store", m.store);
            t.setInteger("kind", m.kind);
            t.setInteger("ramp", m.ramp);
            l.appendTag(t);
        }
        nbt.setTag("marks", l);
    }
}
