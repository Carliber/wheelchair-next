package carliber.value;

/**
 * 统一能源通货「转」换算表 —— 全树唯一常量来源（代码/存档键用英文 energy，界面显示「转」）。
 * 1 转 = 1 RF = 1 最小单位（用户口径 2027-01-02）。
 * 每 1 单位 = num/den 转（整数对，避免浮点；J=0.4 记 2/5）。
 * 依据 doc/energy-systems.md §6（javap 实证，配置默认值）。
 * 玩家魔力（MMM 角色资源）与 TC Vis 不纳入。
 */
public final class Energy {

    public static final String KEY = "energy";

    public static final int RF = 0;
    public static final int EU = 1;
    public static final int MEK = 2;    // Mekanism Joules: 1 J = 0.4 转
    public static final int AE = 3;     // Applied Energistics: 1 AE = 2 转
    public static final int MANA = 4;   // Botania mana: 1 = 10 转
    public static final int MG = 5;     // MMM MagicEnergy: 1 = 400 转
    public static final int DARK = 6;   // MMM DarkEnergy: 1 = 1,000,000 转
    public static final int AETHER = 7; // MMM AetherEnergy: 1 = 200,000,000 转
    public static final int FIRE = 8;   // TC 火要素: 4000 AE × 2 = 8000 转
    public static final int ENERGY = 9; // TC 能量要素: 8000 AE × 2 = 16000 转

    private static final long[] NUM = {1L, 4L, 2L, 2L, 10L, 400L, 1000000L, 200000000L, 8000L, 16000L};
    private static final long[] DEN = {1L, 1L, 5L, 1L, 1L, 1L, 1L, 1L, 1L, 1L};
    private static final String[] NAME = {"RF", "EU", "MEK", "AE", "MANA", "MG", "DARK", "AETHER", "FIRE", "ENERGY"};
    private static final String[] LABEL = {"RF 能量", "EU 能量", "Mek J", "AE 能量", "Botania 魔力",
            "魔法能", "暗能", "以太能", "火要素", "能量要素"};

    private Energy() {}

    public static int kinds() { return NAME.length; }

    public static String name(int kind) { return NAME[kind]; }

    public static String label(int kind) { return LABEL[kind]; }

    /** 源单位 → 转（向下取整；溢出饱和 Long.MAX）。 */
    public static long toEnergy(int kind, long amount) {
        if (amount <= 0) return 0L;
        long num = NUM[kind], den = DEN[kind];
        long q = amount / den;
        long r = amount % den;
        if (q > Long.MAX_VALUE / num) return Long.MAX_VALUE;
        long v = q * num;
        long add = (r * num) / den;
        if (v > Long.MAX_VALUE - add) return Long.MAX_VALUE;
        return v + add;
    }

    /** 转 → 源单位（向下取整；溢出饱和 Long.MAX）。 */
    public static long fromEnergy(int kind, long energy) {
        if (energy <= 0) return 0L;
        long num = NUM[kind], den = DEN[kind];
        long q = energy / num;
        long r = energy % num;
        if (q > Long.MAX_VALUE / den) return Long.MAX_VALUE;
        long v = q * den;
        long add = (r * den) / num;
        if (v > Long.MAX_VALUE - add) return Long.MAX_VALUE;
        return v + add;
    }
}
