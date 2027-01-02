package carliber.value;

import net.minecraft.nbt.NBTTagCompound;

/**
 * 虚拟设施的一行产线（facility-design-v3 §1）：一个盆栽槽，一种底物。
 *
 * 掉落模板 Template 由沙箱首次求解后缓存（方块 id + 成熟 meta + 树叶统计），
 * 之后每周期真掷，不摊期望值（§1 红线）。
 */
public final class FacilityLine {

    /** 沙箱结算形态 */
    public static final int FORM_A = 0;   // 掉落型：作物/花/树
    public static final int FORM_B = 1;   // 结构型：宿主 tick 生成果实方块
    public static final int FORM_C = 2;   // 交互型：果实方块只能右键采
    public static final int FORM_MOB = 3; // 生物型：牧场/刷怪塔
    public static final int FORM_FISH = 4; // 钓鱼型：原版钓鱼 / 魔法金属钓鱼（每次 = 一次抛竿结算）
    public static final int FORM_BEE = 5;  // 养蜂型：虚拟蜂箱（蜂后只做标记，每周期 1 个蜜脾）

    /** 一次求解、长期复用的掉落模板 */
    public static final class Template {
        public int blockId = -1;      // 底物方块（A 形态）
        public int blockMeta;         // 成熟 meta
        public int soilId = -1;       // 底土
        public boolean sapling;       // 树：先长树再按树干/树叶结算
        public boolean flowerLike;    // 非 IGrowable 的盆栽分株（§4.3）
        public boolean graft;         // B 形态：宿主方块 updateTick 直接出果
        public int itemId = -1;       // subject 物品（花分株的自身产物）
        public int itemMeta;
        // 树干方块统计（sapling 形态）：长树后除树叶外的实心方块
        public int[] logIds = new int[0];
        public int[] logMetas = new int[0];
        public int[] logCounts = new int[0];
        // 树叶统计（sapling 形态）：每种 (blockId, meta) 的方块数与掉落分母
        public int[] leafIds = new int[0];
        public int[] leafMetas = new int[0];
        public int[] leafCounts = new int[0];
        public int[] leafDenoms = new int[0];  // BlockLeaves.func_150123_b(meta)
        // B 形态（graft）：宿主 + 宿主 updateTick 生出的果实方块 + 果实产物
        public int graftId = -1;
        public int graftMeta;
        public int fruitId = -1;       // 宿主生出的果实方块（用于判定生成了什么）
        public int productId = -1;     // 果实物品
        public int productMeta;
        // FORM_MOB（牧场/刷怪塔，D 形态）：沙箱击杀
        public boolean mob;            // 本模板为 mob 形态
        public String mobName;         // EntityList 注册名（= line.subject，冗余存以便 describe/settle 自洽）
        public boolean shearable;      // IShearable：结算先剪毛再击杀
        public int mobVariant = -1;    // 捕捉时固化的状态（羊=羊毛色；-1 = 不设）
        public boolean infMilk;        // 牛系（EntityCow 子类）：R3 牛奶 INF（StorageData 注释挂钩）
        // FORM_FISH（钓鱼）：每次结算 = 一次抛竿。fishMmm=true 走 ManaMetalAPI.FishingList，
        // false 走 Forge FishingHooks（原版鱼/垃圾/宝藏三表）。不看竿附魔/技能等级/水域（作弊向口径）。
        public boolean fish;
        public boolean fishMmm;
        /** FORM_FISH：选中的 WaterType 枚举名（小写）；原版竿为空 */
        public String fishWater = "";
        /** FORM_FISH：MMM 竿的 ItemToolFistIngRod.FishPower（其它竿 0） */
        public int fishPower;
        /** FORM_FISH_POOL（虚拟鱼池）：饵可识别时置位 */
        public boolean fishBait;
        /** 鱼池：累计鱼值（每饵 getpower(meta)，MMM 阈值 1000 一卵） */
        public int fishFood;
        /** 鱼池：已产未孵化的鱼子数 */
        public int fishEggs;
        /** FORM_BEE（虚拟蜂箱）：蜂后只做标记，不消耗耐久 */
        public boolean bee;
        /** FORM_BEE：蜂后物品 meta（蜜脾 meta = beeDamage*2 或 *2+1，照 TileEntityBeehive.production 字节码） */
        public int beeDamage;
        public int[] mobProdIds = new int[0];   // 试杀产物预览（仅 describe/list 展示；运行期每轮真掷）
        public int[] mobProdMetas = new int[0];
        public int[] mobProdCounts = new int[0];

