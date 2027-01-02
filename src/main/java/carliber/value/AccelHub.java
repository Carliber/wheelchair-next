package carliber.value;

import java.util.ArrayList;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityAgeable;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.passive.EntityChicken;
import net.minecraft.entity.passive.EntitySheep;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;
import net.minecraft.world.WorldSavedData;
import net.minecraftforge.common.DimensionManager;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/**
 * Acceleration mark hub (加速标记): the list of accelerated spots + the tick
 * engine. GLOBAL per save (overworld perWorldStorage, EnergyMarkHub law).
 *
 * Two mark kinds (user call 2026-10-28):
 *  - block mark (方块): centre x/y/z + radius (Chebyshev box) + rate. Every
 *    tick each covered TileEntity gets rate-1 EXTRA updateEntity() calls;
 *    random-tick blocks (crops/reeds/saplings — no TE) get the same extra
 *    share via updateTick at the vanilla 3/4096 per-tick chance; every
 *    EntityAgeable inside the box gets its timers pushed (UselessMod
 *    law: age/egg/wool only — no AI, no pathing, no physics, no inLove).
 *  - entity mark (生物): single entity id + rate; timers pushed, no radius.
 *
 * RADIUS_STEPS/RATE_STEPS are the GUI chip ladders (left click up, right down).
 * remain: ticks left, -1 = permanent; set from the staff page's 加速时长 at
 * join time. Dead centre block / dead entity → mark auto-removed.
 *
 * Perf: the radius TE scan is heavy at r=16 (33^3 getTileEntity calls), so
 * the covered-TE list is cached and rescanned every SCAN_WINDOW=20t (same
 * window produces the cov telemetry shown on the GUI rows).
 *
 * P1-5 (T553): all extra work (box scan / TE extra ticks / random ticks / mob
 * timers) runs against a per-tick deadline derived from the server average
 * MSPT (ae2-lunyi time-authority law): full accel.budgetMs (default 8 ms)
 * below 25 ms, linear shrink to 2 ms at 42 ms, 1 ms floor to 48 ms, 0 above
 * (nothing runs — marks stay, acceleration pauses). Within the budget every
 * mark and every cached TE/rand/mob list is visited clockwise from a saved
 * cursor (fair round-robin), so a heavy mark cannot starve the rest.
 */
public final class AccelHub extends WorldSavedData {

    private static final String KEY = "carliber.accel";
    private static final int SCAN_WINDOW = 20; // ticks per rescan + cov sample
    /** vanilla random-tick law (WorldServer.tickBlocks): 3 picks per 4096
     *  blocks per tick — our extra share rides the same odds */
    private static final int RT_TICKS = 3, RT_SPAN = 4096;

    public static final int[] RADIUS_STEPS = {1, 2, 4, 8, 16};
    public static final int[] RATE_STEPS = {2, 4, 8, 16, 32, 64, 128, 256};

    public static final class Mark {
        public int dim, x, y, z;   // block mark: box centre; entity mark: unused (0)
        public boolean isEntity;
        public int entityId;
        public int radius;         // block marks only (Chebyshev)
        public int rate;           // total ticks per game tick (extra = rate-1)
        public long remain;        // ticks left, -1 = permanent
        // telemetry + cached scan (server-transient)
        public transient int cov;          // covered TE count (SCAN_WINDOW average)
        private transient int covSum, covTicks;
        public transient java.util.List<TileEntity> teCache;   // covered TEs, live refs (null = rescan due)
        public transient java.util.List<int[]> randCache;      // [x,y,z] random-tick blocks (crops etc.)
        public transient java.util.List<EntityAgeable> mobCache; // animals in the box (same rescan)
        public transient int rescanIn;
        // P1-2 sliced rescan state: scanIdx = linear cursor into the box, -1 = idle
        private transient java.util.List<TileEntity> scanTe;
        private transient java.util.List<int[]> scanRand;
        private transient int scanIdx = -1;
        // P1-5 fair round-robin cursors inside the cached lists (reset on rescan)
        private transient int teCursor, randCursor, mobCursor;

