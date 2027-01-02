package carliber;

import com.google.gson.Gson;
import carliber.value.PriceRegistry;
import carliber.value.StorageData;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 存储数据层入口（GUI 按原型重写前的唯一存取路径） */
public class CommandCarliber extends CommandBase {
    @Override
    public String getCommandName() { return "carliber"; }

    @Override
    public String getCommandUsage(ICommandSender sender) {
        return "/carliber [store|take|giveres|resdump|list|dump|bot]";
    }

    @Override
    public int getRequiredPermissionLevel() { return 2; } // op-only: giveres/facility/aecell/bot mutate global storage

    @Override
    public void processCommand(ICommandSender sender, String[] args) {
        String sub = args.length == 0 ? "list" : args[0];
        cpw.mods.fml.common.FMLLog.info("[carliber] called by %s sub=%s", sender.getCommandSenderName(), sub);

        if (sub.equals("dump")) { tryDump(sender); return; }
        if (sub.equals("bot")) { handleBot(sender, args); return; }
        if (sub.equals("facility")) { facility(sender, args); return; }
        if (sub.equals("aecell")) { aecell(sender, args); return; }
        if (sub.equals("xplock")) { xplock(sender, args); return; }

        if (!(sender instanceof EntityPlayerMP)) {
            sender.addChatMessage(new ChatComponentText("This subcommand needs a player. Try: /carliber dump|bot"));
            return;
        }
        EntityPlayerMP p = (EntityPlayerMP) sender;

        if (sub.equals("store")) { store(p); return; }
        if (sub.equals("dismantle")) { dismantle(p, args); return; }
        if (sub.equals("craft")) { craft(p, args); return; }
        if (sub.equals("take")) { take(p, args); return; }
        if (sub.equals("schematic")) { schematic(p, args); return; }
        if (sub.equals("cheat")) { cheat(p, args); return; }
        if (sub.equals("shop")) { shop(p, args); return; }
        if (sub.equals("station")) { carliber.station.StationCommand.run(p, args); return; }
        if (sub.equals("list")) { list(p); return; }
        if (sub.equals("giveres")) { giveres(p, args); return; }
        if (sub.equals("resdump")) { resdump(p); return; }
        if (sub.equals("debugfill")) { debugfill(p, args); return; }
        if (sub.equals("decontest")) { decontest(p); return; }
        if (sub.equals("mark")) { mark(p, args); return; }
        if (sub.equals("energy")) { energy(p, args); return; }
        if (sub.equals("time")) { worldTime(p, args); return; }
        if (sub.equals("weather")) { worldWeather(p, args); return; }
        if (sub.equals("undo")) { undo(p, args); return; }
        if (sub.equals("wcst")) { // dev aid: cycle the staff top mode (same write the Shift+right-click does)
            carliber.value.StaffProfile prof = carliber.value.StaffProfile.get(p.worldObj);
            prof.topMode = (prof.topMode + 1) % 5;
            prof.markDirty();
            carliber.CarliberMod.network.sendTo(
                    new carliber.network.PacketStaffCfgSync(prof), p);
            p.addChatMessage(new ChatComponentText("topMode=" + prof.topMode
                    + " " + carliber.value.StaffProfile.TOP_MODE_NAMES[prof.topMode]));
            return;
        }
        if (sub.equals("wce")) {
            p.openGui(carliber.CarliberMod.instance, 6, p.worldObj, 0, 0, 0);
            return;
        }
        if (sub.equals("wca")) {
            carliber.value.AccelHub hub = carliber.value.AccelHub.get();
            if (hub == null) return;
            p.addChatMessage(new ChatComponentText("accel on=" + hub.on + " marks=" + hub.marks.size()));
            for (int i = 0; i < hub.marks.size(); i++) {
                carliber.value.AccelHub.Mark m = hub.marks.get(i);
                p.addChatMessage(new ChatComponentText("accel " + (m.isEntity ? ("ent " + m.entityId) : (m.dim + " " + m.x + " " + m.y + " " + m.z))
                        + " r" + m.radius + " x" + m.rate
                        + " left=" + (m.remain < 0 ? "永久" : (m.remain / 20 + "s"))
                        + (m.isEntity ? "" : " cov=" + m.cov)));
            }
            return;
        }
        if (sub.equals("wcp")) {
            carliber.value.StorageData st = carliber.value.StorageData.get(p.worldObj);
            p.addChatMessage(new ChatComponentText("pool energy=" + st.countRes(carliber.value.Energy.KEY)));
            carliber.value.EnergyMarkHub hub = carliber.value.EnergyMarkHub.get();
            if (hub != null) {
                for (int i = 0; i < hub.marks.size(); i++) {
                    carliber.value.EnergyMarkHub.Mark m = hub.marks.get(i);
                    p.addChatMessage(new ChatComponentText("mark " + m.dim + " " + m.x + " " + m.y + " " + m.z
                            + " " + (m.store ? "store" : "take") + " " + carliber.value.Energy.name(m.kind)
                            + " rate=" + m.rate + "/t"));
                }
            }
            return;
        }
        p.addChatMessage(new ChatComponentText(getCommandUsage(sender)));
    }

    /** /carliber energy [add|take <n>] — 统一能源通货「转」查看/调试 */
    private void energy(EntityPlayerMP p, String[] args) {
        carliber.value.StorageData st = carliber.value.StorageData.get(p.worldObj);
        if (args.length == 1) {
            p.addChatMessage(new ChatComponentText("\u8f6c=" + st.countRes(carliber.value.Energy.KEY)));
            return;
        }
        if (args.length != 3 || !(args[1].equals("add") || args[1].equals("take"))) {
            p.addChatMessage(new ChatComponentText("usage: /carliber energy [add|take <n>]"));
            return;
        }
        long n;
        try {
            n = Long.parseLong(args[2]);
        } catch (NumberFormatException e) {
            p.addChatMessage(new ChatComponentText("bad number: " + args[2]));
            return;
        }
        if (n <= 0) {
            p.addChatMessage(new ChatComponentText("n must > 0"));
            return;
        }
        if (args[1].equals("add")) {
            if (!st.addRes(carliber.value.Energy.KEY, n)) {
                p.addChatMessage(new ChatComponentText("add failed (type cap)"));
                return;
            }
            p.addChatMessage(new ChatComponentText("\u8f6c +" + n + " -> " + st.countRes(carliber.value.Energy.KEY)));
        } else {
            long got = st.takeRes(carliber.value.Energy.KEY, n);
            p.addChatMessage(new ChatComponentText("\u8f6c -" + got + " -> " + st.countRes(carliber.value.Energy.KEY)));
        }
    }

    /** /carliber store — deposit the held stack (same semantics as GUI deposit) */
    private void store(EntityPlayerMP p) {
        ItemStack held = p.inventory.getCurrentItem();
        if (held == null) { p.addChatMessage(new ChatComponentText("Hold an item first.")); return; }
        StorageData st = StorageData.get(p.worldObj);
        String uid = StorageData.uidOf(held);
        int n = held.stackSize;
        String err = st.deposit(held);
        if (err != null) { p.addChatMessage(new ChatComponentText(err)); return; }
        p.inventory.setInventorySlotContents(p.inventory.currentItem, null);
        p.updateHeldItem();
        p.addChatMessage(new ChatComponentText("stored " + n + "x -> " + uid + " (total " + st.count(uid) + ")"));
    }

