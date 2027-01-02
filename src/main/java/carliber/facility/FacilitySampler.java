package carliber.facility;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLeavesBase;
import net.minecraft.block.BlockSapling;
import net.minecraft.block.IGrowable;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityAgeable;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.entity.passive.EntitySheep;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.DamageSource;
import net.minecraftforge.common.IPlantable;
import net.minecraftforge.common.IShearable;
import carliber.value.FacilityLine;
import carliber.value.FacilityHub;

/**
 * 沙箱采样器（facility-design-v3 §3，用户 2026-12-04 拍板为混合方案）：
 *
 *  - 沙箱只在 add / probe 时跑一次：从底物物品推导方块、推熟求成熟 meta、
 *    长树数出树干与树叶、或让宿主 updateTick 生成果实方块并解析产物。
 *  - 运行期结算不重建世界、不 spawn 掉落实体：
 *      A 作物/花 → 方块自身 getDrops 真掷（每株一次随机）
 *      A 树     → 树干方块固定产出 + 树叶按 BlockLeaves.func_150123_b 分母真掷树苗
 *      B 果实   → 宿主 updateTick 真掷一次，生成预期果实方块即产 1 个果实物品
 *  - 概率一律每周期真掷，不摊期望值（§1 红线）。
 */
public final class FacilitySampler {

    private static final Random RAND = new Random();
    /** 沙箱中心坐标：作物/果实 3×9×3，树 7×24×7，都落在 chunk(0,0) */
    private static final int CX = 3;
    private static final int CZ = 3;
    private static final int BASE = SandboxWorld.BASE_Y;

    private static SandboxWorld sandbox;

    /** BlockLeaves.func_150123_b(int) — 树叶掉落分母（橡树 20，丛林 40）。SRG 名开发/生产一致 */
    private static final Method LEAF_DENOM = lookupLeafDenom();

    /** EntityLivingBase.recentlyHit — 玩家击杀计数，>0 才掷稀有掉落（字节码 onDeath 167 行）。protected，反射写入 */
    private static final Field RECENTLY_HIT = lookupRecentlyHit();

    private static Field lookupRecentlyHit() {
        try {
            Field f = EntityLivingBase.class.getDeclaredField("recentlyHit");
            f.setAccessible(true);
            return f;
        } catch (Throwable t) {
            cpw.mods.fml.common.FMLLog.warning("[carliber] recentlyHit field unavailable (rare drops lost): %s",
                    String.valueOf(t));
            return null;
        }
    }

    private FacilitySampler() {}

    private static Method lookupLeafDenom() {
        try {
            Method m = net.minecraft.block.BlockLeaves.class.getDeclaredMethod("func_150123_b", int.class);
            m.setAccessible(true);
            return m;
        } catch (Throwable t) {
            cpw.mods.fml.common.FMLLog.warning("[carliber] leaf drop chance unavailable: %s",
                    String.valueOf(t));
            return null;
        }
    }

    public static SandboxWorld world() {
        if (sandbox == null) {
            long t0 = System.currentTimeMillis();
            sandbox = new SandboxWorld();
            cpw.mods.fml.common.FMLLog.info("[carliber] sandbox world created in %sms",
                    Long.valueOf(System.currentTimeMillis() - t0));
        }
        return sandbox;
    }

    // ---------------------------------------------------------------- resolve

    /**
     * 求解一行产线。成功返回 null 并填 out；失败返回显式原因（不做兜底）。
     *
     * @param type crop / tree / flower / fruit
     */
    public static String resolve(ItemStack subject, String type, FacilityLine.Template out) {
        if (subject == null || subject.getItem() == null) return "底物物品为空";
        Block b = blockFor(subject);
        if (b == null) return "不支持：无法从该物品推导方块";

        out.blockId = Block.getIdFromBlock(b);
        out.itemId = Item.getIdFromItem(subject.getItem());
        out.itemMeta = subject.getItemDamage();
        if ("tree".equals(type)) return resolveTree(b, subject, out);
        if ("flower".equals(type)) return resolveFlower(b, out);
        if ("fruit".equals(type)) return resolveGraft(b, subject, out);
        return resolveCrop(b, out);
    }

    /** 剪毛用的虚拟剪刀（onSheared 只读参数不消耗，作弊向语义） */
    private static final ItemStack SHEARS = new ItemStack(Items.shears);

    /**
     * D 形态（牧场/刷怪塔）求解：注册名解析 + 沙箱试杀一次求产物预览。
     * 运行期每轮真杀真掷（§1 红线），预览仅供 describe/list 展示。
     *
     * @param variant 捕捉时固化的羊色等状态；-1 = 不设（命令 add）
     */
    public static String resolveMob(String name, FacilityLine.Template out, int variant) {
        if (name == null || name.length() == 0) return "注册名为空";
        String exact = resolveMobName(name);
        if (exact == null) return "不支持：EntityList 无该注册名: " + name;
        out.mob = true;
        out.mobName = exact;
        out.mobVariant = variant;
        try {
            Entity e = EntityList.createEntityByName(exact, world());
            if (e == null) return "不支持：无法创建实体: " + exact;
            if (!(e instanceof EntityLivingBase)) return "不支持：非生物实体: " + exact;
            out.shearable = e instanceof IShearable;
            out.infMilk = e instanceof EntityCow; // R3（StorageData 注释挂钩）：含蘑菇牛等子类
            List<ItemStack> probe = new ArrayList<ItemStack>();
            killOne(exact, out, probe);
            if (probe.isEmpty()) return "不支持：沙箱击杀无掉落（装饰生物/无敌/doMobLoot 关）";
            LinkedHashMap<String, int[]> seen = new LinkedHashMap<String, int[]>();
            for (int i = 0; i < probe.size(); i++) {
                ItemStack s = probe.get(i);
                if (s == null || s.getItem() == null) continue;
                String uid = carliber.value.StorageData.uidOf(s);
                int[] en = seen.get(uid);
                if (en == null) {
                    en = new int[]{Item.getIdFromItem(s.getItem()), s.getItemDamage(), 0};
                    seen.put(uid, en);
                }
                en[2] += s.stackSize;
            }
            out.mobProdIds = new int[seen.size()];
            out.mobProdMetas = new int[seen.size()];
            out.mobProdCounts = new int[seen.size()];
            int i = 0;
            for (int[] en : seen.values()) {
                out.mobProdIds[i] = en[0];
                out.mobProdMetas[i] = en[1];
                out.mobProdCounts[i] = en[2];
                i++;
            }
            return null;
        } catch (Throwable t) {
            return fail(t);
        }
    }