        public int leafTotal() {
            int n = 0;
            for (int i = 0; i < leafCounts.length; i++) n += leafCounts[i];
            return n;
        }

        public void write(NBTTagCompound nbt) {
            nbt.setInteger("bid", blockId);
            nbt.setInteger("bmeta", blockMeta);
            nbt.setInteger("soil", soilId);
            nbt.setBoolean("sap", sapling);
            nbt.setBoolean("flow", flowerLike);
            nbt.setBoolean("graft", graft);
            nbt.setInteger("iid", itemId);
            nbt.setInteger("imeta", itemMeta);
            nbt.setIntArray("gids", logIds);
            nbt.setIntArray("gmetas", logMetas);
            nbt.setIntArray("gcounts", logCounts);
            nbt.setIntArray("lids", leafIds);
            nbt.setIntArray("lmetas", leafMetas);
            nbt.setIntArray("lcounts", leafCounts);
            nbt.setIntArray("ldenoms", leafDenoms);
            nbt.setInteger("graid", graftId);
            nbt.setInteger("grameta", graftMeta);
            nbt.setInteger("fid", fruitId);
            nbt.setInteger("pid", productId);
            nbt.setInteger("pmeta", productMeta);
            nbt.setBoolean("mob", mob);
            nbt.setString("mname", mobName == null ? "" : mobName);
            nbt.setBoolean("shear", shearable);
            nbt.setInteger("mvar", mobVariant);
            nbt.setBoolean("infmilk", infMilk);
            nbt.setBoolean("fish", fish);
            nbt.setBoolean("fishmmm", fishMmm);
            nbt.setString("fishwater", fishWater == null ? "" : fishWater);
            nbt.setInteger("fishpower", fishPower);
            nbt.setBoolean("fishbait", fishBait);
            nbt.setInteger("fishfood", fishFood);
            nbt.setInteger("fisheggs", fishEggs);
            nbt.setBoolean("bee", bee);
            nbt.setInteger("beedmg", beeDamage);
            nbt.setIntArray("mids", mobProdIds);
            nbt.setIntArray("mmetas", mobProdMetas);
            nbt.setIntArray("mcounts", mobProdCounts);
        }

        public void read(NBTTagCompound nbt) {
            blockId = nbt.getInteger("bid");
            blockMeta = nbt.getInteger("bmeta");
            soilId = nbt.getInteger("soil");
            sapling = nbt.getBoolean("sap");
            flowerLike = nbt.getBoolean("flow");
            graft = nbt.getBoolean("graft");
            itemId = nbt.getInteger("iid");
            itemMeta = nbt.getInteger("imeta");
            logIds = nbt.getIntArray("gids");
            logMetas = nbt.getIntArray("gmetas");
            logCounts = nbt.getIntArray("gcounts");
            leafIds = nbt.getIntArray("lids");
            leafMetas = nbt.getIntArray("lmetas");
            leafCounts = nbt.getIntArray("lcounts");
            leafDenoms = nbt.getIntArray("ldenoms");
            graftId = nbt.getInteger("graid");
            graftMeta = nbt.getInteger("grameta");
            fruitId = nbt.getInteger("fid");
            productId = nbt.getInteger("pid");
            productMeta = nbt.getInteger("pmeta");
            mob = nbt.getBoolean("mob");
            mobName = nbt.getString("mname");
            if (mobName.length() == 0) mobName = null;
            shearable = nbt.getBoolean("shear");
            mobVariant = nbt.getInteger("mvar");
            infMilk = nbt.getBoolean("infmilk");
            fish = nbt.getBoolean("fish");
            fishMmm = nbt.getBoolean("fishmmm");
            fishWater = nbt.getString("fishwater");
            if (fishWater == null) fishWater = "";
            fishPower = nbt.getInteger("fishpower");
            fishBait = nbt.getBoolean("fishbait");
            fishFood = nbt.getInteger("fishfood");
            fishEggs = nbt.getInteger("fisheggs");
            bee = nbt.getBoolean("bee");
            beeDamage = nbt.getInteger("beedmg");
            mobProdIds = nbt.getIntArray("mids");
            mobProdMetas = nbt.getIntArray("mmetas");
            mobProdCounts = nbt.getIntArray("mcounts");
            if (logIds == null) logIds = new int[0];
            if (logMetas == null) logMetas = new int[0];
            if (logCounts == null) logCounts = new int[0];
            if (leafIds == null) leafIds = new int[0];
            if (leafMetas == null) leafMetas = new int[0];
            if (leafCounts == null) leafCounts = new int[0];
            if (leafDenoms == null) leafDenoms = new int[0];
            if (mobProdIds == null) mobProdIds = new int[0];
            if (mobProdMetas == null) mobProdMetas = new int[0];
            if (mobProdCounts == null) mobProdCounts = new int[0];
        }
    }