    /** /carliber dismantle — reverse-recipe backend entry (no GUI): 
     *   held item = product; no n → list all sources (vanilla craft/furnace + IC2/Mek/TE/EIO/Botania/AE2);
     *   [n|all] → execute: take n products from storage, refund the recipe inputs (per product 1 set).
     *   INF products take-shortcircuit: capped refund (anti-loop), 1M sets max. */
    private void dismantle(EntityPlayerMP p, String[] args) {
        // target: args[1]=uid (primary, survives after store) — else held item (interactive form)
        ItemStack target = null;
        StorageData st = StorageData.get(p.worldObj);
        if (args.length >= 2 && !args[1].equals("all") && !args[1].matches("[0-9]+")) {
            target = st.protoOf(args[1]);
            if (target == null || target.getItem() == null) {
                p.addChatMessage(new ChatComponentText("no prototype for: " + args[1]));
                return;
            }
            target = target.copy();
        } else {
            target = p.inventory.getCurrentItem();
            if (target == null) { p.addChatMessage(new ChatComponentText("Hold an item or pass a uid.")); return; }
        }
        java.util.List<carliber.recipe.ReverseRecipeIndex.Source> srcs =
                carliber.recipe.ReverseRecipeIndex.reverse(target);
        if (srcs.isEmpty()) {
            p.addChatMessage(new ChatComponentText("no reverse source for " + target.getUnlocalizedName()));
            return;
        }
        if (args.length < 2) { // list only
            String d = carliber.recipe.ReverseRecipeIndex.describe(target, srcs);
            cpw.mods.fml.common.FMLLog.info("[carliber] dismantle list: %s", d.replace((char)10, ' '));
            p.addChatMessage(new ChatComponentText(d));
            return;
        }
        String uid;
        long n;
        if (args[1].equals("all")) {
            uid = StorageData.uidOf(target);
            n = st.count(uid);
        } else if (args[1].matches("[0-9]+")) {
            uid = StorageData.uidOf(target);
            try { n = Long.parseLong(args[1]); } catch (Exception e) {
                p.addChatMessage(new ChatComponentText("usage: dismantle [uid] [n|all]")); return; }
        } else {
            // uid form: [uid] [n|all]
            uid = args[1];
            if (args.length >= 3 && args[2].equals("all")) n = st.count(uid);
            else {
                long v = 1;
                try { v = Long.parseLong(args.length >= 3 ? args[2] : "1"); } catch (Exception ignored) {}
                n = v;
            }
        }
        if (n < 1) n = 1;
        long have = st.count(uid);
        if (have <= 0) { p.addChatMessage(new ChatComponentText("not stored: " + uid
                + " — store the product first (dismantle consumes it from storage)")); return; }
        // source 0 (first) — GUI will add per-source selection; backend contract stays one-set-per-product
        carliber.recipe.ReverseRecipeIndex.Source use = srcs.get(0);
        // ratio guard: one execution = the FULL forward recipe output (e.g. 1 diamond BLOCK per 9
        // diamonds). Anything less would turn reverse into a duplication exploit (1 dia -> 1 block).
        long perRun = Math.max(1, use.output.stackSize);
        long runs = Math.min(n, have / perRun);
        if (runs <= 0) {
            p.addChatMessage(new ChatComponentText("not enough product: need " + perRun
                    + "x per run (forward recipe output), have " + have));
            return;
        }
        long taken = st.withdraw(uid, perRun * runs);
        long doneRuns = taken / perRun;
        if (doneRuns <= 0) { p.addChatMessage(new ChatComponentText("withdraw failed: " + uid)); return; }
        doneRuns = Math.min(doneRuns, 1000000L); // INF anti-loop cap (1M runs): keep the ledger finite
        StringBuilder refund = new StringBuilder();
        for (int i = 0; i < use.inputs.size(); i++) {
            ItemStack in = use.inputs.get(i);
            long back = (long) in.stackSize * doneRuns;
            // item inputs go back through deposit() so prototypes/counts stay GUI-visible;
            // huge counts split into int-sized stacks
            while (back > 0) {
                int chunk = (int) Math.min(back, Integer.MAX_VALUE);
                ItemStack give = in.copy();
                give.stackSize = chunk;
                st.deposit(give);
                back -= chunk;
            }
            if (i > 0) refund.append(" + ");
            refund.append(in.getUnlocalizedName()).append("x").append((long) in.stackSize * doneRuns);
        }
        String done = "dismantled " + doneRuns + " run(s) [" + use.source + "] " + (perRun * doneRuns)
                + "x product -> " + refund.toString();
        cpw.mods.fml.common.FMLLog.info("[carliber] %s", done);
        p.addChatMessage(new ChatComponentText(done));
    }