    /** 命令输入的名字做大小写不敏感匹配（vanilla 注册名大小写混合如 Zombie） */
    private static String resolveMobName(String name) {
        if (EntityList.stringToClassMapping.containsKey(name)) return name;
        String low = name.toLowerCase();
        for (Object o : EntityList.stringToClassMapping.keySet()) {
            if (((String) o).toLowerCase().equals(low)) return (String) o;
        }
        return null;
    }

    /**
     * 生物捕捉/登记入口（手杖右键生物与命令 add mob 共用）：
     * 同注册名已有行 → 合并 S+1（羊色等 variant 取首次）；无 → resolveMob 建新行；
     * 牛系行首次落地触发 R3 牛奶 INF。
     *
     * @return 错误原因 or null（成功时 rowOut[0] = 行；S 的增减读行即知）
     */
    public static String addMobLine(net.minecraft.world.World real, String name, int variant,
                                    net.minecraft.nbt.NBTTagCompound snapshot,
                                    FacilityLine[] rowOut) {
        carliber.value.FacilityHub hub = carliber.value.FacilityHub.get();
        if (hub == null) return "facility hub not ready";
        for (int i = 0; i < hub.lines.size(); i++) {
            carliber.value.FacilityLine l = hub.lines.get(i);
            if ("mob".equals(l.type) && name.equals(l.subject)) {
                if (l.error != null) return "该行已失败: " + l.error;
                if (snapshot != null) {
                    // 保险丝（mobSnapshotCap）：超限响亮拒捕，不静默降级；MAX_VALUE = 无上限
                    if (l.captives.size() >= carliber.CarliberMod.mobSnapshotCap) {
                        return "快照仓库已满（" + carliber.CarliberMod.mobSnapshotCap + "），该个体未被捕捉";
                    }
                    // 捕捉路径：快照入列，S 与 captives 同步（捕捉行不变式）
                    l.captives.add(snapshot);
                    l.S++;
                    hub.markDirty();
                    rowOut[0] = l;
                    return null;
                }
                // 命令路径（虚拟圈养）：仅限无快照产线行——并入快照行会破 S==caps 不变式，响亮拒绝
                if (!l.captives.isEmpty()) {
                    return "该行为快照仓库行（可取 " + l.captives.size() + " 只），命令产线请用别的注册名或先释放";
                }
                l.S++;
                hub.markDirty();
                rowOut[0] = l;
                return null;
            }
        }
        carliber.value.FacilityLine l = new carliber.value.FacilityLine();
        l.type = "mob";
        l.subject = name;
        l.form = carliber.value.FacilityLine.FORM_MOB;
        l.cap = Integer.MAX_VALUE; // mob 行无上限（D3 拍板）；作物行仍用 facilityCap
        l.period = Math.max(1, carliber.CarliberMod.facilityPeriodTicks);
        String err = resolveMob(name, l.tpl, variant);
        if (err != null) return err;
        if (snapshot != null) {
            if (carliber.CarliberMod.mobSnapshotCap < 1) {
                return "快照仓库已关闭（mobSnapshotCap=" + carliber.CarliberMod.mobSnapshotCap + "），该个体未被捕捉";
            }
            l.captives.add(snapshot);
            l.S = 1;
        }
        hub.lines.add(l);
        hub.markDirty();
        rowOut[0] = l;
        if (l.tpl.infMilk) applyMilkInf(real);
        return null;
    }

    /** 捕捉真实世界的实体：注册名取自实体自身（精确 key，无大小写问题） */
    /** 落盘瞬态键黑名单：位置/速度/朝向回放时必覆写，其余为无状态意义的计时器——去除不损 D1 全量保真语义 */
    private static final String[] SNAPSHOT_TRANSIENT_KEYS = {
            "Pos", "Motion", "Rotation", "Fire", "Air", "FallDistance",
            "OnGround", "HurtTime", "AttackTime", "DeathTime", "PortalCooldown"
    };

    public static String captureEntity(net.minecraft.world.World real, EntityLivingBase target,
                                       FacilityLine[] rowOut) {
        String name = EntityList.getEntityString(target);
        if (name == null) return "不支持：该实体未注册（EntityList 无名）";
        // D1 拍板：全量 NBT 快照（血量/装备/名字/羊色/GrowingAge 全保）。
        // writeToNBT 不写 "id"（createEntityFromNBT 读它，javap 实证），手动补注册名；
        // 瞬态键去除（SNAPSHOT_TRANSIENT_KEYS）：回放覆写/无意义，瘦身 15~20%。
        net.minecraft.nbt.NBTTagCompound snap = new net.minecraft.nbt.NBTTagCompound();
        target.writeToNBT(snap);
        for (int i = 0; i < SNAPSHOT_TRANSIENT_KEYS.length; i++) snap.removeTag(SNAPSHOT_TRANSIENT_KEYS[i]);
        snap.setString("id", name);
        int variant = target instanceof net.minecraft.entity.passive.EntitySheep
                ? ((net.minecraft.entity.passive.EntitySheep) target).getFleeceColor() : -1;
        return addMobLine(real, name, variant, snap, rowOut);
    }

