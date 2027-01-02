package carliber.value;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

/**
 * P2 反射接入其它 mod 能源协议: Mekanism J / Botania 魔力 / AE2 AE / MMM 魔法能·暗能·以太能。
 * 零硬依赖: Class.forName + Method 缓存(mod 缺席 available=false / kindOf=-1 / 其余回 0)。
 * 对外一律「源单位」(J / mana / AE / MG / DARK / AETHER), 换算回转走 Energy。
 * javap 依据见 doc/energy-systems.md:
 *  - Mek: transferEnergyToAcceptor(UNKNOWN, amt) 特判 UNKNOWN 放行并返回实际接收量,
 *    不看 canReceiveEnergy(它只查 consumingSides, UNKNOWN 恒 false)。
 *  - Botania: 只接 IManaPool; TilePool.recieveMana(n) 是 clamp 到 [0, manaCap], 传负数 = 扣。
 *  - AE2: 只接 isAEPublicPowerStorage()=true 且非 isInfinite(); injectAEPower 返回未注入余量,
 *    extractAEPower 返回实际提取量; 倍率固定 PowerMultiplier.ONE。
 *  - MMM: Maker canOut/MaxOut/getEnergy/MaxOut 不看参数; Use 走内层 *Energy 的 get/add/remove。
 */
public final class EnergyReflect {

    // ---------------- 反射小工具 ----------------

    private static Class<?> cls(String name) {
        try {
            return Class.forName(name, false, EnergyReflect.class.getClassLoader());
        } catch (Throwable t) {
            return null;
        }
    }