    /** /carliber craft — 正向配方后端入口(无 GUI),与 dismantle 同一张表(设计稿 doc/craft-design.md §2.3):
     *   craft <uid> | held                      → 列全部来源(序号同 dismantle);uid 以 fluid:/gas: 起头 = 资源产物(P5)
     *   craft <uid> <n> [source] [recursive] | held <n> [source] [recursive] → 执行 n 份(一份 = 配方完整产出量),source 默认 0
     *   n 钳 1..1,000,000;source 越界报错不钳(钳 = 按错配方扣料);材料不够 → 缺口清单,账本零变动。
     *   recursive(任意位置的字面参数,或 cfg craft.recursive=true):缺口的输入先按其 source 0 配方递归合成补足(设计稿 §4.3)。 */
    private void craft(EntityPlayerMP p, String[] args) {
        // 摘出 recursive 字面参数(不参与 n/source 解析)
        boolean rec = CarliberMod.craftRecursive;
        int keep = 0;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equalsIgnoreCase("recursive")) rec = true;
            else args[keep++] = args[i];
        }
        String[] rest = new String[keep];
        System.arraycopy(args, 0, rest, 0, keep);
        args = rest;
        if (args.length < 2) {
            p.addChatMessage(new ChatComponentText("usage: craft <uid|held> [n] [source] [recursive]")); return;
        }
        StorageData st = StorageData.get(p.worldObj);
        ItemStack target;
        boolean isRes = args[1].startsWith("fluid:") || args[1].startsWith("gas:"); // 资源产物(P5):流体 / 气体 key 直接作目标
        if (args[1].equals("held")) {
            target = p.inventory.getCurrentItem();
            if (target == null) { p.addChatMessage(new ChatComponentText("Hold an item or pass a uid.")); return; }
        } else if (isRes) {
            target = null;
        } else {
            // uid → 原型:没存过的无 NBT 物品也能按 modid:name@meta 重建
            target = st.protoOf(args[1]);
            if (target == null || target.getItem() == null) {
                p.addChatMessage(new ChatComponentText("no prototype for: " + args[1]));
                return;
            }
            target = target.copy();
            target.stackSize = 1;
        }
        java.util.List<carliber.recipe.Recipe> rs = isRes
                ? carliber.recipe.ReverseRecipeIndex.reverseRecipesRes(args[1])
                : carliber.recipe.ReverseRecipeIndex.reverseRecipes(target);
        if (rs.isEmpty()) {
            p.addChatMessage(new ChatComponentText("no recipe for " + (isRes ? args[1] : target.getUnlocalizedName())));
            return;
        }
        if (args.length < 3) { // list only(序号 = reverseRecipes 序号,含不可逆边的 "craft only" 标注)
            String d = isRes ? carliber.recipe.ReverseRecipeIndex.describeRecipes(args[1], rs)
                    : carliber.recipe.ReverseRecipeIndex.describeRecipes(target, rs);
            cpw.mods.fml.common.FMLLog.info("[carliber] craft list: %s", d.replace((char)10, ' '));
            p.addChatMessage(new ChatComponentText(d));
            return;
        }
        long n;
        try { n = Long.parseLong(args[2]); } catch (Exception e) {
            p.addChatMessage(new ChatComponentText("usage: craft <uid|held> [n] [source] [recursive]")); return;
        }
        if (n < 1) n = 1;
        if (n > 1000000L) n = 1000000L; // player-controlled cap (same order as dismantle's 1M runs)
        int src = 0;
        if (args.length >= 4) {
            try { src = Integer.parseInt(args[3]); } catch (Exception e) { src = -1; }
            if (src < 0 || src >= rs.size()) {
                p.addChatMessage(new ChatComponentText("source " + args[3] + " out of range 0.." + (rs.size() - 1))); return;
            }
        }
        String r = rec ? rs.get(src).craftRecursive(st, n) : rs.get(src).craft(st, n);
        cpw.mods.fml.common.FMLLog.info("[carliber] craft by %s: %s", p.getCommandSenderName(), r);
        p.addChatMessage(new ChatComponentText(r));
    }

    /** /carliber shop — MMM NPC 商店直购(2026-12-28):
     *   shop list [page]         全部可买商品 + 最低价(每页 10 条)
     *   shop buy <uid> [n]       按最低价扣 MMM 金钱属性 + 物品入存储
     *   商品目录来自 ManaMetalAPI.NpcSuiteHumanMale/Female 的 storesList 汇总;mod 缺席报空目录。 */
    private void shop(EntityPlayerMP p, String[] args) {
        carliber.mm.NpcShopIndex.setInfiniteMoney(p); // 金钱直接设 MMM 上限(9e18)；mod 缺席静默失败
        if (args.length < 2) {
            p.addChatMessage(new ChatComponentText("usage: shop list [page] | shop buy <uid> [n] | shop money"));
            return;
        }
        if (args[1].equals("money")) {
            boolean ok = carliber.mm.NpcShopIndex.setInfiniteMoney(p);
            p.addChatMessage(new ChatComponentText(ok
                    ? "money = " + carliber.mm.NpcShopIndex.MONEY_MAX + " (MMM max)"
                    : "money: MMM money unavailable"));
            return;
        }
        if (args[1].equals("list")) {
            int page = 0;
            if (args.length >= 3) {
                try { page = Integer.parseInt(args[2]); } catch (Exception e) { page = 0; }
            }
            if (page < 0) page = 0;
            String err = carliber.mm.NpcShopIndex.error();
            if (carliber.mm.NpcShopIndex.size() == 0) {
                p.addChatMessage(new ChatComponentText("shop: empty (" + (err == null ? "MMM absent?" : err) + ")"));
                return;
            }
            final int perPage = 10;
            java.util.List<carliber.mm.NpcShopIndex.Entry> list = carliber.mm.NpcShopIndex.page(page, perPage);
            int total = carliber.mm.NpcShopIndex.size();
            int pages = (total + perPage - 1) / perPage;
            if (list.isEmpty()) {
                p.addChatMessage(new ChatComponentText("shop list: page " + page + " out of range 0.." + (pages - 1)));
                return;
            }
            p.addChatMessage(new ChatComponentText("shop: " + total + " item(s), page " + page + "/" + (pages - 1)));
            for (int i = 0; i < list.size(); i++) {
                carliber.mm.NpcShopIndex.Entry en = list.get(i);
                p.addChatMessage(new ChatComponentText("  " + en.stack.getUnlocalizedName() + "  price " + en.price
                        + "  " + en.uid));
            }
            return;
        }
        if (args[1].equals("buy")) {
            if (args.length < 3) {
                p.addChatMessage(new ChatComponentText("usage: shop buy <uid> [n]"));
                return;
            }
            int n = 1;
            if (args.length >= 4) {
                try { n = Integer.parseInt(args[3]); } catch (Exception e) { n = 1; }
            }
            if (n < 1) n = 1;
            if (n > 2304) n = 2304; // 同 take 上限:整背包
            carliber.mm.NpcShopIndex.Entry en = carliber.mm.NpcShopIndex.find(args[2]);
            if (en == null) {
                p.addChatMessage(new ChatComponentText("not in shop: " + args[2] + " (see shop list)"));
                return;
            }
            String r = carliber.mm.NpcShopIndex.buy(p, en, n, carliber.value.StorageData.get(p.worldObj));
            cpw.mods.fml.common.FMLLog.info("[carliber] shop by %s: %s", p.getCommandSenderName(), r);
            p.addChatMessage(new ChatComponentText(r));
            return;
        }
        p.addChatMessage(new ChatComponentText("usage: shop list [page] | shop buy <uid> [n] | shop money"));
    }

    /** /carliber take <uid> [n] — withdraw into the inventory (GUI batch path, quantize-first) */
    private void take(EntityPlayerMP p, String[] args) {
        if (args.length < 2) { p.addChatMessage(new ChatComponentText("usage: take <uid> [n] — uids via /carliber list")); return; }
        String uid = args[1];
        int want = 64;
        try { want = Integer.parseInt(args.length > 2 ? args[2] : "64"); } catch (Exception ignored) {}
        if (want < 1) want = 1;
        if (want > 2304) want = 2304; // clamp: 36 full stacks = whole main inventory
        StorageData st = StorageData.get(p.worldObj);
        if (st.count(uid) <= 0) { p.addChatMessage(new ChatComponentText("not stored: " + uid)); return; }
        if (st.protoOf(uid) == null || st.protoOf(uid).getItem() == null) { p.addChatMessage(new ChatComponentText("no prototype for: " + uid)); return; }
        int given = give(p, st, uid, want);
        if (given <= 0) { p.addChatMessage(new ChatComponentText("inventory full")); return; }
        p.addChatMessage(new ChatComponentText("took " + given + "x " + uid + " (left " + st.count(uid) + ")"));
    }

    /** 从存储发 want 个到背包(按最大堆叠分批,背包满即停;只 withdraw 实际给出数)。返回给出数。take / schematic stock 共用。 */
    static int give(EntityPlayerMP p, StorageData st, String uid, int want) {
        long have = st.count(uid);
        ItemStack proto = st.protoOf(uid);
        if (have <= 0 || want <= 0 || proto == null || proto.getItem() == null) return 0;
        proto = proto.copy(); // protoOf returns the SHARED stored prototype — never mutate it
        proto.stackSize = 1;
        int take = (int) Math.min(want, have);
        int cap = Math.max(1, proto.getMaxStackSize());
        int given = 0;
        while (given < take) { // hand out in maxStackSize batches; stop at the first overflow
            int batch = Math.min(cap, take - given);
            ItemStack give = proto.copy();
            give.stackSize = batch;
            if (p.inventory.addItemStackToInventory(give)) {
                given += batch;
            } else if (give.stackSize < batch) { // partial: give.stackSize = the remainder NOT stored
                given += batch - give.stackSize;
                break;
            } else {
                break; // inventory full — overflow stays stored, nothing dropped
            }
        }
        if (given <= 0) return 0;
        st.withdraw(uid, given); // withdraw ONLY what was actually handed out
        p.updateHeldItem();
        return given;
    }

    /** 背包主栏里与 proto 同物品同 meta 的个数。 */
    static long inInventory(EntityPlayerMP p, ItemStack proto) {
        long n = 0;
        for (int i = 0; i < p.inventory.mainInventory.length; i++) {
            ItemStack s = p.inventory.mainInventory[i];
            if (s != null && s.isItemEqual(proto)) n += s.stackSize;
        }
        return n;
    }

    /** /carliber schematic list | materials <name> | stock <name> [recursive](P3c,设计稿 doc/craft-design.md §9.2):
     *   自读 schematics/<name>.schematic(Schematica Alpha,不依赖 Schematica)→ 材料清单 → 对账。
     *   materials = 每项 需求 | 存量 | 缺口(只读);stock = 缺口先按 source 0 递归 craft 补足(带 recursive),再从存储发到背包
     *   (背包满即停,可重复执行只补剩余);无物品 / 无配方 / 合成失败 / 背包满 逐项列出。文件:单人 = 客户端 schematics/ 同目录,
     *   专用服务器需玩家自放(上传包待 P5+)。 */
    private void schematic(EntityPlayerMP p, String[] args) {
        String usage = "usage: schematic list | materials <name> | stock <name> [recursive]";
        if (args.length < 2) { p.addChatMessage(new ChatComponentText(usage)); return; }
        String sub = args[1];
        if (sub.equals("list")) {
            List<String> names = carliber.schematic.SchematicReader.list();
            p.addChatMessage(new ChatComponentText(names.isEmpty()
                    ? "no .schematic in " + carliber.schematic.SchematicReader.dir()
                    : "schematics: " + names));
            return;
        }
        if (!(sub.equals("materials") || sub.equals("stock")) || args.length < 3) {
            p.addChatMessage(new ChatComponentText(usage)); return;
        }
        String name = args[2];
        boolean rec = false;
        for (int i = 3; i < args.length; i++) if (args[i].equalsIgnoreCase("recursive")) rec = true;
        carliber.schematic.SchematicReader.Materials m;
        try {
            m = carliber.schematic.SchematicReader.read(name);
        } catch (Exception e) {
            p.addChatMessage(new ChatComponentText("cannot read " + name + ": " + e.getMessage())); return;
        }
        carliber.schematic.SchematicReader.Bill b = carliber.schematic.SchematicReader.resolve(m);
        StorageData st = StorageData.get(p.worldObj);
        boolean stock = sub.equals("stock");
        StringBuilder out = new StringBuilder(name).append(": ").append(carliber.schematic.SchematicReader.summary(m, b));
        int handed = 0;
        int crafted = 0;
        List<String> cannot = new ArrayList<String>();
        for (Map.Entry<String, ItemStack> e : b.protos.entrySet()) {
            String uid = e.getKey();
            long need = b.need.get(uid).longValue();
            long have = st.count(uid) + inInventory(p, e.getValue()); // 存量 = 存储 + 背包里已发的(打印机放掉多少就少多少)
            long gap = need - have;
            if (!stock) {
                out.append("\n  ").append(need).append("x ").append(uid).append(" | have ").append(have).append(" | gap ").append(gap);
                continue;
            }
            if (gap <= 0) continue;
            long want = need - inInventory(p, e.getValue()); // 背包还差的 = 要发的量
            List<carliber.recipe.Recipe> rs = rec ? carliber.recipe.ReverseRecipeIndex.reverseRecipes(e.getValue()) : null;
            if (rec && rs.isEmpty()) cannot.add(uid + ": no recipe, short " + gap);
            if (rec && !rs.isEmpty() && st.count(uid) < want) {
                int per = Math.max(1, rs.get(0).output.stackSize);
                String r = rs.get(0).craftRecursive(st, (want - st.count(uid) + per - 1) / per);
                if (r.startsWith("crafted")) crafted++;
                else cannot.add(uid + ": " + r);
            }
            int g = give(p, st, uid, (int) Math.min(want, 2304L)); // player-controlled cap, same as take
            handed += g;
            if (g < want) cannot.add(uid + ": inventory full or short, left " + (want - g));
        }
        if (stock) {
            out.append("\n  handed ").append(handed).append(", crafted ").append(crafted).append(cannot.isEmpty() ? "" : "\n  cannot: " + cannot);
        }
        cpw.mods.fml.common.FMLLog.info("[carliber] schematic %s by %s: %s", new Object[]{sub, p.getCommandSenderName(), out.toString().replace((char) 10, ' ')});
        for (String line : out.toString().split("\n")) p.addChatMessage(new ChatComponentText(line));
    }

    /** /carliber cheat structure list | <type> [x z] | mod <index|name> [x z] — 作弊：现场召唤原版/模组遗迹；cfg [cheat] structure 默认关 */
    private void cheat(EntityPlayerMP p, String[] args) {
        String usage = "usage: cheat structure list | <"
                + java.util.Arrays.toString(carliber.cheat.StructureSummon.TYPES) + "> [x z] | mod <index|name> [x z]";
        if (args.length < 3 || !args[1].equals("structure")) {
            p.addChatMessage(new ChatComponentText(usage));
            return;
        }
        if (args[2].equals("list")) {
            if (!carliber.CarliberMod.cheatStructure) {
                p.addChatMessage(new ChatComponentText("disabled: set [cheat] structure=true in carliber.cfg"));
                return;
            }
            p.addChatMessage(new ChatComponentText("vanilla: "
                    + java.util.Arrays.toString(carliber.cheat.StructureSummon.TYPES)));
            java.util.List<String> lines = carliber.cheat.StructureSummon.listMods();
            for (int i = 0; i < lines.size(); i++) p.addChatMessage(new ChatComponentText(lines.get(i)));
            return;
        }
        if (args[2].equals("rec")) {
            if (!carliber.CarliberMod.cheatStructure) {
                p.addChatMessage(new ChatComponentText("disabled: set [cheat] structure=true in carliber.cfg"));
                return;
            }
            if (args.length < 4) {
                p.addChatMessage(new ChatComponentText("usage: cheat structure rec list | <name|random> [x z]"));
                return;
            }
            if (args[3].equals("list")) {
                java.util.List<String> rc = carliber.cheat.StructureSummon.recNames();
                if (rc == null) { p.addChatMessage(new ChatComponentText("RecurrentComplex not installed")); return; }
                p.addChatMessage(new ChatComponentText("RC structures(" + rc.size() + "):"));
                StringBuilder line = new StringBuilder();
                for (int i = 0; i < rc.size(); i++) {
                    if (line.length() > 0) line.append(", ");
                    line.append(rc.get(i));
                    if (i % 6 == 5 || i == rc.size() - 1) {
                        p.addChatMessage(new ChatComponentText("  " + line));
                        line.setLength(0);
                    }
                }
                return;
            }
            int rx = (int) Math.floor(p.posX);
            int rz = (int) Math.floor(p.posZ);
            if (args.length > 5) {
                try {
                    rx = Integer.parseInt(args[4]);
                    rz = Integer.parseInt(args[5]);
                } catch (NumberFormatException e) {
                    p.addChatMessage(new ChatComponentText("bad coords: " + args[4] + " " + args[5]));
                    return;
                }
                if (rx > 30000000) rx = 30000000;
                if (rx < -30000000) rx = -30000000;
                if (rz > 30000000) rz = 30000000;
                if (rz < -30000000) rz = -30000000;
            }
            String rr = carliber.cheat.StructureSummon.summonRec(p.worldObj, p, args[3], rx, rz);
            cpw.mods.fml.common.FMLLog.info("[carliber] cheat structure rec %s by %s: %s",
                    new Object[]{args[3], p.getCommandSenderName(), rr});
            p.addChatMessage(new ChatComponentText(rr));
            return;
        }
        boolean isMod = args[2].equals("mod");
        if (isMod && args.length < 4) {
            p.addChatMessage(new ChatComponentText(usage));
            return;
        }
        String sel = isMod ? args[3] : args[2];
        int xi = isMod ? 4 : 3;
        int x = (int) Math.floor(p.posX);
        int z = (int) Math.floor(p.posZ);
        if (args.length > xi + 1) {
            try {
                x = Integer.parseInt(args[xi]);
                z = Integer.parseInt(args[xi + 1]);
            } catch (NumberFormatException e) {
                p.addChatMessage(new ChatComponentText("bad coords: " + args[xi] + " " + args[xi + 1]));
                return;
            }
            if (x > 30000000) x = 30000000;
            if (x < -30000000) x = -30000000;
            if (z > 30000000) z = 30000000;
            if (z < -30000000) z = -30000000;
        }
        String r = isMod
                ? carliber.cheat.StructureSummon.summonMod(p.worldObj, sel, x, z)
                : carliber.cheat.StructureSummon.summon(p.worldObj, sel, x, z);
        cpw.mods.fml.common.FMLLog.info("[carliber] cheat structure %s%s by %s: %s",
                new Object[]{(isMod ? "mod " : ""), sel, p.getCommandSenderName(), r});
        p.addChatMessage(new ChatComponentText(r));
    }

    /** /carliber list [page] — stored item uids + counts (page = 8 lines) */
    private void list(EntityPlayer p) {
        StorageData st = StorageData.get(p.worldObj);
        if (st.counts.isEmpty() && st.resources.isEmpty()) {
            p.addChatMessage(new ChatComponentText("storage empty — hold an item and /carliber store"));
            return;
        }
        StringBuilder sb = new StringBuilder("items(" + st.counts.size() + "): ");
        int i = 0;
        for (Map.Entry<String, Long> e : st.counts.entrySet()) {
            if (i++ >= 8) { sb.append("... (more)"); break; }
            sb.append(e.getKey()).append("x").append(
                    e.getValue().longValue() == carliber.value.StorageData.INF ? "\u221e" : e.getValue()).append(' ');
        }
        p.addChatMessage(new ChatComponentText(sb.toString()));
        if (!st.resources.isEmpty()) resdump((EntityPlayerMP) p);
    }

    /** /carliber giveres <uid|-uid> [amount] — add/take a resource unit count */
    private void giveres(EntityPlayerMP p, String[] args) {
        if (args.length < 2) {
            p.addChatMessage(new ChatComponentText("usage: giveres <uid|-uid> [amount] e.g. rf 5000, fluid:water 2000, xp 64"));
            return;
        }
        long n = 1;
        try { n = Long.parseLong(args.length > 2 ? args[2] : "1"); } catch (Exception ignored) {}
        if (n > 1000000000L) n = 1000000000L; // clamp: hostile input guard
        StorageData st = StorageData.get(p.worldObj);
        String uid;
        if (args[1].startsWith("-")) {
            uid = args[1].substring(1);
            st.takeRes(uid, n);
        } else {
            uid = args[1];
            st.addRes(uid, n);
        }
        p.addChatMessage(new ChatComponentText(args[1] + " -> " + st.countRes(uid)));
    }

    private void resdump(EntityPlayerMP p) {
        StorageData st = StorageData.get(p.worldObj);
        StringBuilder sb = new StringBuilder("resources: ");
        for (Map.Entry<String, Long> e : st.resources.entrySet()) sb.append(e.getKey()).append('=').append(e.getValue()).append(' ');
        p.addChatMessage(new ChatComponentText(sb.toString()));
    }

    /** /carliber facility <list|probe|add|release|remove|toggle|reseed|harvest> ... — 无 GUI 时的唯一操作面（§6）。
     *  支持非玩家 sender（服务端控制台），此时跑在 overworld 上。 */
    /** /carliber aecell <inject|extract|list> [modid:name] [n] — drives the REAL bridge
     *  cell handler paths (same objects the AE2 network would use) for console verification. */
    /** /carliber xplock [status|on|off|level <n>] — 运行时开关经验等级锁定（持久化写 carliber.cfg expLock.*） */
    private void xplock(net.minecraft.command.ICommandSender p, String[] args) {
        String op = args.length < 2 ? "status" : args[1];
        if (op.equals("on")) CarliberMod.expLockEnabled = true;
        else if (op.equals("off")) CarliberMod.expLockEnabled = false;
        else if (op.equals("level")) {
            if (args.length < 3) { say(p, "usage: xplock [status|on|off|level <n>]"); return; }
            int v;
            try { v = Integer.parseInt(args[2]); } catch (Exception e) { say(p, "bad level: " + args[2]); return; }
            if (v < 0) { say(p, "bad level: " + args[2]); return; }
            CarliberMod.expLockLevel = v;
        } else if (!op.equals("status")) {
            say(p, "usage: xplock [status|on|off|level <n>]");
            return;
        }
        say(p, "xplock " + (CarliberMod.expLockEnabled ? "on" : "off") + " level=" + CarliberMod.expLockLevel
                + " (runtime; edit carliber.cfg expLock.* to persist)");
    }

    private void aecell(net.minecraft.command.ICommandSender p, String[] args) {
        // 框架：CELL 只在 AE2 在场时注册（AeCompat.init 成功分支）；缺席时零痕迹，响亮拒绝
        if (carliber.item.ItemAeCell.CELL == null) {
            p.addChatMessage(new ChatComponentText("AE2 not present, bridge cell inactive"));
            return;
        }
        String op = args.length < 2 ? "list" : args[1];
        carliber.ae.CarliberCellHandler handler = new carliber.ae.CarliberCellHandler();
        net.minecraft.item.ItemStack cellItem =
                new net.minecraft.item.ItemStack(carliber.item.ItemAeCell.CELL);
        appeng.api.storage.IMEInventoryHandler<appeng.api.storage.data.IAEItemStack> inv =
                handler.getCellInventory(cellItem, null, appeng.api.storage.StorageChannel.ITEMS);
        if (inv == null) { p.addChatMessage(new ChatComponentText("bridge init failed")); return; }

        if (op.equals("list")) {
            appeng.api.storage.data.IItemList<appeng.api.storage.data.IAEItemStack> list =
                    appeng.api.AEApi.instance().storage().createItemList();
            inv.getAvailableItems(list);
            StringBuilder sb = new StringBuilder("ae list(" + list.size() + "): ");
            int i = 0;
            for (Object o : list) {
                if (i++ >= 8) { sb.append("..."); break; }
                appeng.api.storage.data.IAEItemStack s = (appeng.api.storage.data.IAEItemStack) o;
                sb.append(s.getItemStack().getUnlocalizedName()).append("x")
                        .append(s.getStackSize() == Long.MAX_VALUE / 2 ? "\u221e" : s.getStackSize()).append(' ');
            }
            p.addChatMessage(new ChatComponentText(sb.toString()));
            cpw.mods.fml.common.FMLLog.info("[carliber] aecell: %s", sb.toString());
            return;
        }
        if (args.length < 3) { p.addChatMessage(new ChatComponentText("usage: aecell <inject|extract|list> <modid:name> [n]")); return; }
        net.minecraft.item.ItemStack proto = facilitySubject(
                net.minecraft.server.MinecraftServer.getServer().worldServers[0], args[2] + "@0");
        if (proto == null) { p.addChatMessage(new ChatComponentText("no item: " + args[2])); return; }
        long n = 1;
        try { n = Long.parseLong(args.length > 3 ? args[3] : "1"); } catch (Exception ignored) {}
        appeng.api.storage.data.IAEItemStack req =
                appeng.api.AEApi.instance().storage().createItemStack(proto);
        req.setStackSize(n);
        if (op.equals("inject")) {
            appeng.api.storage.data.IAEItemStack rest =
                    inv.injectItems(req, appeng.api.config.Actionable.MODULATE, null);
            p.addChatMessage(new ChatComponentText("injected " + n + " rest="
                    + (rest == null ? "0" : String.valueOf(rest.getStackSize()))));
        } else if (op.equals("extract")) {
            appeng.api.storage.data.IAEItemStack got =
                    inv.extractItems(req, appeng.api.config.Actionable.MODULATE, null);
            p.addChatMessage(new ChatComponentText("extracted "
                    + (got == null ? "0" : String.valueOf(got.getStackSize())) + " of " + n));
        } else {
            p.addChatMessage(new ChatComponentText("usage: aecell <inject|extract|list> <modid:name> [n]"));
        }
    }

    private void facility(net.minecraft.command.ICommandSender p, String[] args) {
        net.minecraft.world.World world = p instanceof EntityPlayer
                ? ((EntityPlayer) p).worldObj
                : net.minecraft.server.MinecraftServer.getServer().worldServers[0];
        carliber.value.FacilityHub hub = carliber.value.FacilityHub.get();
        if (hub == null) { say(p, "facility hub not ready"); return; }
        String op = args.length < 2 ? "list" : args[1];

        if (op.equals("list")) {
            if (hub.lines.isEmpty()) { say(p, "no facility lines"); return; }
            carliber.value.StorageData st = carliber.value.StorageData.get(world);
            for (int i = 0; i < hub.lines.size(); i++) {
                carliber.value.FacilityLine l = hub.lines.get(i);
                // 库存读产出而非底物：fruit 产物与底物不同物，读底物永远是 0
                String stockUid = l.subject;
                if (l.tpl.graft && st != null) {
                    net.minecraft.item.Item prod = net.minecraft.item.Item.getItemById(l.tpl.productId);
                    if (prod != null) stockUid = st.uidOf(new net.minecraft.item.ItemStack(prod, 1, l.tpl.productMeta));
                }
                boolean mobLine = "mob".equals(l.type);
                say(p, "#" + (i + 1) + " " + l.type + " " + l.subject
                        + " S=" + l.S + "/" + l.cap + " " + (l.period / 20) + "s"
                        + (l.on ? " on" : " off") + (l.reseed ? " reseed" : "")
                        + " " + (l.progress * 100 / Math.max(1, l.period)) + "%"
                        + (mobLine ? (" 产物" + l.tpl.mobProdIds.length + "种 可取" + l.captives.size() + "只")
                                   : " 库存=" + (st == null ? "?"
                                       : (st.count(stockUid) == carliber.value.StorageData.INF ? "\u221e" : String.valueOf(st.count(stockUid)))))
                        + (l.error != null ? (" ERR: " + l.error) : ""));
            }
            return;
        }

        if (op.equals("probe")) {
            if (args.length < 3) {
                say(p, "usage: facility add <crop|tree|flower|fruit|mob|fish|fishpool|bee> <uid|entityName> [群系]");
                return;
            }
            String uid = args[2];
            String type = args.length > 3 ? args[3] : "crop";
            if ("mob".equals(type)) {
                carliber.value.FacilityLine.Template tpl = new carliber.value.FacilityLine.Template();
                long t0 = System.currentTimeMillis();
                String err = carliber.facility.FacilitySampler.resolveMob(uid, tpl, -1);
                long ms = System.currentTimeMillis() - t0;
                say(p, "probe mob " + uid + " " + ms + "ms");
                if (err != null) { say(p, "ERR: " + err); return; }
                say(p, carliber.facility.FacilitySampler.describe(tpl));
                return;
            }
            if ("fish".equals(type) || "fishpool".equals(type)) {
                carliber.value.FacilityLine.Template tpl = new carliber.value.FacilityLine.Template();
                ItemStack held = facilitySubject(world, uid);
                if (held == null) { say(p, "no item for uid: " + uid); return; }
                String water = args.length > 4 ? args[4] : null;
                String err = "fish".equals(type)
                        ? carliber.facility.FacilitySampler.resolveFishRod(held, water, tpl)
                        : carliber.facility.FacilitySampler.resolveFishPool(held, tpl);
                say(p, "probe " + type + " " + uid + (water == null ? "" : " " + water));
                if (err != null) { say(p, "ERR: " + err); return; }
                say(p, carliber.facility.FacilitySampler.describe(tpl));
                return;
            }
            if ("bee".equals(type)) {
                carliber.value.FacilityLine.Template tpl = new carliber.value.FacilityLine.Template();
                ItemStack held = facilitySubject(world, uid);
                if (held == null) { say(p, "no item for uid: " + uid); return; }
                say(p, "probe bee " + uid);
                String err = carliber.facility.FacilitySampler.resolveBee(held, tpl);
                if (err != null) { say(p, "ERR: " + err); return; }
                say(p, carliber.facility.FacilitySampler.describe(tpl));
                return;
            }
            ItemStack subject = facilitySubject(world, uid);
            if (subject == null) {
                say(p, "no item for uid: " + uid + " (store it first or use modid:name@meta)");
                return;
            }
            carliber.value.FacilityLine.Template tpl = new carliber.value.FacilityLine.Template();
            long t0 = System.currentTimeMillis();
            String err = carliber.facility.FacilitySampler.resolve(subject, type, tpl);
            long ms = System.currentTimeMillis() - t0;
            say(p, "probe " + type + " " + uid + " " + ms + "ms");
            if (err != null) { say(p, "ERR: " + err); return; }
            say(p, carliber.facility.FacilitySampler.describe(tpl));
            return;
        }

        if (op.equals("add")) {
            String type;
            String uid;
            if (args.length >= 4) { type = args[2]; uid = args[3]; }
            else if (args.length == 3) { type = "crop"; uid = args[2]; }
            else {
                say(p, "usage: facility add <crop|tree|flower|fruit|mob|fish|fishpool|bee> <uid|entityName> [群系]");
                return;
            }
            if ("mob".equals(type)) {
                // mob 行 subject = EntityList 注册名（大小写不敏感），同名合并 S+1；命令造的产线无快照（snapshot=null）
                carliber.value.FacilityLine[] row = new carliber.value.FacilityLine[1];
                String err = carliber.facility.FacilitySampler.addMobLine(world, uid, -1, null, row);
                if (err != null) { say(p, "add failed: " + err); return; }
                say(p, "added/merged #" + (hub.lines.indexOf(row[0]) + 1) + " "
                        + carliber.facility.FacilitySampler.describe(row[0].tpl));
                return;
            }
            if ("fish".equals(type) || "fishpool".equals(type)) {
                // fish：uid=鱼竿，args[4]=群系（MMM 竿必填）；fishpool：uid=鱼饵
                ItemStack held = facilitySubject(world, uid);
                if (held == null) {
                    say(p, "no item for uid: " + uid + " (store it first or use modid:name@meta)");
                    return;
                }
                String water = args.length > 4 ? args[4] : null;
                carliber.value.FacilityLine l = new carliber.value.FacilityLine();
                l.type = type;
                l.subject = uid;
                l.form = carliber.value.FacilityLine.FORM_FISH;
                l.cap = Math.max(1, CarliberMod.facilityCap);
                l.period = Math.max(1, CarliberMod.facilityPeriodTicks);
                String err = "fish".equals(type)
                        ? carliber.facility.FacilitySampler.resolveFishRod(held, water, l.tpl)
                        : carliber.facility.FacilitySampler.resolveFishPool(held, l.tpl);
                if (err != null) { say(p, "add failed: " + err); return; }
                hub.lines.add(l);
                hub.markDirty();
                say(p, "added #" + hub.lines.size() + " " + carliber.facility.FacilitySampler.describe(l.tpl));
                return;
            }
            if ("bee".equals(type)) {
                // 虚拟蜂箱：uid=蜂后（女王蜂），只做标记、不消耗（用户 2027-01-02 口径）
                ItemStack held = facilitySubject(world, uid);
                if (held == null) {
                    say(p, "no item for uid: " + uid + " (store it first or use modid:name@meta)");
                    return;
                }
                carliber.value.FacilityLine l = new carliber.value.FacilityLine();
                l.type = "bee";
                l.subject = uid;
                l.form = carliber.value.FacilityLine.FORM_BEE;
                l.cap = Math.max(1, CarliberMod.facilityCap);
                l.period = Math.max(1, CarliberMod.facilityPeriodTicks);
                String err = carliber.facility.FacilitySampler.resolveBee(held, l.tpl);
                if (err != null) { say(p, "add failed: " + err); return; }
                hub.lines.add(l);
                hub.markDirty();
                say(p, "added #" + hub.lines.size() + " " + carliber.facility.FacilitySampler.describe(l.tpl));
                return;
            }
            ItemStack subject = facilitySubject(world, uid);
            if (subject == null) {
                say(p, "no item for uid: " + uid + " (store it first or use modid:name@meta)");
                return;
            }
            carliber.value.FacilityLine l = new carliber.value.FacilityLine();
            l.type = type;
            l.subject = uid;
            l.form = type.equals("fruit") ? carliber.value.FacilityLine.FORM_B
                    : type.equals("mob") ? carliber.value.FacilityLine.FORM_MOB
                    : carliber.value.FacilityLine.FORM_A;
            l.cap = Math.max(1, CarliberMod.facilityCap);
            l.period = Math.max(1, CarliberMod.facilityPeriodTicks);
            String err = carliber.facility.FacilitySampler.resolve(subject, type, l.tpl);
            if (err != null) { say(p, "add failed: " + err); return; }
            hub.lines.add(l);
            hub.markDirty();
            say(p, "added #" + hub.lines.size() + " " + carliber.facility.FacilitySampler.describe(l.tpl));
            return;
        }

        if (op.equals("release")) {
            // mob-store-design §2：按注册名放出快照个体（默认 1；all=全部）——需玩家做落点锚
            if (!(p instanceof EntityPlayer)) { say(p, "facility release needs a player"); return; }
            if (args.length < 3) { say(p, "usage: facility release <entityName> [n|all]"); return; }
            String want = args[2];
            int n = 1;
            if (args.length >= 4 && "all".equalsIgnoreCase(args[3])) n = Integer.MAX_VALUE;
            else if (args.length >= 4) {
                try { n = Integer.parseInt(args[3]); }
                catch (NumberFormatException e) { say(p, "usage: facility release <entityName> [n|all]"); return; }
            }
            carliber.value.FacilityLine hit = null;
            for (int i = 0; i < hub.lines.size(); i++) {
                carliber.value.FacilityLine l = hub.lines.get(i);
                if ("mob".equals(l.type) && l.subject != null && l.subject.equalsIgnoreCase(want)) { hit = l; break; }
            }
            if (hit == null) { say(p, "没有圈养的 " + want); return; }
            int before = hit.captives.size();
            if (before == 0) {
                say(p, hit.error != null ? ("不可取出: " + hit.error)
                        : "不可取出：该行为命令创建的产线（无个体快照）");
                return;
            }
            String relErr = carliber.facility.FacilitySampler.releaseMob(world, (EntityPlayer) p, hit, n);
            if (relErr != null) { say(p, "release failed: " + relErr); return; }
            say(p, "已放出 " + hit.subject + " ×" + Math.min(before, n)
                    + (hub.lines.contains(hit) ? "（剩 " + hit.captives.size() + " 只）" : "（该物种已清空，行删除）"));
            return;
        }

        carliber.value.FacilityLine line = facilityLineAt(hub, p, args);
        if (line == null) return;
        int idx = hub.lines.indexOf(line) + 1;

        if (op.equals("remove")) {
            hub.lines.remove(line);
            hub.markDirty();
            say(p, "removed #" + idx);
            return;
        }
        if (op.equals("toggle")) {
            line.on = !line.on;
            line.progress = 0;
            hub.markDirty();
            say(p, "#" + idx + (line.on ? " on" : " off"));
            return;
        }
        if (op.equals("reseed")) {
            line.reseed = !line.reseed;
            hub.markDirty();
            say(p, "#" + idx + (line.reseed ? " reseed on" : " reseed off"));
            return;
        }
        if (op.equals("harvest")) {
            int times = 1;
            try { times = Integer.parseInt(args.length > 3 ? args[3] : "1"); } catch (Exception ignored) {}
            if (times < 1) times = 1;
            if (times > 100) times = 100; // clamp: 防命令级连点卡 tick
            for (int i = 0; i < times; i++) carliber.server.FacilityTick.harvest(world, hub, line);
            say(p, "#" + idx + " harvested x" + times
                    + " S=" + line.S + "/" + line.cap
                    + (line.error != null ? (" ERR: " + line.error) : ""));
            return;
        }
        say(p, "usage: facility <list|probe|add|remove|toggle|reseed|harvest> ... (add mob <EntityList名>，如 cow/Zombie)");
    }

    /** /carliber time [day|night|off] — 永昼/永夜锁定（无参查看当前状态） */
    private void worldTime(EntityPlayerMP p, String[] args) {
        carliber.value.WorldControl h = carliber.value.WorldControl.get();
        if (h == null) { p.addChatMessage(new ChatComponentText("world control not available (no overworld)")); return; }
        net.minecraft.world.World w0 = net.minecraftforge.common.DimensionManager.getWorld(0);
        if (args.length < 2) {
            p.addChatMessage(new ChatComponentText("time: lock=" + carliber.value.WorldControl.TIME_NAMES[h.dayLock]
                    + " worldTime=" + (w0 == null ? p.worldObj.getWorldTime() : w0.getWorldTime())
                    + " | usage: /carliber time [day|night|off]"));
            return;
        }
        int mode = carliber.value.WorldControl.parseTimeLock(args[1]);
        if (mode < 0) { p.addChatMessage(new ChatComponentText("usage: /carliber time [day|night|off]")); return; }
        p.addChatMessage(new ChatComponentText(h.setTimeLock(mode, w0)));
    }

    /** /carliber weather [clear|rain|thunder|auto] — 天气锁定（无参查看当前状态） */
    private void worldWeather(EntityPlayerMP p, String[] args) {
        carliber.value.WorldControl h = carliber.value.WorldControl.get();
        if (h == null) { p.addChatMessage(new ChatComponentText("world control not available (no overworld)")); return; }
        net.minecraft.world.World w0 = net.minecraftforge.common.DimensionManager.getWorld(0);
        if (args.length < 2) {
            net.minecraft.world.storage.WorldInfo wi = (w0 == null ? p.worldObj : w0).getWorldInfo();
            p.addChatMessage(new ChatComponentText("weather: lock=" + carliber.value.WorldControl.WEATHER_NAMES[h.weatherLock]
                    + " raining=" + wi.isRaining() + " thundering=" + wi.isThundering()
                    + " | usage: /carliber weather [clear|rain|thunder|auto]"));
            return;
        }
        int mode = carliber.value.WorldControl.parseWeatherLock(args[1]);
        if (mode < 0) { p.addChatMessage(new ChatComponentText("usage: /carliber weather [clear|rain|thunder|auto]")); return; }
        p.addChatMessage(new ChatComponentText(h.setWeatherLock(mode, w0)));
    }

    /** /carliber undo [info] — 撤销最近一次手杖挖空/整地：先扣回已入存储的产物再还原方块 */
    private void undo(EntityPlayerMP p, String[] args) {
        carliber.value.UndoHub hub = carliber.value.UndoHub.get();
        if (hub == null) { p.addChatMessage(new ChatComponentText("undo not available (no overworld)")); return; }
        if (args.length >= 2 && args[1].equalsIgnoreCase("info")) {
            p.addChatMessage(new ChatComponentText(hub.infoText()));
            return;
        }
        String msg = hub.undo(StorageData.get(p.worldObj), net.minecraft.server.MinecraftServer.getServer());
        p.addChatMessage(new ChatComponentText(msg));
        cpw.mods.fml.common.FMLLog.info("[carliber] undo by %s: %s", p.getCommandSenderName(), msg);
        carliber.network.StorageNet.broadcastFull(p, StorageData.get(p.worldObj));
    }

    /** 聊天 + 日志双写：dev 实测靠服务端日志读回结果 */
    private static void say(net.minecraft.command.ICommandSender p, String msg) {
        p.addChatMessage(new ChatComponentText(msg));
        cpw.mods.fml.common.FMLLog.info("[carliber] facility: %s", msg);
    }

    private static ItemStack facilitySubject(net.minecraft.world.World world, String uid) {
        return StorageData.get(world).protoStack(uid);
    }

    private static carliber.value.FacilityLine facilityLineAt(
            carliber.value.FacilityHub hub, net.minecraft.command.ICommandSender p, String[] args) {
        if (args.length < 3) {
            p.addChatMessage(new ChatComponentText("usage: facility <remove|toggle|reseed|harvest> <index> (via facility list)"));
            return null;
        }
        int i;
        try { i = Integer.parseInt(args[2]) - 1; } catch (Exception e) { i = -1; }
        if (i < 0 || i >= hub.lines.size()) {
            p.addChatMessage(new ChatComponentText("bad index: " + args[2]));
            return null;
        }
        return hub.lines.get(i);
    }

    /** "~" = player coord (+ offset), else absolute — dev-aid coordinate parsing */
    private static int parseCoord(double base, String s) {
        s = s.trim();
        if (s.equals("~")) return (int) Math.floor(base);
        if (s.startsWith("~")) return (int) Math.floor(base) + Integer.parseInt(s.substring(1));
        return Integer.parseInt(s);
    }

    /** /carliber mark <x> <y> <z> [s] — dev aid: fire the staff's mark gesture
     *  through the REAL server path (same staffClick the item calls). 's' = sneak. */
    private void mark(EntityPlayerMP p, String[] args) {
        if (args.length < 4) {
            p.addChatMessage(new ChatComponentText("usage: mark <x> <y> <z> [s]"));
            return;
        }
        int x = parseCoord(p.posX, args[1]), y = parseCoord(p.posY, args[2]), z = parseCoord(p.posZ, args[3]);
        carliber.value.EnergyMarkHub hub = carliber.value.EnergyMarkHub.get();
        if (hub == null) return;
        int r;
        if (args.length >= 5 && args[4].equalsIgnoreCase("x")) {
            r = hub.unmark(p.worldObj.provider.dimensionId, x, y, z) ? 2 : 0; // dev: force unmark
        } else {
            r = hub.staffClick(p.worldObj, x, y, z); // real staff gesture path
        }
        carliber.network.EnergyNet.broadcast(hub, p.worldObj);
        p.addChatMessage(new ChatComponentText("mark -> " + r + " (0 not-machine 1 marked 3 toggled 4 unmarked)"));
    }

    /** /carliber debugfill [count] — dev aid: fill the storage with vanilla items in
     *  CREATIVE INVENTORY TAB ORDER (CreativeTabs.displayAllReleventItems per tab,
     *  tabAllSearch/tabInventory skipped), counts spanning every badge format tier
     *  (1, 64, 999, 9_999, 12_345, 999_999, 3_456_789, 1_234_567_890, 2^32, 2^40) so
     *  scrolling and the big-number badges can be eyeballed at once */
    private void debugfill(EntityPlayerMP p, String[] args) {
        int count = 150;
        if (args.length > 1) {
            try { count = Integer.parseInt(args[1]); } catch (NumberFormatException e) {
                p.addChatMessage(new ChatComponentText("usage: debugfill [count]"));
                return;
            }
        }
        if (count < 1) count = 1;
        if (count > 2000) count = 2000;
        long[] tiers = {1L, 7L, 64L, 999L, 9999L, 12345L, 999999L, 3456789L, 1234567890L, 4294967296L, 1099511627776L};
        StorageData st = StorageData.get(p.worldObj);
        java.util.List<ItemStack> pool = new java.util.ArrayList<ItemStack>();
        for (net.minecraft.creativetab.CreativeTabs tab : net.minecraft.creativetab.CreativeTabs.creativeTabArray) {
            if (tab == net.minecraft.creativetab.CreativeTabs.tabAllSearch) continue; // would duplicate every item
            if (tab == net.minecraft.creativetab.CreativeTabs.tabInventory) continue; // player inventory tab
            tab.displayAllReleventItems(pool);
        }
        int added = 0;
        for (int i = 0; i < count && i < pool.size(); i++) {
            ItemStack proto = pool.get(i);
            if (proto == null || proto.getItem() == null) continue;
            ItemStack one = new ItemStack(proto.getItem(), 1, proto.getItemDamage());
            long n = tiers[added % tiers.length];
            st.counts.put(StorageData.uidOf(one), Long.valueOf(n));
            added++;
        }
        st.markDirty();
        carliber.network.StorageNet.broadcastFull(p, st);
        p.addChatMessage(new ChatComponentText("debugfill: " + added + " items (pool " + pool.size() + ")"));
    }

    /** /carliber decontest — diagnostics: dump the decon recipes for the held item */
    private void decontest(EntityPlayerMP p) {
        ItemStack probe = p.inventory.getCurrentItem();
        if (probe == null) {
            p.addChatMessage(new ChatComponentText("hold an item first"));
            return;
        }
        java.util.List<carliber.recipe.RecipeIndex.DeconRecipe> rs =
                carliber.recipe.RecipeIndex.getRecipes(probe);
        String head = "[carliber] decontest " + probe.getItem() + " recipes=" + rs.size()
                + " total=" + carliber.recipe.RecipeIndex.map.size();
        p.addChatMessage(new ChatComponentText(head));
        cpw.mods.fml.common.FMLLog.info(head, new Object[0]);
        for (int i = 0; i < rs.size(); i++) {
            carliber.recipe.RecipeIndex.DeconRecipe r = rs.get(i);
            StringBuilder sb = new StringBuilder("recipe " + i + " " + r.width + "x" + r.height
                    + " out=" + r.result.stackSize);
            for (int s = 0; s < r.ingredients.length; s++) {
                ItemStack ing = r.ingredients[s];
                if (ing == null) continue;
                int vc = r.variants != null && r.variants[s] != null ? r.variants[s].size() : 0;
                sb.append(" [").append(s).append(":").append(ing.getItem()).append("@")
                        .append(ing.getItemDamage()).append(" v").append(vc).append("]");
            }
            String line = sb.toString();
            p.addChatMessage(new ChatComponentText(line));
            cpw.mods.fml.common.FMLLog.info(line, new Object[0]);
        }
    }

    private void tryDump(ICommandSender sender) {
        try {
            File dir = new File("dumps");
            dir.mkdirs();
            File out = new File(dir, "items.json");
            Map<String, Object> root = new LinkedHashMap<String, Object>();
            Map<String, Object> items = new TreeMap<String, Object>();
            for (Object o : Item.itemRegistry) {
                Item it = (Item) o;
                Map<String, Object> e = new LinkedHashMap<String, Object>();
                ItemStack s = new ItemStack(it);
                e.put("display", s.getDisplayName());
                items.put(PriceRegistry.key(it), e);
            }
            root.put("items", items);
            String json = new Gson().toJson(root);
            java.io.FileOutputStream fos = new java.io.FileOutputStream(out);
            fos.write(json.getBytes("UTF-8"));
            fos.close();
            sender.addChatMessage(new ChatComponentText("Dumped to " + out.getAbsolutePath()));
        } catch (Throwable t) {
            sender.addChatMessage(new ChatComponentText("Dump failed: " + t));
        }
    }

    /** automated-test helpers via a server-side fake player */
    private void handleBot(ICommandSender sender, String[] args) {
        net.minecraft.server.MinecraftServer srv = net.minecraft.server.MinecraftServer.getServer();
        net.minecraft.world.WorldServer w = net.minecraftforge.common.DimensionManager.getWorld(0);
        if (w == null) { sender.addChatMessage(new ChatComponentText("overworld not loaded")); return; }
        net.minecraft.entity.player.EntityPlayerMP bot =
            net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(w);
        String op = args.length > 1 ? args[1] : "state";
        String a1 = args.length > 2 ? args[2] : "";
        String a2 = args.length > 3 ? args[3] : "1";

        if (op.equals("give")) {
            net.minecraft.item.Item it = PriceRegistry.getItem(a1);
            if (it == null) { sender.addChatMessage(new ChatComponentText("unknown item: " + a1)); return; }
            int n = 1; try { n = Integer.parseInt(a2); } catch (Exception ignored) {}
            ItemStack st = new ItemStack(it, n);
            net.minecraft.entity.player.InventoryPlayer inv = bot.inventory;
            if (!inv.addItemStackToInventory(st)) {
                net.minecraft.entity.item.EntityItem drop = new net.minecraft.entity.item.EntityItem(w, bot.posX, bot.posY, bot.posZ, st);
                w.spawnEntityInWorld(drop);
            }
            sender.addChatMessage(new ChatComponentText("gave bot " + n + "x " + a1));
        } else if (op.equals("store")) {
            // verification hook: deposit bot's held stack through the REAL deposit
            // path (runs the INF rules) — console-visible echo
            ItemStack held = bot.inventory.getCurrentItem();
            if (held == null) { sender.addChatMessage(new ChatComponentText("bot holds nothing")); }
            else {
                String uid = StorageData.uidOf(held);
                int n = held.stackSize;
                String err = StorageData.get(w).deposit(held);
                if (err != null) sender.addChatMessage(new ChatComponentText("ERR " + err));
                else {
                    bot.inventory.setInventorySlotContents(bot.inventory.currentItem, null);
                    sender.addChatMessage(new ChatComponentText("bot stored " + n + "x -> " + uid
                            + " total " + StorageData.get(w).count(uid)));
                }
            }
        } else if (op.equals("take")) {
            // verification hook: withdraw through the REAL withdraw path (INF
            // must not drain). a1 = "modid:name", a2 = amount
            ItemStack probe = facilitySubject(w, a1 + "@0");
            if (probe == null) { sender.addChatMessage(new ChatComponentText("no item: " + a1)); return; }
            String uid = StorageData.uidOf(probe);
            StorageData st = StorageData.get(w);
            long got = st.withdraw(uid, Long.parseLong(a2));
            sender.addChatMessage(new ChatComponentText("bot took " + got + "x " + uid
                    + " left " + (st.count(uid) == StorageData.INF ? "\u221e" : String.valueOf(st.count(uid)))));
        } else if (op.equals("clear")) {
            for (int i = 0; i < bot.inventory.mainInventory.length; i++) bot.inventory.mainInventory[i] = null;
            sender.addChatMessage(new ChatComponentText("bot inventory cleared"));
        } else if (op.equals("furnace")) {
            // test rig: a furnace TE + open container — big-stack slotClick repro
            net.minecraft.tileentity.TileEntityFurnace te = new net.minecraft.tileentity.TileEntityFurnace();
            te.setWorldObj(w);
            bot.openContainer = new net.minecraft.inventory.ContainerFurnace(bot.inventory, te);
            sender.addChatMessage(new ChatComponentText("bot furnace container open (slots 0=in 1=fuel 2=out)"));
        } else if (op.equals("click")) {
            // click <slot> <button> <mode> — run the REAL server slotClick path
            if (bot.openContainer == null) { sender.addChatMessage(new ChatComponentText("no container open")); return; }
            int slot = 1, button = 0, cmode = 0;
            try { slot = Integer.parseInt(a1); } catch (Exception ignored) {}
            try { button = Integer.parseInt(a2); } catch (Exception ignored) {}
            bot.openContainer.slotClick(slot, button, cmode, bot);
            sender.addChatMessage(new ChatComponentText("clicked slot=" + slot + " button=" + button));
        } else if (op.equals("slots")) {
            if (bot.openContainer == null) { sender.addChatMessage(new ChatComponentText("no container open")); return; }
            StringBuilder s2 = new StringBuilder("slots:");
            for (int i = 0; i < bot.openContainer.inventorySlots.size(); i++) {
                net.minecraft.inventory.Slot s = (net.minecraft.inventory.Slot) bot.openContainer.inventorySlots.get(i);
                ItemStack st = s.getStack();
                s2.append(" [").append(i).append(":")
                 .append(st == null ? "null" : st.stackSize + "x" + st.getDisplayName()).append("]");
            }
            ItemStack cur = bot.inventory.getItemStack();
            s2.append(" cursor=").append(cur == null ? "null" : cur.stackSize + "x" + cur.getDisplayName());
            cpw.mods.fml.common.FMLLog.info("[carliber] BOT %s", new Object[]{s2.toString()});
            sender.addChatMessage(new ChatComponentText(s2.toString()));
        }
        // state is always printed
        StringBuilder sb = new StringBuilder("BOT state: inv=[");
        for (int i = 0; i < 9; i++) {
            ItemStack s = bot.inventory.mainInventory[i];
            if (s != null) sb.append(i).append(":").append(s.stackSize).append("x").append(s.getDisplayName()).append(" ");
        }
        sender.addChatMessage(new ChatComponentText(sb.append("]").toString()));
    }
}