    /**
     * 取出（mob-store-design §1，D1 拍板）：从尾部 pop n 个快照，逐只回放到真实世界。
     * 快照一次性消费（UUID 不重复 spawn）；S 减 n，S==0 且 captives 空 → 删行（防空行白产）。
     * 命令产线行（无快照）拒绝取出，响亮不静默。
     */
    public static String releaseMob(net.minecraft.world.World real, net.minecraft.entity.player.EntityPlayer p,
                                    carliber.value.FacilityLine l, int n) {
        if (l == null || !"mob".equals(l.type)) return "不是 mob 行";
        if (l.captives.isEmpty()) {
            return l.error != null ? ("不可取出: " + l.error)
                    : "不可取出：该行为命令创建的产线（无个体快照），用手杖捕捉入库";
        }
        n = Math.max(1, Math.min(n, l.captives.size()));
        java.util.Random rand = real.rand != null ? real.rand : new java.util.Random();
        for (int i = 0; i < n; i++) {
            net.minecraft.nbt.NBTTagCompound snap = (net.minecraft.nbt.NBTTagCompound) l.captives.remove(l.captives.size() - 1);
            net.minecraft.entity.Entity e = EntityList.createEntityFromNBT(snap, real);
            if (e == null) {
                l.error = "快照回放失败: " + l.subject;
                continue; // 记错不中断整批（快照已 pop，损失如实可见）
            }
            // 覆写落点：玩家附近 ±1.5；朝向随机
            e.setLocationAndAngles(
                    p.posX + (rand.nextDouble() - 0.5) * 3.0,
                    p.posY,
                    p.posZ + (rand.nextDouble() - 0.5) * 3.0,
                    rand.nextFloat() * 360.0F, 0.0F);
            real.spawnEntityInWorld(e);
        }
        l.S = Math.max(0, l.S - n);
        carliber.value.FacilityHub hub = carliber.value.FacilityHub.get();
        boolean gone = l.S == 0 && l.captives.isEmpty() && l.error == null;
        if (gone && hub != null) hub.lines.remove(l); // 空行删行（S=0 留行会被 runRound max(1,S) 白产）
        if (hub != null) hub.markDirty();
        return null;
    }

    /** R3（StorageData.applyInfiniteRules 注释挂钩）：设施有牛 → 牛奶 INF */
    private static void applyMilkInf(net.minecraft.world.World real) {
        carliber.value.StorageData st = carliber.value.StorageData.get(real);
        if (st == null) return;
        String uid = st.uidOf(new ItemStack(Items.milk_bucket));
        st.counts.put(uid, Long.valueOf(carliber.value.StorageData.INF));
        st.markDirty();
        cpw.mods.fml.common.FMLLog.info("[carliber] R3: facility has a cow -> milk INF (%s)", uid);
    }

    private static Block blockFor(ItemStack stack) {
        Item item = stack.getItem();
        Block b = Block.getBlockFromItem(item);
        if (b != null && b != Blocks.air) return b;
        if (item instanceof IPlantable) {
            try {
                Block p = ((IPlantable) item).getPlant(world(), CX, BASE, CZ);
                if (p != null && p != Blocks.air) return p;
            } catch (Throwable t) {
                cpw.mods.fml.common.FMLLog.warning("[carliber] IPlantable#getPlant failed: %s",
                        String.valueOf(t));
            }
        }
        // 种子类物品：扫注册表，找出在某个 meta 掉出该物品的方块（运行时推导，不写掉落表）
        for (Object o : Block.blockRegistry) {
            if (!(o instanceof Block)) continue;
            Block cand = (Block) o;
            for (int m = 0; m <= 15; m++) {
                try {
                    if (cand.getItemDropped(m, RAND, 0) == item) return cand;
                } catch (Throwable t) {
                    break; // 该方块的 meta 越界即止
                }
            }
        }
        return null;
    }

    private static String resolveCrop(Block b, FacilityLine.Template out) {
        SandboxWorld w = world();
        clearSandbox();
        try {
            int soil = chooseSoil(b, 0);
            out.soilId = soil;
            place(CX, BASE, CZ, b, 0);
            out.blockMeta = growMeta(b);
            return null;
        } catch (Throwable t) {
            return fail(t);
        } finally {
            clearSandbox();
        }
    }

    private static String resolveFlower(Block b, FacilityLine.Template out) {
        // 原版花系：非 IGrowable、无成熟 meta → 盆栽分株（§4.3，自定规则：每周期 2 朵自身）
        SandboxWorld w = world();
        clearSandbox();
        try {
            out.soilId = chooseSoil(b, 0);
            place(CX, BASE, CZ, b, 0);
            out.blockMeta = 0;
            out.flowerLike = true;
            return null;
        } catch (Throwable t) {
            return fail(t);
        } finally {
            clearSandbox();
        }
    }

    private static String resolveTree(Block b, ItemStack subject, FacilityLine.Template out) {
        if (!(b instanceof BlockSapling)) return "不支持：该物品不是树苗方块";
        SandboxWorld w = world();
        clearSandbox();
        try {
            out.sapling = true;
            out.soilId = chooseSoil(b, 0);
            int meta = subject.getItemDamage();
            place(CX, BASE, CZ, b, meta);
            ((BlockSapling) b).func_149878_d(w, CX, BASE, CZ, RAND);

            Block leavesSample = null;
            int leavesMeta = 0;
            Map<Integer, int[]> logs = new LinkedHashMap<Integer, int[]>();
            Map<Integer, int[]> leaves = new LinkedHashMap<Integer, int[]>();
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    for (int dy = 0; dy < 24; dy++) {
                        int x = CX + dx, y = BASE + dy, z = CZ + dz;
                        Block blk = w.getBlock(x, y, z);
                        if (blk == Blocks.air) continue;
                        int bm = w.getBlockMetadata(x, y, z);
                        // 键 = id<<4|meta，保持首次出现顺序
                        Map<Integer, int[]> bag = (blk instanceof BlockLeavesBase) ? leaves : logs;
                        if (blk instanceof BlockLeavesBase && leavesSample == null) {
                            leavesSample = blk;
                            leavesMeta = bm;
                        }
                        Integer key = Integer.valueOf((Block.getIdFromBlock(blk) << 4) | (bm & 15));
                        int[] e = bag.get(key);
                        if (e == null) {
                            e = new int[]{Block.getIdFromBlock(blk), bm & 15, 0};
                            bag.put(key, e);
                        }
                        e[2]++;
                    }
                }
            }
            if (logs.isEmpty() && leaves.isEmpty()) return "不支持：树苗未长成（沙箱内无方块）";

