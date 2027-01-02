package carliber.facility;

/**
 * 钓鱼加权抽取（纯函数，不碰 Minecraft，可单测）。
 *
 * 语义与魔法金属 `MMM.getRandomItemFromList` 同构：先累加权重总和 sum，
 * 取 r ∈ [0, sum)，返回第一个使「前缀和 > r」的下标。
 * 全 0 权重或 r 越界返回 -1（调用方不产出，不静默给第一个）。
 */
public final class FishWeight {

    private FishWeight() {}

    public static int pick(int[] w, int r) {
        if (w == null || r < 0) return -1;
        int acc = 0;
        for (int i = 0; i < w.length; i++) {
            if (w[i] <= 0) continue;
            acc += w[i];
            if (r < acc) return i;
        }
        return -1;
    }

    public static int sum(int[] w) {
        if (w == null) return 0;
        int t = 0;
        for (int i = 0; i < w.length; i++) if (w[i] > 0) t += w[i];
        return t;
    }
}