        Mark() {}

        public Mark(int dim, int x, int y, int z, int radius, int rate, long remain) {
            this.dim = dim; this.x = x; this.y = y; this.z = z;
            this.radius = radius; this.rate = rate; this.remain = remain;
        }

        public Mark(int dim, int entityId, int rate, long remain) {
            this.dim = dim; this.isEntity = true; this.entityId = entityId;
            this.rate = rate; this.remain = remain;
        }
    }

    public final ArrayList<Mark> marks = new ArrayList<Mark>();
    /** bumped on every change — packet pushers watch it to re-broadcast */
    public int version;
    /** master switch (GUI header chip) */
    public boolean on = true;

    /** P0 deny list (T517): registry names never extra-ticked — keep energy-transfer
     *  blocks here, extra ticks just amplify their own loop (JDT ModTags.TICK_SPEED_DENY law). */
    private static final java.util.HashSet<String> DENY = new java.util.HashSet<String>();

    /** cfg accel.deny: one registry name per line; blanks and '#' lines are skipped. */
    public static void setDeny(String[] lines) {
        DENY.clear();
        if (lines == null) return;
        for (int i = 0; i < lines.length; i++) {
            String s = lines[i] == null ? "" : lines[i].trim();
            if (s.length() == 0 || s.startsWith("#")) continue;
            DENY.add(s.toLowerCase(java.util.Locale.ROOT));
        }
    }

    /** deny test on a plain registry name (pure — unit tested) */
    static boolean denyContains(String regName) {
        return regName != null && DENY.contains(regName.trim().toLowerCase(java.util.Locale.ROOT));
    }

    static boolean isDenied(Block b) {
        return b != null && denyContains(Block.blockRegistry.getNameForObject(b));
    }

    public AccelHub(String key) {
        super(key);
    }

    /** the save's hub — always the overworld copy (EnergyMarkHub law) */
    public static AccelHub get() {
        World w0 = DimensionManager.getWorld(0);
        if (w0 == null) return null;
        AccelHub h = (AccelHub) w0.perWorldStorage.loadData(AccelHub.class, KEY);
        if (h == null) {
            h = new AccelHub(KEY);
            w0.perWorldStorage.setData(KEY, h);
        }
        return h;
    }

    // ---------------- staff gestures (server) ----------------

    /** staff right-click a block in 加速 mode: toggle mark (1 added, 2 removed, 0 no-op) */
    public int staffClickBlock(World w, int x, int y, int z, int timeSec) {
        if (w.getBlock(x, y, z).isAir(w, x, y, z)) return 0;
        Mark m = findBlock(w.provider.dimensionId, x, y, z);
        if (m != null) { marks.remove(m); markDirty(); version++; return 2; }
        marks.add(new Mark(w.provider.dimensionId, x, y, z, 4, 4, ticks(timeSec)));
        markDirty(); version++;
        return 1;
    }

    /** staff right-click an entity in 加速 mode: toggle mark (1 added, 2 removed, 0 no-op) */
    public int staffClickEntity(World w, EntityLivingBase e, int timeSec) {
        if (e == null || e.isDead || e instanceof EntityPlayer) return 0;
        Mark m = findEntity(w.provider.dimensionId, e.getEntityId());
        if (m != null) { marks.remove(m); markDirty(); version++; return 2; }
        marks.add(new Mark(w.provider.dimensionId, e.getEntityId(), 8, ticks(timeSec)));
        markDirty(); version++;
        return 1;
    }

    private static long ticks(int timeSec) {
        return timeSec < 0 ? -1L : (long) timeSec * 20L;
    }

    private Mark findBlock(int dim, int x, int y, int z) {
        for (int i = 0; i < marks.size(); i++) {
            Mark m = marks.get(i);
            if (!m.isEntity && m.dim == dim && m.x == x && m.y == y && m.z == z) return m;
        }
        return null;
    }