            out.logIds = new int[logs.size()];
            out.logMetas = new int[logs.size()];
            out.logCounts = new int[logs.size()];
            int i = 0;
            for (int[] e : logs.values()) {
                out.logIds[i] = e[0];
                out.logMetas[i] = e[1];
                out.logCounts[i] = e[2];
                i++;
            }
            out.leafIds = new int[leaves.size()];
            out.leafMetas = new int[leaves.size()];
            out.leafCounts = new int[leaves.size()];
            out.leafDenoms = new int[leaves.size()];
            i = 0;
            for (int[] e : leaves.values()) {
                out.leafIds[i] = e[0];
                out.leafMetas[i] = e[1];
                out.leafCounts[i] = e[2];
                out.leafDenoms[i] = leafDenom(Block.getBlockById(e[0]), e[1]);
                i++;
            }
            if (leavesSample == null) {
                cpw.mods.fml.common.FMLLog.info("[carliber] tree %s produced no leaves (meta %s)",
                        new Object[]{Block.blockRegistry.getNameForObject(b), Integer.valueOf(leavesMeta)});
            }
            return null;
        } catch (Throwable t) {
            return fail(t);
        } finally {
            clearSandbox();
        }
    }

    private static String resolveGraft(Block b, ItemStack subject, FacilityLine.Template out) {
        SandboxWorld w = world();
        clearSandbox();
        try {
            out.graft = true;
            out.graftId = Block.getIdFromBlock(b);
            out.graftMeta = subject.getItemDamage();

            // 宿主放上方一格，updateTick 生出的果实方块落在下方。
            // 每轮重放宿主：树叶系 updateTick 会因“附近无原木”自毁，不重放就永远不在位
            Block fruit = null;
            for (int i = 0; i < 512; i++) {
                w.setBlockToAir(CX, BASE, CZ);
                place(CX, BASE + 1, CZ, b, out.graftMeta);
                b.updateTick(w, CX, BASE + 1, CZ, RAND);
                Block g = w.getBlock(CX, BASE, CZ);
                if (g != Blocks.air && g != b) {
                    fruit = g;
                    break;
                }
            }
            if (fruit == null) return "不支持：宿主 updateTick 未生成果实方块（512 次未命中）";
            out.fruitId = Block.getIdFromBlock(fruit);

            int meta = growMeta(fruit); // 果实方块自己推熟（IGrowable），提高可采 meta
            ItemStack product = productOf(fruit, meta);
            if (product == null) return "不支持：果实方块无法解析产物（getDrops 与 ItemStack 字段都为空）";
            out.productId = Item.getIdFromItem(product.getItem());
            out.productMeta = product.getItemDamage();
            return null;
        } catch (Throwable t) {
            return fail(t);
        } finally {
            clearSandbox();
        }
    }

    // ---------------------------------------------------------------- settle

    /** 一株一轮结算，产出塞进 out（真掷，不使用期望值）。mob = 沙箱击杀一个个体 */
    public static void settle(FacilityLine line, List<ItemStack> out) {
        FacilityLine.Template t = line.tpl;
        if (t.bee) {
            settleBee(line, t, out);
            return;
        }
        if (t.fishBait) {
            settleFishPool(line, t, out);
            return;
        }
        if (t.fish) {
            settleFish(t, out);
            return;
        }
        if (t.mob) {
            if (t.mobName != null) killOne(t.mobName, t, out);
            return;
        }
        if (t.sapling) settleTree(t, out);
        else if (t.graft) settleGraft(t, out);
        else if (t.flowerLike) settleFlower(t, out);
        else settleCrop(t, out);
    }

    /**
     * 钓鱼形态（FORM_FISH）：一次调用 = 一次抛竿的收获。
     *
     * 原版：直接调 Forge 公共 API `FishingHooks.getRandomFishable(rand, f, luck, lure)`
     * （forgeBin 字节码实证：`EntityFishHook.func_146033_f` 就是这一句；三张权重表是
     * `EntityFishHook.field_146039_d/e/f`，其它 mod 可用 addFish/addJunk/addTreasure 增删，
     * 所以读 API 而不读表 = 自动跟随整合包改写）。luck/lure 传 0：虚拟设施没有竿，不计附魔。
     *
     * 魔法金属：`ManaMetalAPI.FishingList: List<FishPrey>`（public static，`EntityFishHookMana.getFishPrey`
     * 实证就是按 weight 从中抽）。这里只按 weight 抽，不看 `minPower`/`minLV`/`water` 门槛
     * （虚拟钓鱼不持竿、无水域、不读玩家技能；作弊向口径）。
     */
    private static void settleFish(FacilityLine.Template t, List<ItemStack> out) {
        if (t.fishMmm) settleFishMmm(t, out);
        else settleFishVanilla(out);
    }

    private static void settleFishVanilla(List<ItemStack> out) {
        ItemStack s = net.minecraftforge.common.FishingHooks.getRandomFishable(RAND, RAND.nextFloat(), 0, 0);
        if (s != null && s.getItem() != null) out.add(s);
    }

    /** MMM 钓鱼：只抽「水域匹配 + 竿力度够」的 FishPrey，再按 weight 掷。 */
    private static void settleFishMmm(FacilityLine.Template t, List<ItemStack> out) {
        List<?> list = mmmFishList();
        if (list == null) return; // mod 缺席
        int n = list.size();
        int[] w = new int[n];
        for (int i = 0; i < n; i++) {
            Object prey = list.get(i);
            if (!waterMatches(prey, t.fishWater) || !powerMatches(prey, t.fishPower)) continue;
            Object wt = fieldOf(prey, "weight");
            w[i] = wt instanceof Number ? Math.max(0, ((Number) wt).intValue()) : 0;
        }
        int total = FishWeight.sum(w);
        if (total <= 0) return;
        int idx = FishWeight.pick(w, RAND.nextInt(total));
        if (idx < 0) return;
        Object fish = fieldOf(list.get(idx), "fish");
        if (fish instanceof ItemStack) {
            ItemStack s = (ItemStack) fish;
            if (s.getItem() != null) out.add(s.copy());
        }
    }

    /** FishPrey.water 与选中水域名相等匹配；选中 any / 空 = 全放行（原版竿）。 */
    private static boolean waterMatches(Object prey, String water) {
        if (water == null || water.length() == 0 || "any".equalsIgnoreCase(water)) return true;
        Object w = fieldOf(prey, "water");
        return w instanceof Enum && ((Enum<?>) w).name().equalsIgnoreCase(water);
    }

    /** FishPrey.minPower <= 竿力度。 */
    private static boolean powerMatches(Object prey, int power) {
        Object mp = fieldOf(prey, "minPower");
        int need = mp instanceof Number ? ((Number) mp).intValue() : 0;
        return need <= power;
    }

    private static List<?> mmmFishList() {
        try {
            Object v = Class.forName("project.studio.manametalmod.ManaMetalAPI").getField("FishingList").get(null);
            return v instanceof List ? (List<?>) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** MMM 竿识别：按接口 project.studio.manametalmod.api.IFishIngRod（mod 缺席恒 false）。 */
    public static boolean isMmmRod(Item item) {
        if (item == null) return false;
        try {
            return Class.forName("project.studio.manametalmod.api.IFishIngRod").isInstance(item);
        } catch (Throwable t) {
            return false;
        }
    }

    /** MMM 竿的 FishPower（public float 字段）；读不到 -1。 */
    public static int rodPower(Item item) {
        Object v = fieldOf(item, "FishPower");
        return v instanceof Number ? ((Number) v).intValue() : -1;
    }

    /** 该竿力度下真实存在的群系（从 FishingList 收集，而非硬编码 22 个枚举）。 */
    public static List<String> waterNamesFor(int power) {
        java.util.TreeSet<String> s = new java.util.TreeSet<String>();
        List<?> l = mmmFishList();
        if (l != null) {
            for (int i = 0; i < l.size(); i++) {
                Object p = l.get(i);
                if (!powerMatches(p, power)) continue;
                Object w = fieldOf(p, "water");
                if (w instanceof Enum) s.add(((Enum<?>) w).name().toLowerCase(java.util.Locale.ROOT));
            }
        }
        return new java.util.ArrayList<String>(s);
    }

    /** 反射读字段（含 private，逐父类找）；找不到/抛异常返回 null。 */
    private static Object fieldOf(Object target, String name) {
        if (target == null) return null;
        try {
            java.lang.reflect.Field f = null;
            Class<?> c = target.getClass();
            while (f == null && c != null) {
                try { f = c.getDeclaredField(name); } catch (NoSuchFieldException e) { c = c.getSuperclass(); }
            }
            if (f == null) return null;
            f.setAccessible(true);
            return f.get(target);
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 钓鱼产线求解（鱼竿决定掉落体系，12-17 原话）：
     *  - 原版竿（Items.fishing_rod）→ Forge FishingHooks 三表，群系不参与
     *  - 魔法金属竿（实现 IFishIngRod）→ FishingList，群系必选、按 FishPower 过滤 minPower
     */
    public static String resolveFishRod(ItemStack rod, String water, FacilityLine.Template out) {
        if (rod == null || rod.getItem() == null) return "鱼竿为空";
        Item it = rod.getItem();
        boolean mmm = isMmmRod(it);
        if (!mmm && it != net.minecraft.init.Items.fishing_rod) {
            return "不是鱼竿：" + it.getUnlocalizedName() + "（只接受原版 minecraft:fishing_rod 或魔法金属竿）";
        }
        out.fish = true;
        out.fishMmm = mmm;
        out.fishWater = "";
        out.fishPower = 0;
        if (!mmm) return null; // 原版三表不分水域
        int pw = rodPower(it);
        if (pw < 0) return "魔法金属竿缺 FishPower 字段（版本不符）";
        out.fishPower = pw;
        List<?> list = mmmFishList();
        if (list == null || list.isEmpty()) return "魔法金属鱼表不可用（FishingList 空/解析不到）";
        String w = water == null ? "" : water.trim().toLowerCase(java.util.Locale.ROOT);
        List<String> names = waterNamesFor(pw);
        if (w.length() == 0) return "魔法金属竿必须选群系，该竿可钓：" + names;
        if (!"any".equals(w) && !names.contains(w)) {
            return "该竿力度下没有群系 " + w + "，可钓：" + names;
        }
        out.fishWater = w;
        return null;
    }

    /**
     * 虚拟蜂箱求解（养蜂设施，用户 2027-01-02 口径）：蜂后只做标记，不消耗耐久/不扣花/无档位/不产幼虫，
     * 只产主产物蜜脾。蜂后 meta（damage）决定蜜脾 meta（TileEntityBeehive.production 字节码实证）。
     */
    public static String resolveBee(ItemStack queen, FacilityLine.Template out) {
        if (queen == null || queen.getItem() == null) return "蜂后为空";
        try {
            Class<?> c = Class.forName("project.studio.manametalmod.produce.beekeeping.ItemBeeQueen");
            if (!c.isInstance(queen.getItem())) return "不是蜂后：需魔法金属女王蜂（ItemBeeQueen）";
        } catch (Throwable t) {
            return "魔法金属未加载（ItemBeeQueen 不存在）";
        }
        if (mmmBeeItem("honeycomb") == null) return "魔法金属蜂巢物品缺失（BeekeepingCore.honeycomb）";
        if (mmmBeeItem("Pollen") == null) return "魔法金属花粉物品缺失（BeekeepingCore.Pollen）";
        if (mmmBeeTreasure() == null) return "魔法金属生产宝藏物品缺失（TreasurehuntCore.ItemProduceTreasure）";
        if (mmmBeeCoin(2) == null) return "魔法金属养蜂硬币不可用（ItemCoinSpecial.CoinTypes.Bee）";
        out.bee = true;
        out.beeDamage = queen.getItemDamage();
        return null;
    }

    /** 虚拟鱼池求解：只要物品是 MMM 鱼饵（ItemFishBait，静态 getpower(meta)）就算通过。 */
    public static String resolveFishPool(ItemStack bait, FacilityLine.Template out) {
        if (bait == null || bait.getItem() == null) return "鱼饵为空";
        if (baitPower(bait) <= 0) return "不是魔法金属鱼饵（ItemFishBait.getpower 读不到）";
        out.fishBait = true;
        out.fishFood = 0;
        out.fishEggs = 0;
        return null;
    }

    /** 鱼饵鱼值（MMM ItemFishBait.getpower(meta)，静态）；非饵/mod 缺席 -1。 */
    public static int baitPower(ItemStack bait) {
        if (bait == null || bait.getItem() == null) return -1;
        try {
            Class<?> c = Class.forName("project.studio.manametalmod.produce.fishing.ItemFishBait");
            if (!c.isInstance(bait.getItem())) return -1;
            Object v = c.getMethod("getpower", int.class).invoke(null, bait.getItemDamage());
            return v instanceof Number ? ((Number) v).intValue() : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** MMM 鱼池实证：一个鱼饵 +1000 鱼值（TileEntityFishPool.addfishfood）；满 1000 产 1 卵。 */
    private static final int FISH_FOOD_PER_EGG = 1000;

    /**
     * 虚拟鱼池结算（一次 = 一个周期）：
     * 扣 1 个饵 → fishFood += 饵值 → 每满 1000 产 1 卵 → 卵满阈值转 1 条活鱼。
     * 纯计数，不占方块/格子。饵不足时写 line.error（显式失败不静默）。
     */
    private static void settleFishPool(FacilityLine line, FacilityLine.Template t, List<ItemStack> out) {
        carliber.value.StorageData st = carliber.value.StorageData.get(
                net.minecraftforge.common.DimensionManager.getWorld(0));
        if (st == null || line.subject == null) return;
        if (st.count(line.subject) <= 0) {
            line.error = "缺饵: " + line.subject;
            return;
        }
        int power = baitPower(st.protoStack(line.subject));
        if (power <= 0) {
            line.error = "鱼饵不可识别: " + line.subject;
            return;
        }
        if (st.withdraw(line.subject, 1) <= 0) {
            line.error = "缺饵: " + line.subject;
            return;
        }
        t.fishFood += power;
        Item egg = mmmFishItem("fish_egg");
        Item life = mmmFishItem("fish_M3_Life");
        if (egg == null || life == null) {
            line.error = "魔法金属鱼/卵物品缺失";
            return;
        }
        while (t.fishFood >= FISH_FOOD_PER_EGG) {
            t.fishFood -= FISH_FOOD_PER_EGG;
            out.add(new ItemStack(egg, 1, 0));
            t.fishEggs++;
        }
        int per = Math.max(1, carliber.CarliberMod.fishEggsPerFish);
        while (t.fishEggs >= per) {
            t.fishEggs -= per;
            out.add(new ItemStack(life, 1, 0));
        }
    }

    /**
     * 虚拟蜂箱结算：照 TileEntityBeehive.production 的 12 分支（去掉幼虫）：
     * 0=幼虫（用户口径不产 → 空过）；1=花粉×2；2..11 → 1/200000 财宝 meta 6/7，否则蜜脾 meta=damage*2 或 *2+1；
     * 每次成功产出附 2 个养蜂硬币（原版 coin_count+=2 上限 200/400 的简化直发）。
     */
    private static void settleBee(FacilityLine line, FacilityLine.Template t, List<ItemStack> out) {
        Item hc = mmmBeeItem("honeycomb");
        if (hc == null) {
            line.error = "魔法金属蜂巢物品缺失";
            return;
        }
        int r = RAND.nextInt(12);
        if (r == 0) return; // 原版幼虫分支；用户口径「不产出幼虫」→ 空过（不给金币）
        if (r == 1) {
            Item pollen = mmmBeeItem("Pollen");
            if (pollen == null) { line.error = "魔法金属花粉物品缺失"; return; }
            out.add(new ItemStack(pollen, 2));
        } else if (RAND.nextInt(200000) == 0) {
            Item treasure = mmmBeeTreasure();
            if (treasure == null) { line.error = "魔法金属生产宝藏物品缺失"; return; }
            out.add(new ItemStack(treasure, 1, 6 + RAND.nextInt(2)));
        } else {
            out.add(new ItemStack(hc, 1, t.beeDamage * 2 + RAND.nextInt(2)));
        }
        ItemStack coin = mmmBeeCoin(2);
        if (coin == null) line.error = "魔法金属养蜂硬币不可用";
        else out.add(coin);
    }

    private static Item mmmBeeTreasure() {
        try {
            Object v = Class.forName("project.studio.manametalmod.treasurehunt.TreasurehuntCore")
                    .getField("ItemProduceTreasure").get(null);
            return v instanceof Item ? (Item) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 养蜂硬币：ItemCoinSpecial.getTheCoinDropItems(CoinTypes.Bee, n) = new ItemStack(ItemCoins, n, Bee.ordinal())。 */
    private static ItemStack mmmBeeCoin(int n) {
        try {
            Class<?> ct = Class.forName("project.studio.manametalmod.items.ItemCoinSpecial$CoinTypes");
            Object bee = null;
            Object[] vals = ct.getEnumConstants();
            for (int i = 0; vals != null && i < vals.length; i++) {
                if ("Bee".equals(((Enum<?>) vals[i]).name())) bee = vals[i];
            }
            if (bee == null) return null;
            Object v = Class.forName("project.studio.manametalmod.items.ItemCoinSpecial")
                    .getMethod("getTheCoinDropItems", ct, int.class).invoke(null, bee, Integer.valueOf(n));
            return v instanceof ItemStack ? (ItemStack) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Item mmmBeeItem(String field) {
        try {
            Object v = Class.forName("project.studio.manametalmod.produce.beekeeping.BeekeepingCore")
                    .getField(field).get(null);
            return v instanceof Item ? (Item) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Item mmmFishItem(String field) {
        try {
            Object v = Class.forName("project.studio.manametalmod.produce.fishing.FishingCore")
                    .getField(field).get(null);
            return v instanceof Item ? (Item) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 钓鱼/鱼池的 describe 行。
     */
    private static String describeFish(FacilityLine.Template t) {
        if (t.fishBait) {
            return "虚拟鱼池 · 每周期耗 1 饵，1000 鱼值 = 1 卵，" + Math.max(1, carliber.CarliberMod.fishEggsPerFish)
                    + " 卵长成 1 条活鱼（已囤卵 " + t.fishEggs + "）";
        }
        if (!t.fishMmm) return "原版钓鱼（原版鱼竿）· 每次抛竿掷一次（Forge 三表）";
        return "魔法金属钓鱼 · 竿力度 " + t.fishPower + " · 群系 " + t.fishWater + " · 每次抛竿掷一次";
    }

    /**
     * 沙箱击杀一个个体（D 形态）：新建实体 → 成年 → recentlyHit=100（稀有掉落掷点）
     * → 剪毛（IShearable）→ 无主体致命击杀 → 读 capturedDrops。
     *
     * 依据（forgeBin 字节码实证 2026-12-04）：EntityLivingBase.onDeath 自己置
     * captureDrops=true→clear→dropFewItems/dropEquipment/dropRareDrop→false，
     * 然后【总是】触发 ForgeHooks.onLivingDrops(this, source, this.capturedDrops, …)
     * —— mod 的 LivingDropsEvent 改写直接写进 capturedDrops 列表；事件未取消才逐个
     * spawnEntityInWorld，而沙箱拒绝一切 spawn（实体永不泄漏，§2 纪律 2）。
     * attackEntityFrom 同步走完 onDeath（同调用栈），返回后读列表即全链结果。
     */
    private static void killOne(String name, FacilityLine.Template t, List<ItemStack> out) {
        SandboxWorld w = world();
        try {
            Entity e = EntityList.createEntityByName(name, w);
            if (e == null || !(e instanceof EntityLivingBase)) return;
            EntityLivingBase liv = (EntityLivingBase) e;
            liv.setLocationAndAngles(CX + 0.5D, BASE + 1, CZ + 0.5D, 0.0F, 0.0F);
            if (liv instanceof EntityAgeable) ((EntityAgeable) liv).setGrowingAge(0); // func_146066_aG = !isChild
            if (t.mobVariant >= 0 && liv instanceof EntitySheep) ((EntitySheep) liv).setFleeceColor(t.mobVariant);
            if (RECENTLY_HIT != null) {
                try { RECENTLY_HIT.setInt(liv, 100); } catch (Throwable ignored) {} // protected 字段，反射置位
            }
            if (t.shearable && liv instanceof IShearable) {
                IShearable sh = (IShearable) liv;
                if (sh.isShearable(SHEARS, w, CX, BASE, CZ)) {
                    java.util.ArrayList wool = sh.onSheared(SHEARS, w, CX, BASE, CZ, 0);
                    if (wool != null) {
                        for (int i = 0; i < wool.size(); i++) {
                            Object o = wool.get(i);
                            if (o instanceof ItemStack) out.add((ItemStack) o);
                        }
                    }
                }
            }
            // 无主体伤害源：looting 恒 0、无复仇链/援军（§设计安全边界）；Float.MAX_VALUE 绕过重伤抗性分支
            boolean died = liv.attackEntityFrom(DamageSource.generic, Float.MAX_VALUE);
            if (!died || liv.getHealth() > 0.0F) {
                cpw.mods.fml.common.FMLLog.warning("[carliber] sandbox kill failed (invulnerable?): %s", name);
                return;
            }
            List drops = liv.capturedDrops;
            if (drops == null) return;
            for (int i = 0; i < drops.size(); i++) {
                Object o = drops.get(i);
                if (o instanceof EntityItem) {
                    ItemStack s = ((EntityItem) o).getEntityItem();
                    if (s != null) out.add(s);
                }
            }
        } catch (Throwable ex) {
            cpw.mods.fml.common.FMLLog.warning("[carliber] facility mob kill failed: %s", String.valueOf(ex));
        }
    }

    private static void settleCrop(FacilityLine.Template t, List<ItemStack> out) {
        Block b = Block.getBlockById(t.blockId);
        if (b == null) return;
        SandboxWorld w = world();
        try {
            w.setBlock(CX, BASE, CZ, b, t.blockMeta, 0);
            List drops = b.getDrops(w, CX, BASE, CZ, t.blockMeta, 0);
            if (drops != null) {
                for (Object o : drops) {
                    if (o instanceof ItemStack) out.add((ItemStack) o);
                }
            }
        } catch (Throwable e) {
            cpw.mods.fml.common.FMLLog.warning("[carliber] facility crop settle failed: %s", String.valueOf(e));
        } finally {
            w.setBlockToAir(CX, BASE, CZ);
        }
    }

    private static void settleFlower(FacilityLine.Template t, List<ItemStack> out) {
        // 自定规则（§4.3）：每株每周期 2 朵自身，与神秘花 1 花→2 花瓣同比率
        Item item = Item.getItemById(t.itemId);
        if (item == null) return;
        out.add(new ItemStack(item, 2, t.itemMeta));
    }

    private static void settleTree(FacilityLine.Template t, List<ItemStack> out) {
        for (int i = 0; i < t.logIds.length; i++) {
            Block log = Block.getBlockById(t.logIds[i]);
            if (log == null) continue;
            Item item = Item.getItemFromBlock(log);
            if (item != null) out.add(new ItemStack(item, t.logCounts[i], t.logMetas[i]));
        }
        for (int i = 0; i < t.leafIds.length; i++) {
            Block leaf = Block.getBlockById(t.leafIds[i]);
            if (leaf == null) continue;
            int denom = t.leafDenoms[i] > 0 ? t.leafDenoms[i] : leafDenom(leaf, t.leafMetas[i]);
            if (denom <= 0) continue;
            Item drop = null;
            int dmg = 0;
            try {
                drop = leaf.getItemDropped(t.leafMetas[i], RAND, 0);
                dmg = leaf.damageDropped(t.leafMetas[i]);
            } catch (Throwable e) {
                continue;
            }
            if (drop == null || drop == Item.getItemFromBlock(Blocks.air)) continue;
            for (int n = 0; n < t.leafCounts[i]; n++) {
                if (RAND.nextInt(denom) == 0) out.add(new ItemStack(drop, 1, dmg));
            }
        }
    }

    private static void settleGraft(FacilityLine.Template t, List<ItemStack> out) {
        Block host = Block.getBlockById(t.graftId);
        if (host == null) return;
        SandboxWorld w = world();
        try {
            w.setBlock(CX, BASE + 1, CZ, host, t.graftMeta, 0);
            w.setBlockToAir(CX, BASE, CZ);
            host.updateTick(w, CX, BASE + 1, CZ, RAND);
            Block g = w.getBlock(CX, BASE, CZ);
            if (g != Blocks.air && Block.getIdFromBlock(g) == t.fruitId) {
                Item item = Item.getItemById(t.productId);
                if (item != null) out.add(new ItemStack(item, 1, t.productMeta));
            }
        } catch (Throwable e) {
            cpw.mods.fml.common.FMLLog.warning("[carliber] facility graft settle failed: %s", String.valueOf(e));
        } finally {
            w.setBlockToAir(CX, BASE + 1, CZ);
            w.setBlockToAir(CX, BASE, CZ);
        }
    }

    // ---------------------------------------------------------------- helpers

    private static int chooseSoil(Block b, int meta) {
        SandboxWorld w = world();
        Block[] soils = {Blocks.farmland, Blocks.dirt, Blocks.grass, Blocks.sand, Blocks.soul_sand};
        for (int i = 0; i < soils.length; i++) {
            w.setBlock(CX, BASE - 1, CZ, soils[i], 0, 0);
            try {
                if (b.canBlockStay(w, CX, BASE, CZ)) return Block.getIdFromBlock(soils[i]);
            } catch (Throwable t) {
                // 该底土探测异常不影响继续试下一种
            }
        }
        return Block.getIdFromBlock(Blocks.dirt);
    }

    /** 用方块自己的骨粉逻辑推熟，返回最终 meta（零硬编码表） */
    private static int growMeta(Block b) {
        SandboxWorld w = world();
        if (b instanceof IGrowable) {
            IGrowable g = (IGrowable) b;
            for (int i = 0; i < 128; i++) {
                if (!g.func_149851_a(w, CX, BASE, CZ, false)) break;
                g.func_149853_b(w, RAND, CX, BASE, CZ);
            }
        }
        return w.getBlockMetadata(CX, BASE, CZ);
    }

    private static int leafDenom(Block leaf, int meta) {
        if (LEAF_DENOM == null) return 20;
        try {
            Object v = LEAF_DENOM.invoke(leaf, Integer.valueOf(meta));
            return ((Integer) v).intValue();
        } catch (Throwable t) {
            return 20;
        }
    }

    /** 果实方块的产物：先问 getDrops，空则读它的 public ItemStack 字段（berry 类） */
    private static ItemStack productOf(Block fruit, int meta) {
        SandboxWorld w = world();
        try {
            List drops = fruit.getDrops(w, CX, BASE, CZ, meta, 0);
            if (drops != null) {
                for (Object o : drops) {
                    if (o instanceof ItemStack) return ((ItemStack) o).copy();
                }
            }
        } catch (Throwable t) {
            cpw.mods.fml.common.FMLLog.warning("[carliber] fruit getDrops failed: %s", String.valueOf(t));
        }
        Field[] fields = fruit.getClass().getFields();
        for (int i = 0; i < fields.length; i++) {
            if (fields[i].getType() != ItemStack.class) continue;
            try {
                Object v = fields[i].get(fruit);
                if (v instanceof ItemStack) return ((ItemStack) v).copy();
            } catch (Throwable t) {
                // 读不到该字段就换下一个
            }
        }
        return null;
    }

    /** 把方块放进沙箱 */
    private static void place(int x, int y, int z, Block b, int meta) {
        world().setBlock(x, y, z, b, meta, 0);
    }

    /** 清掉沙箱区域里的一切方块（树会长出 7×24×7 的一片，必须整区清，§2 纪律 2/4）。
     *  实体不进沙箱：SandboxWorld#spawnEntityInWorld 一律拒绝。 */
    private static void clearSandbox() {
        SandboxWorld w = world();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dy = -1; dy < 24; dy++) {
                    w.setBlockToAir(CX + dx, BASE + dy, CZ + dz);
                }
            }
        }
    }

    private static String fail(Throwable t) {
        cpw.mods.fml.common.FMLLog.warning("[carliber] facility resolve failed: %s", String.valueOf(t));
        return "不支持：" + t.getClass().getSimpleName() + ": " + t.getMessage();
    }

    /** probe 输出：模板摘要，供 /carliber facility probe 打印 */
    public static String describe(FacilityLine.Template t) {
        StringBuilder sb = new StringBuilder();
        if (t.bee) {
            sb.append("虚拟蜂箱 · 每周期 12 分支：蜜脾 meta=").append(t.beeDamage * 2).append('/')
                    .append(t.beeDamage * 2 + 1).append("、花粉×2、1/200000 财宝、不产幼虫 + 每次成功附 2 养蜂币")
                    .append("（蜂后只做标记不消耗）");
        } else if (t.fish) {
            sb.append(describeFish(t));
        } else if (t.mob) {
            sb.append("生物 ").append(t.mobName).append(t.shearable ? " 剪毛+击杀" : " 击杀")
                    .append(" 产物(试杀快照)=");
            for (int i = 0; i < t.mobProdIds.length; i++) {
                sb.append(name(Item.getItemById(t.mobProdIds[i]), t.mobProdMetas[i], t.mobProdCounts[i]));
            }
            if (t.mobVariant >= 0) sb.append(" 变体=").append(t.mobVariant);
            if (t.infMilk) sb.append(" 牛奶=\u221e(R3)");
        } else if (t.sapling) {
            sb.append("树 树干=");
            for (int i = 0; i < t.logIds.length; i++) {
                sb.append(name(Block.getBlockById(t.logIds[i]), t.logMetas[i], t.logCounts[i]));
            }
            sb.append(" 树叶=").append(t.leafTotal());
            for (int i = 0; i < t.leafIds.length; i++) {
                sb.append(" [").append(Block.blockRegistry.getNameForObject(Block.getBlockById(t.leafIds[i])))
                        .append('/').append(t.leafMetas[i]).append('x').append(t.leafCounts[i])
                        .append(" 1/").append(t.leafDenoms[i]).append(']');
            }
        } else if (t.graft) {
            sb.append("宿主=").append(Block.blockRegistry.getNameForObject(Block.getBlockById(t.graftId)))
                    .append(" 果实方块=").append(t.fruitId <= 0 ? "?" : Block.blockRegistry.getNameForObject(Block.getBlockById(t.fruitId)))
                    .append(" 产物=").append(name(Item.getItemById(t.productId), t.productMeta, 1));
        } else if (t.flowerLike) {
            sb.append("花分株 每株每周期 2 朵自身 ").append(name(Item.getItemById(t.itemId), t.itemMeta, 1));
        } else {
            sb.append("作物 方块=").append(Block.blockRegistry.getNameForObject(Block.getBlockById(t.blockId)))
                    .append(" 成熟meta=").append(t.blockMeta).append(" 底土=")
                    .append(Block.blockRegistry.getNameForObject(Block.getBlockById(t.soilId)));
        }
        return sb.toString();
    }

    private static String name(Block b, int meta, int count) {
        if (b == null) return "?";
        return "[" + Block.blockRegistry.getNameForObject(b) + "/" + meta + "x" + count + "]";
    }

    private static String name(Item item, int meta, int count) {
        if (item == null) return "?";
        return "[" + Item.itemRegistry.getNameForObject(item) + "/" + meta + "x" + count + "]";
    }
}