    public String type = "crop";     // crop / tree / flower / fruit / mob / fish
    public String subject;           // 底物 uid（StorageData.uidOf）
    public int form = FORM_A;
    public int S = 1;                // 株数
    public int cap = 64;             // 株数上限
    public int period = 200;         // 周期 ticks（默认 10s，cfg 可改）
    public boolean reseed = true;    // 补种：开 → z 回灌 S
    public boolean on = true;        // 运转
    public int progress;             // 本周期已累计 tick
    public String error;             // 显式失败原因（null = 正常）
    public Template tpl = new Template();

    /**
     * FORM_MOB：每只个体的全量 NBT 快照（mob-store-design §0.5，D1 拍板：取出回放完整状态：
     * 血量/装备/名字/羊色/GrowingAge）。捕捉行 S == captives.size()；
     * 命令 facility add mob 造的产线行无快照（captives 空，S 是虚拟圈养数，不可取出）。
     */
    public java.util.List<NBTTagCompound> captives = new java.util.ArrayList<NBTTagCompound>();

    public void write(NBTTagCompound nbt) {
        nbt.setString("type", type);
        nbt.setString("subj", subject == null ? "" : subject);
        nbt.setInteger("form", form);
        nbt.setInteger("S", S);
        nbt.setInteger("cap", cap);
        nbt.setInteger("period", period);
        nbt.setBoolean("reseed", reseed);
        nbt.setBoolean("on", on);
        nbt.setInteger("prog", progress);
        if (error != null) nbt.setString("err", error);
        NBTTagCompound t = new NBTTagCompound();
        tpl.write(t);
        nbt.setTag("tpl", t);
        if (form == FORM_MOB && !captives.isEmpty()) {
            net.minecraft.nbt.NBTTagList list = new net.minecraft.nbt.NBTTagList();
            for (int i = 0; i < captives.size(); i++) list.appendTag(captives.get(i));
            nbt.setTag("caps", list);
        }
    }

    public void read(NBTTagCompound nbt) {
        type = nbt.getString("type");
        subject = nbt.getString("subj");
        if (subject.length() == 0) subject = null;
        form = nbt.getInteger("form");
        S = nbt.getInteger("S");
        cap = nbt.getInteger("cap");
        period = nbt.getInteger("period");
        if (period <= 0) period = 200;
        reseed = nbt.getBoolean("reseed");
        on = nbt.getBoolean("on");
        progress = nbt.getInteger("prog");
        error = nbt.hasKey("err") ? nbt.getString("err") : null;
        tpl = new Template();
        if (nbt.hasKey("tpl")) tpl.read(nbt.getCompoundTag("tpl"));
        captives = new java.util.ArrayList<NBTTagCompound>();
        if (form == FORM_MOB) {
            if (nbt.hasKey("caps", 9)) {
                net.minecraft.nbt.NBTTagList list = nbt.getTagList("caps", 10);
                for (int i = 0; i < list.tagCount(); i++) captives.add(list.getCompoundTagAt(i));
            }
            // 旧存档捕捉的行（无快照）：取出能力失效，响亮标记不静默；产线照旧（Template 真掷不消费快照）
            if (S > 0 && captives.isEmpty()) {
                S = 0;
                error = "旧档快照缺失，不可取出（remove 后重建）";
            }
        }
    }
}