    private Mark findEntity(int dim, int entityId) {
        for (int i = 0; i < marks.size(); i++) {
            Mark m = marks.get(i);
            if (m.isEntity && m.dim == dim && m.entityId == entityId) return m;
        }
        return null;
    }

    // ---------------- MSPT-driven budget (P1-5 / T553) ----------------

    private static final long MSPT_SOFT_NANOS = 25000000L;
    private static final long MSPT_HARD_NANOS = 42000000L;
    private static final long MSPT_CRITICAL_NANOS = 48000000L;
    private static final long MIN_BACKPRESSURE_NANOS = 2000000L;
    private static final long FLOOR_BUDGET_NANOS = 1000000L;
    private static final int DEFAULT_BUDGET_MS = 8;
    private static long maxBudgetNanos = DEFAULT_BUDGET_MS * 1000000L;

    /** cfg accel.budgetMs: per-tick extra-work deadline at idle load (0..50 ms; 0 = never extra-tick) */
    public static void setBudgetMs(int ms) {
        maxBudgetNanos = Math.max(0, Math.min(50, ms)) * 1000000L;
    }

    public static int getBudgetMs() {
        return (int) (maxBudgetNanos / 1000000L);
    }

    /** pure: per-tick budget in nanos for a server average tick time in nanos */
    static long budgetNanos(long avgTickNanos, long maxNanos) {
        if (maxNanos <= 0L) return 0L;
        if (avgTickNanos <= MSPT_SOFT_NANOS) return maxNanos;
        if (avgTickNanos < MSPT_HARD_NANOS) {
            long floor = Math.min(MIN_BACKPRESSURE_NANOS, maxNanos);
            long span = MSPT_HARD_NANOS - MSPT_SOFT_NANOS;
            return maxNanos - (maxNanos - floor) * (avgTickNanos - MSPT_SOFT_NANOS) / span;
        }
        if (avgTickNanos < MSPT_CRITICAL_NANOS) return Math.min(FLOOR_BUDGET_NANOS, maxNanos);
        return 0L;
    }