    private static Method method(Class<?> c, String name, Class<?>... sig) {
        if (c == null) return null;
        try {
            return c.getMethod(name, sig);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Field field(Class<?> c, String name) {
        if (c == null) return null;
        try {
            return c.getField(name);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object staticField(Class<?> c, String name) {
        if (c == null) return null;
        try {
            return c.getField(name).get(null);
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------------- Mekanism ----------------

    private static final Class<?> MEK_STORAGE = cls("mekanism.api.energy.IStrictEnergyStorage");
    private static final Class<?> MEK_ACCEPTOR = cls("mekanism.api.energy.IStrictEnergyAcceptor");
    private static final Method MEK_GET = method(MEK_STORAGE, "getEnergy");
    private static final Method MEK_SET = method(MEK_STORAGE, "setEnergy", double.class);
    private static final Method MEK_MAX = method(MEK_STORAGE, "getMaxEnergy");
    private static final Method MEK_ACCEPT = method(MEK_ACCEPTOR, "transferEnergyToAcceptor",
            ForgeDirection.class, double.class);

    // ---------------- Botania ----------------

    private static final Class<?> MANA_POOL = cls("vazkii.botania.api.mana.IManaPool");
    private static final Class<?> MANA_TILE = cls("vazkii.botania.common.block.tile.mana.TilePool");
    private static final Method MANA_GET = method(MANA_POOL, "getCurrentMana");
    private static final Method MANA_RECEIVE = method(MANA_POOL, "recieveMana", int.class);
    private static final Field MANA_CAP = field(MANA_TILE, "manaCap");
    private static final long MANA_DEFAULT_CAP = 1000000L;

    // ---------------- AE2 ----------------

    private static final Class<?> AE_STORAGE = cls("appeng.api.networking.energy.IAEPowerStorage");
    private static final Class<?> AE_ACT = cls("appeng.api.config.Actionable");
    private static final Class<?> AE_PM = cls("appeng.api.config.PowerMultiplier");
    private static final Object AE_MODULATE = staticField(AE_ACT, "MODULATE");
    private static final Object AE_PM_ONE = staticField(AE_PM, "ONE");
    private static final Method AE_CUR = method(AE_STORAGE, "getAECurrentPower");
    private static final Method AE_MAX = method(AE_STORAGE, "getAEMaxPower");
    private static final Method AE_PUBLIC = method(AE_STORAGE, "isAEPublicPowerStorage");
    private static final Method AE_INFINITE = method(AE_STORAGE, "isInfinite");
    private static final Method AE_EXTRACT = method(AE_STORAGE, "extractAEPower", double.class, AE_ACT, AE_PM);
    private static final Method AE_INJECT = method(AE_STORAGE, "injectAEPower", double.class, AE_ACT);

    // ---------------- MMM 三能 (下标 = kind - Energy.MG) ----------------

    private static final String[] MMM_MAKER_NAME = {
            "project.studio.manametalmod.magicenergy.IMagicEnergyMaker",
            "project.studio.manametalmod.dark_magic.IDarkEnergyMaker",
            "project.studio.manametalmod.Lapuda.IAetherEnergyMaker"};
    private static final String[] MMM_USE_NAME = {
            "project.studio.manametalmod.magicenergy.IMagicEnergyUse",
            "project.studio.manametalmod.dark_magic.IDarkEnergyUse",
            "project.studio.manametalmod.Lapuda.IAetherEnergyUse"};
    private static final String[] MMM_ENERGY_NAME = {
            "project.studio.manametalmod.magicenergy.MagicEnergy",
            "project.studio.manametalmod.dark_magic.DarkEnergy",
            "project.studio.manametalmod.Lapuda.AetherEnergy"};

    private static final Class<?>[] MMM_MAKER = new Class<?>[3];
    private static final Class<?>[] MMM_USE = new Class<?>[3];
    private static final Class<?>[] MMM_ENERGY = new Class<?>[3];
    private static final Method[] MMM_MAKER_ENERGY = new Method[3];
    private static final Method[] MMM_USE_ENERGY = new Method[3];
    private static final Method[] MMM_MAKER_CAN_OUT = new Method[3];
    private static final Method[] MMM_MAKER_MAX_OUT = new Method[3];
    private static final Method[] MMM_MAKER_MAX = new Method[3];
    private static final Method[] MMM_USE_CAN_IMPORT = new Method[3];
    private static final Method[] MMM_USE_MAX = new Method[3];
    private static final Method[] MMM_E_GET = new Method[3];
    private static final Method[] MMM_E_ADD = new Method[3];
    private static final Method[] MMM_E_REMOVE = new Method[3];

    static {
        for (int i = 0; i < 3; i++) {
            MMM_MAKER[i] = cls(MMM_MAKER_NAME[i]);
            MMM_USE[i] = cls(MMM_USE_NAME[i]);
            MMM_ENERGY[i] = cls(MMM_ENERGY_NAME[i]);
            MMM_MAKER_ENERGY[i] = method(MMM_MAKER[i], "getEnergy");
            MMM_USE_ENERGY[i] = method(MMM_USE[i], "getEnergy");
            MMM_MAKER_CAN_OUT[i] = method(MMM_MAKER[i], "canOut");
            MMM_MAKER_MAX_OUT[i] = method(MMM_MAKER[i], "MaxOut", TileEntity.class);
            MMM_MAKER_MAX[i] = method(MMM_MAKER[i], "getMaxEnergy");
            MMM_USE_CAN_IMPORT[i] = method(MMM_USE[i], "canImport");
            MMM_USE_MAX[i] = method(MMM_USE[i], "getMaxEnergy");
            MMM_E_GET[i] = method(MMM_ENERGY[i], "getEnergy");
            MMM_E_ADD[i] = method(MMM_ENERGY[i], "addEnergy", int.class);
            MMM_E_REMOVE[i] = method(MMM_ENERGY[i], "removeEnergy", int.class);
        }
    }

    private EnergyReflect() {}

    private static boolean isMmm(int kind) {
        return kind >= Energy.MG && kind <= Energy.AETHER;
    }

    // ---------------- 能力探测 ----------------

    /** 该能量种类的 mod 是否在场(核心接口类已加载)。 */
    public static boolean available(int kind) {
        if (kind == Energy.MEK) return MEK_GET != null && MEK_SET != null && MEK_MAX != null;
        if (kind == Energy.MANA) return MANA_GET != null && MANA_RECEIVE != null;
        if (kind == Energy.AE) return AE_CUR != null && AE_MAX != null && AE_EXTRACT != null && AE_INJECT != null;
        if (isMmm(kind)) {
            int i = kind - Energy.MG;
            return MMM_MAKER[i] != null || MMM_USE[i] != null;
        }
        return false;
    }

    /** 识别 P2 协议种类 (-1 = 不是)。RF/EU 在主树编译期桩里 由 EnergyMarkHub 先判。 */
    public static int kindOf(Object te) {
        if (te == null) return -1;
        if (MEK_STORAGE != null && MEK_GET != null && MEK_STORAGE.isInstance(te)) return Energy.MEK;
        if (MANA_POOL != null && MANA_GET != null && MANA_POOL.isInstance(te)) return Energy.MANA;
        if (AE_STORAGE != null && AE_CUR != null && AE_STORAGE.isInstance(te) && aeUsable(te)) return Energy.AE;
        for (int i = 0; i < 3; i++) {
            if ((MMM_MAKER[i] != null && MMM_MAKER[i].isInstance(te))
                    || (MMM_USE[i] != null && MMM_USE[i].isInstance(te))) return Energy.MG + i;
        }
        return -1;
    }

    /** AE2 只接公共储能(排除网络总线/创造能源元件)。 */
    private static boolean aeUsable(Object te) {
        try {
            if (AE_PUBLIC != null && !Boolean.TRUE.equals(AE_PUBLIC.invoke(te))) return false;
            if (AE_INFINITE != null && Boolean.TRUE.equals(AE_INFINITE.invoke(te))) return false;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 默认方向: 能产出的 → 存, 否则取。 */
    public static boolean defaultStore(int kind, Object te) {
        if (kind == Energy.MEK) return MEK_ACCEPTOR != null && !MEK_ACCEPTOR.isInstance(te);
        if (isMmm(kind)) {
            Class<?> mk = MMM_MAKER[kind - Energy.MG];
            return mk != null && mk.isInstance(te);
        }
        return false;
    }

    // ---------------- 读 / 容量 ----------------

    /** 当前存量 (源单位)。 */
    public static long amount(int kind, Object te) {
        if (te == null) return 0L;
        try {
            if (kind == Energy.MEK) {
                return (long) Math.floor(num(MEK_GET.invoke(te)).doubleValue());
            }
            if (kind == Energy.MANA) {
                return num(MANA_GET.invoke(te)).longValue();
            }
            if (kind == Energy.AE) {
                return (long) Math.floor(num(AE_CUR.invoke(te)).doubleValue());
            }
            if (isMmm(kind)) {
                int i = kind - Energy.MG;
                Object e = mmmEnergy(i, te);
                if (e == null) return 0L;
                return num(MMM_E_GET[i].invoke(e)).longValue();
            }
        } catch (Throwable t) {
            // 反射失败按 0 处理(mod 实现差异不炸服务器 tick)
        }
        return 0L;
    }

    /** 容量 (源单位)。 */
    public static long capacity(int kind, Object te) {
        if (te == null) return 0L;
        try {
            if (kind == Energy.MEK) {
                return (long) Math.floor(num(MEK_MAX.invoke(te)).doubleValue());
            }
            if (kind == Energy.MANA) {
                return manaCap(te);
            }
            if (kind == Energy.AE) {
                return (long) Math.floor(num(AE_MAX.invoke(te)).doubleValue());
            }
            if (isMmm(kind)) {
                int i = kind - Energy.MG;
                if (MMM_MAKER[i] != null && MMM_MAKER[i].isInstance(te)) {
                    return num(MMM_MAKER_MAX[i].invoke(te)).longValue();
                }
                if (MMM_USE[i] != null && MMM_USE[i].isInstance(te)) {
                    return num(MMM_USE_MAX[i].invoke(te)).longValue();
                }
            }
        } catch (Throwable t) {
            // 同上
        }
        return 0L;
    }

    private static long manaCap(Object te) {
        if (MANA_POOL == null) return 0L;
        try {
            if (MANA_CAP != null && MANA_CAP.getDeclaringClass().isInstance(te)) {
                return num(MANA_CAP.get(te)).longValue();
            }
        } catch (Throwable t) {
            // 取不到实例容量用默认池容量
        }
        return MANA_DEFAULT_CAP;
    }

    private static Number num(Object o) {
        return o instanceof Number ? (Number) o : Integer.valueOf(0);
    }

    private static Object mmmEnergy(int i, Object te) throws Exception {
        if (MMM_MAKER[i] != null && MMM_MAKER[i].isInstance(te)) return MMM_MAKER_ENERGY[i].invoke(te);
        if (MMM_USE[i] != null && MMM_USE[i].isInstance(te)) return MMM_USE_ENERGY[i].invoke(te);
        return null;
    }

    // ---------------- 抽 / 注 ----------------

    /** 机器 → 转池: 最多抽取 budget 源单位, 返回实际抽走的源单位。 */
    public static long pull(int kind, Object te, long budget) {
        if (te == null || budget <= 0) return 0L;
        try {
            if (kind == Energy.MEK) {
                double cur = num(MEK_GET.invoke(te)).doubleValue();
                double take = Math.min(cur, (double) budget);
                if (take <= 0) return 0L;
                MEK_SET.invoke(te, Double.valueOf(cur - take));
                return (long) Math.floor(take);
            }
            if (kind == Energy.MANA) {
                long cur = num(MANA_GET.invoke(te)).longValue();
                long take = Math.min(cur, budget);
                if (take <= 0) return 0L;
                MANA_RECEIVE.invoke(te, Integer.valueOf((int) -take));
                return take;
            }
            if (kind == Energy.AE) {
                Object r = AE_EXTRACT.invoke(te, Double.valueOf((double) budget), AE_MODULATE, AE_PM_ONE);
                return (long) Math.floor(num(r).doubleValue() + 1e-9);
            }
            if (isMmm(kind)) {
                int i = kind - Energy.MG;
                if (MMM_MAKER[i] == null || !MMM_MAKER[i].isInstance(te)) return 0L;
                if (MMM_MAKER_CAN_OUT[i] != null
                        && !Boolean.TRUE.equals(MMM_MAKER_CAN_OUT[i].invoke(te))) return 0L;
                Object e = MMM_MAKER_ENERGY[i].invoke(te);
                if (e == null) return 0L;
                long cur = num(MMM_E_GET[i].invoke(e)).longValue();
                long take = Math.min(cur, budget);
                if (MMM_MAKER_MAX_OUT[i] != null) {
                    // MaxOut(TileEntity) 签名要求 TileEntity; 真实机器即 te, 代理测试传 null
                    Object arg = te instanceof TileEntity ? te : null;
                    long maxOut = num(MMM_MAKER_MAX_OUT[i].invoke(te, arg)).longValue();
                    if (take > maxOut) take = maxOut;
                }
                if (take <= 0) return 0L;
                MMM_E_REMOVE[i].invoke(e, Integer.valueOf((int) take));
                return take;
            }
        } catch (Throwable t) {
            // 反射失败 = 本次不搬
        }
        return 0L;
    }

    /** 转池 → 机器: 最多注入 budget 源单位, 返回实际注入的源单位。 */
    public static long push(int kind, Object te, long budget) {
        if (te == null || budget <= 0) return 0L;
        try {
            if (kind == Energy.MEK) {
                if (MEK_ACCEPT == null || MEK_ACCEPTOR == null || !MEK_ACCEPTOR.isInstance(te)) return 0L;
                Object r = MEK_ACCEPT.invoke(te, ForgeDirection.UNKNOWN, Double.valueOf((double) budget));
                return (long) Math.floor(num(r).doubleValue() + 1e-9);
            }
            if (kind == Energy.MANA) {
                long cur = num(MANA_GET.invoke(te)).longValue();
                long add = Math.min(manaCap(te) - cur, budget);
                if (add <= 0) return 0L;
                MANA_RECEIVE.invoke(te, Integer.valueOf((int) add));
                return add;
            }
            if (kind == Energy.AE) {
                Object r = AE_INJECT.invoke(te, Double.valueOf((double) budget), AE_MODULATE);
                double got = (double) budget - num(r).doubleValue();
                return (long) Math.floor(got + 1e-6);
            }
            if (isMmm(kind)) {
                int i = kind - Energy.MG;
                if (MMM_USE[i] == null || !MMM_USE[i].isInstance(te)) return 0L;
                if (MMM_USE_CAN_IMPORT[i] != null
                        && !Boolean.TRUE.equals(MMM_USE_CAN_IMPORT[i].invoke(te))) return 0L;
                Object e = MMM_USE_ENERGY[i].invoke(te);
                if (e == null) return 0L;
                long cur = num(MMM_E_GET[i].invoke(e)).longValue();
                long max = num(MMM_USE_MAX[i].invoke(te)).longValue();
                long add = Math.min(max - cur, budget);
                if (add <= 0) return 0L;
                MMM_E_ADD[i].invoke(e, Integer.valueOf((int) add));
                return add;
            }
        } catch (Throwable t) {
            // 反射失败 = 本次不搬
        }
        return 0L;
    }
}