    /** server average tick time in nanos — vanilla 100-sample ring tickTimeArray (nanos, 0 = unset) */
    static long averageTickNanos(MinecraftServer srv) {
        long[] arr = srv.tickTimeArray;
        if (arr == null || arr.length == 0) return 0L;
        long sum = 0;
        int n = 0;
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] > 0L) { sum += arr[i]; n++; }
        }
        return n == 0 ? 0L : sum / n;
    }

    // ---------------- tick engine (server thread) ----------------

    /** fair round-robin start mark (transient, server tick loop state) */
    private transient int tickCursor;
    /** telemetry (read by smoke/tests; not persisted) */
    public transient int lastBudgetNanos;
    public transient int lastExtraTicks;
    public transient boolean lastThrottled;

    public void tick() {
        lastExtraTicks = 0;
        lastThrottled = false;
        if (marks.isEmpty()) return;
        MinecraftServer srv = MinecraftServer.getServer();
        if (srv == null) return;
        // phase 1 — housekeeping always runs (timers tick down, dead marks removed)
        for (int i = marks.size() - 1; i >= 0; i--) {
            Mark m = marks.get(i);
            if (m.remain != -1L) {
                m.remain--;
                if (m.remain <= 0) { marks.remove(i); markDirty(); version++; continue; }
            }
            World w = worldFor(srv, m.dim);
            if (w == null) continue; // chunk/dim unloaded: keep the mark, skip
            if (m.isEntity) {
                Entity e = w.getEntityByID(m.entityId);
                if (e == null || e.isDead || !(e instanceof EntityLivingBase)) {
                    marks.remove(i); markDirty(); version++;
                }
            } else if (w.getBlock(m.x, m.y, m.z).isAir(w, m.x, m.y, m.z)) {
                marks.remove(i); markDirty(); version++;
            }
        }
        if (marks.isEmpty() || !on) return;
        // phase 2 — extra work against the MSPT-derived deadline, clockwise from the cursor
        long budget = budgetNanos(averageTickNanos(srv), maxBudgetNanos);
        lastBudgetNanos = (int) (budget / 1000000L);
        if (budget <= 0L) { lastThrottled = true; return; } // overloaded: pause all extra ticks
        long deadline = System.nanoTime() + budget;
        int n = marks.size();
        int start = ((tickCursor % n) + n) % n;
        tickCursor = 0;
        for (int step = 0; step < n; step++) {
            int i = (start + step) % n;
            Mark m = marks.get(i);
            World w = worldFor(srv, m.dim);
            if (w == null) continue;
            if (System.nanoTime() >= deadline) { lastThrottled = true; tickCursor = i; break; }
            boolean done;
            if (m.isEntity) {
                Entity e = w.getEntityByID(m.entityId);
                if (e == null || e.isDead || !(e instanceof EntityLivingBase)) continue;
                entityTimers((EntityLivingBase) e, m.rate - 1);
                lastExtraTicks += m.rate - 1;
                done = true;
            } else {
                done = tickBlockMark(w, m, deadline);
            }
            if (!done) { lastThrottled = true; tickCursor = i; break; }
        }
    }

    private static World worldFor(MinecraftServer srv, int dim) {
        return dim == 0 ? srv.worldServers[0] : srv.worldServerForDimension(dim);
    }

    /** @return true when this mark's work for this tick finished; false when the deadline cut it (cursors saved) */
    private boolean tickBlockMark(World w, Mark m, long deadline) {
        // P1-2: the covered-box scan is sliced across ticks (SCAN_BUDGET block visits
        // per tick) so one big radius can never spike a single tick; the previous
        // cache keeps serving until the new one completes. P1-5: also deadline-bound.
        if (m.scanIdx >= 0) {
            if (!advanceScan(w, m, deadline)) return false;
        } else if (m.teCache == null || --m.rescanIn <= 0) {
            m.scanTe = new ArrayList<TileEntity>();
            m.scanRand = new ArrayList<int[]>();
            m.scanIdx = 0;
            if (!advanceScan(w, m, deadline)) return false;
        }
        int extra = m.rate - 1;
        // P1-3: cached live TE refs — no per-tick getTileEntity loop; P1-5: ring from teCursor
        if (m.teCache != null && !m.teCache.isEmpty()) {
            int st = ((m.teCursor % m.teCache.size()) + m.teCache.size()) % m.teCache.size();
            int c = 0;
            while (true) {
                int sz = m.teCache.size();
                if (c >= sz) break;
                if (System.nanoTime() >= deadline) { m.teCursor = (st + c) % sz; return false; }
                int j = (st + c) % sz;
                TileEntity te = m.teCache.get(j);
                if (te == null || te.isInvalid()) { c++; continue; }
                try {
                    for (int k = 0; k < extra; k++) {
                        if ((k & 7) == 7 && System.nanoTime() >= deadline) { m.teCursor = j; return false; }
                        te.updateEntity();
                        lastExtraTicks++;
                    }
                } catch (Throwable t) {
                    // one broken machine must not kill the tick loop — drop the TE
                    m.teCache.remove(te);
                    cpw.mods.fml.common.FMLLog.warning("[carliber] accel: TE threw, skipped: %s",
                            new Object[]{String.valueOf(t)});
                    continue;
                }
                c++;
            }
            m.teCursor = 0;
        }
        // random-tick blocks (crops/reeds/saplings): the same extra share at
        // the vanilla 3/4096 per-tick odds — expected ticks stay proportional
        if (m.randCache != null && !m.randCache.isEmpty()) {
            int sz = m.randCache.size();
            int st = ((m.randCursor % sz) + sz) % sz;
            for (int c = 0; c < sz; c++) {
                if ((c & 15) == 0 && System.nanoTime() >= deadline) { m.randCursor = (st + c) % sz; return false; }
                int[] p = m.randCache.get((st + c) % sz);
                for (int k = 0; k < extra; k++) {
                    if (w.rand.nextInt(RT_SPAN) < RT_TICKS) {
                        Block b = w.getBlock(p[0], p[1], p[2]);
                        if (b != null && b.getTickRandomly()) {
                            b.updateTick(w, p[0], p[1], p[2], w.rand);
                            lastExtraTicks++;
                        }
                    }
                }
            }
            m.randCursor = 0;
        }
        // P1-4: animals inside the box come from the same 20t rescan (UselessMod law:
        // timers only — a newborn inside the box starts accelerated at most 1s late)
        if (m.mobCache != null && !m.mobCache.isEmpty()) {
            int sz = m.mobCache.size();
            int st = ((m.mobCursor % sz) + sz) % sz;
            for (int c = 0; c < sz; c++) {
                if ((c & 7) == 0 && System.nanoTime() >= deadline) { m.mobCursor = (st + c) % sz; return false; }
                EntityAgeable a = m.mobCache.get((st + c) % sz);
                if (a == null || a.isDead || a.dimension != m.dim) continue; // stale; next rescan rebuilds
                entityTimers(a, extra);
            }
            m.mobCursor = 0;
        }
        return true;
    }

    /** block visits per tick for a sliced rescan (r=16 is 35937 blocks -> 18 ticks) */
    private static final int SCAN_BUDGET = 2048;

    /** advance the in-progress covered-box scan by at most SCAN_BUDGET block visits,
     *  stopping early when the tick deadline hits; @return false = deadline cut (scanIdx saved) */
    private static boolean advanceScan(World w, Mark m, long deadline) {
        int r = m.radius, W = 2 * r + 1, perLayer = W * W;
        int yLo = Math.max(0, m.y - r), yHi = Math.min(255, m.y + r);
        int total = (yHi - yLo + 1) * perLayer;
        int end = Math.min(m.scanIdx + SCAN_BUDGET, total);
        int i = m.scanIdx;
        while (i < end) {
            if ((i & 127) == 0 && System.nanoTime() >= deadline) { m.scanIdx = i; return false; }
            int y = yLo + i / perLayer;
            int rem = i % perLayer;
            int x = m.x - r + rem / W;
            int z = m.z - r + rem % W;
            TileEntity te = w.getTileEntity(x, y, z);
            if (te != null) {
                if (!isDenied(te.getBlockType())) m.scanTe.add(te);
            } else {
                Block b = w.getBlock(x, y, z);
                if (b != null && b.getTickRandomly() && !isDenied(b)) m.scanRand.add(new int[]{x, y, z});
            }
            i++;
        }
        m.scanIdx = i;
        if (i >= total) { // done: swap in, resample telemetry, queue the next window
            m.teCache = m.scanTe;
            m.randCache = m.scanRand;
            m.mobCache = mobsIn(w, m);
            m.teCursor = 0; m.randCursor = 0; m.mobCursor = 0;
            m.scanTe = null; m.scanRand = null;
            m.scanIdx = -1;
            m.rescanIn = SCAN_WINDOW;
            m.cov = m.covTicks == 0 ? m.teCache.size() : (m.covSum + m.teCache.size()) / (m.covTicks + 1);
            m.covSum += m.teCache.size();
            m.covTicks++;
        }
        return true;
    }

    /** the animals inside the Chebyshev box (refreshed once per rescan, P1-4) */
    @SuppressWarnings("unchecked")
    private static java.util.List<EntityAgeable> mobsIn(World w, Mark m) {
        AxisAlignedBB box = AxisAlignedBB.getBoundingBox(
                m.x - m.radius, m.y - m.radius, m.z - m.radius,
                m.x + m.radius + 1, m.y + m.radius + 1, m.z + m.radius + 1);
        return (java.util.List<EntityAgeable>) w.getEntitiesWithinAABB(EntityAgeable.class, box);
    }

    /** one-shot full scan of the covered box — kept for the ServerSmoke perf baseline
     *  ([15]); the tick engine itself uses the sliced {@link #advanceScan} path. */
    public static java.util.List<int[]> scan(World w, Mark m, java.util.List<int[]> randOut) {
        java.util.List<int[]> out = new ArrayList<int[]>();
        int r = m.radius;
        for (int x = m.x - r; x <= m.x + r; x++)
            for (int y = Math.max(0, m.y - r); y <= Math.min(255, m.y + r); y++)
                for (int z = m.z - r; z <= m.z + r; z++) {
                    TileEntity te = w.getTileEntity(x, y, z);
                    if (te != null) {
                        if (!isDenied(te.getBlockType())) out.add(new int[]{x, y, z});
                    } else {
                        Block b = w.getBlock(x, y, z);
                        if (b != null && b.getTickRandomly() && !isDenied(b)) randOut.add(new int[]{x, y, z});
                    }
                }
        return out;
    }

    /**
     * push ONLY the timer-ish numbers (UselessMod BeefTimeAcceleration law):
     * growing age (baby growth + breed cooldown), chicken egg timer, sheared
     * wool regrow. Deliberately NOT inLove (it is the breed WINDOW — pushing
     * it to 0 would make animals never manage to pair) and not AI/physics.
     */
    public static void entityTimers(EntityLivingBase e, int times) {
        if (times <= 0 || e.isDead) return;
        if (e instanceof EntityAgeable) {
            EntityAgeable a = (EntityAgeable) e;
            int age = a.getGrowingAge();
            if (age != 0) {
                int step = Math.min(Math.abs(age), times);
                a.setGrowingAge(age < 0 ? age + step : age - step);
            }
        }
        if (e instanceof EntityChicken) {
            EntityChicken c = (EntityChicken) e;
            if (c.getGrowingAge() >= 0) { // adults only
                c.timeUntilNextEgg = Math.max(0, c.timeUntilNextEgg - times);
            }
        }
        if (e instanceof EntitySheep) {
            EntitySheep s = (EntitySheep) e;
            if (s.getSheared() && s.getGrowingAge() >= 0) s.setSheared(false);
        }
    }

    // ---------------- NBT ----------------

    @Override
    public void readFromNBT(NBTTagCompound nbt) {
        on = !nbt.hasKey("on") || nbt.getBoolean("on");
        NBTTagList l = nbt.getTagList("marks", 10);
        for (int i = 0; i < l.tagCount(); i++) {
            NBTTagCompound t = l.getCompoundTagAt(i);
            Mark m = new Mark();
            m.dim = t.getInteger("dim");
            m.isEntity = t.getBoolean("ent");
            m.entityId = t.getInteger("eid");
            m.x = t.getInteger("x"); m.y = t.getInteger("y"); m.z = t.getInteger("z");
            m.radius = Math.max(1, t.getInteger("r"));
            m.rate = Math.max(2, t.getInteger("m"));
            m.remain = t.getLong("left");
            marks.add(m);
        }
    }

    @Override
    public void writeToNBT(NBTTagCompound nbt) {
        nbt.setBoolean("on", on);
        NBTTagList l = new NBTTagList();
        for (int i = 0; i < marks.size(); i++) {
            Mark m = marks.get(i);
            NBTTagCompound t = new NBTTagCompound();
            t.setInteger("dim", m.dim);
            t.setBoolean("ent", m.isEntity);
            t.setInteger("eid", m.entityId);
            t.setInteger("x", m.x); t.setInteger("y", m.y); t.setInteger("z", m.z);
            t.setInteger("r", m.radius);
            t.setInteger("m", m.rate);
            t.setLong("left", m.remain);
            l.appendTag(t);
        }
        nbt.setTag("marks", l);
    }

    // ---------------- tick-bus install (EnergyTick law) ----------------

    public static void install() {
        FMLCommonHandler.instance().bus().register(new AccelHub("tickbus"));
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        AccelHub h = get();
        if (h == null) return;
        int v0 = h.version;
        h.tick();
        // push when something changed, or on the 1s heartbeat (remaining timers tick down)
        if (h.version != v0 || ++beat >= 20) {
            beat = 0;
            carliber.network.AccelNet.broadcast(h);
        }
    }

    private int beat;
}
