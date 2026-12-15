package wheelchair;

import com.google.gson.Gson;
import wheelchair.value.PriceRegistry;
import wheelchair.value.StorageData;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 存储数据层入口（GUI 按原型重写前的唯一存取路径） */
public class CommandWheelchair extends CommandBase {
    @Override
    public String getCommandName() { return "wheelchair"; }

    @Override
    public String getCommandUsage(ICommandSender sender) {
        return "/wheelchair [store|take|giveres|resdump|list|dump|bot]";
    }

    @Override
    public int getRequiredPermissionLevel() { return 2; } // op-only: giveres/facility/aecell/bot mutate global storage

    @Override
    public void processCommand(ICommandSender sender, String[] args) {
        String sub = args.length == 0 ? "list" : args[0];
        cpw.mods.fml.common.FMLLog.info("[wheelchair] called by %s sub=%s", sender.getCommandSenderName(), sub);

        if (sub.equals("dump")) { tryDump(sender); return; }
        if (sub.equals("bot")) { handleBot(sender, args); return; }
        if (sub.equals("facility")) { facility(sender, args); return; }
        if (sub.equals("aecell")) { aecell(sender, args); return; }

        if (!(sender instanceof EntityPlayerMP)) {
            sender.addChatMessage(new ChatComponentText("This subcommand needs a player. Try: /wheelchair dump|bot"));
            return;
        }
        EntityPlayerMP p = (EntityPlayerMP) sender;

        if (sub.equals("store")) { store(p); return; }
        if (sub.equals("take")) { take(p, args); return; }
        if (sub.equals("list")) { list(p); return; }
        if (sub.equals("giveres")) { giveres(p, args); return; }
        if (sub.equals("resdump")) { resdump(p); return; }
        if (sub.equals("debugfill")) { debugfill(p, args); return; }
        if (sub.equals("decontest")) { decontest(p); return; }
        if (sub.equals("mark")) { mark(p, args); return; }
        if (sub.equals("wcst")) { // dev aid: cycle the staff top mode (same write the Shift+right-click does)
            wheelchair.value.StaffProfile prof = wheelchair.value.StaffProfile.get(p.worldObj);
            prof.topMode = (prof.topMode + 1) % 5;
            prof.markDirty();
            wheelchair.WheelchairMod.network.sendTo(
                    new wheelchair.network.PacketStaffCfgSync(prof), p);
            p.addChatMessage(new ChatComponentText("topMode=" + prof.topMode
                    + " " + wheelchair.value.StaffProfile.TOP_MODE_NAMES[prof.topMode]));
            return;
        }
        if (sub.equals("wce")) {
            p.openGui(wheelchair.WheelchairMod.instance, 6, p.worldObj, 0, 0, 0);
            return;
        }
        if (sub.equals("wca")) {
            wheelchair.value.AccelHub hub = wheelchair.value.AccelHub.get();
            if (hub == null) return;
            p.addChatMessage(new ChatComponentText("accel on=" + hub.on + " marks=" + hub.marks.size()));
            for (int i = 0; i < hub.marks.size(); i++) {
                wheelchair.value.AccelHub.Mark m = hub.marks.get(i);
                p.addChatMessage(new ChatComponentText("accel " + (m.isEntity ? ("ent " + m.entityId) : (m.dim + " " + m.x + " " + m.y + " " + m.z))
                        + " r" + m.radius + " x" + m.rate
                        + " left=" + (m.remain < 0 ? "永久" : (m.remain / 20 + "s"))
                        + (m.isEntity ? "" : " cov=" + m.cov)));
            }
            return;
        }
        if (sub.equals("wcp")) {
            wheelchair.value.StorageData st = wheelchair.value.StorageData.get(p.worldObj);
            p.addChatMessage(new ChatComponentText("pool rf=" + st.countRes("rf")));
            wheelchair.value.EnergyMarkHub hub = wheelchair.value.EnergyMarkHub.get();
            if (hub != null) {
                for (int i = 0; i < hub.marks.size(); i++) {
                    wheelchair.value.EnergyMarkHub.Mark m = hub.marks.get(i);
                    p.addChatMessage(new ChatComponentText("mark " + m.dim + " " + m.x + " " + m.y + " " + m.z
                            + " " + (m.store ? "store" : "take") + (m.eu ? " EU" : " RF") + " rate=" + m.rate + "/t"));
                }
            }
            return;
        }
        p.addChatMessage(new ChatComponentText(getCommandUsage(sender)));
    }

    /** /wheelchair store — deposit the held stack (same semantics as GUI deposit) */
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

    /** /wheelchair take <uid> [n] — withdraw into the inventory (GUI batch path, quantize-first) */
    private void take(EntityPlayerMP p, String[] args) {
        if (args.length < 2) { p.addChatMessage(new ChatComponentText("usage: take <uid> [n] — uids via /wheelchair list")); return; }
        String uid = args[1];
        int want = 64;
        try { want = Integer.parseInt(args.length > 2 ? args[2] : "64"); } catch (Exception ignored) {}
        if (want < 1) want = 1;
        if (want > 2304) want = 2304; // clamp: 36 full stacks = whole main inventory
        StorageData st = StorageData.get(p.worldObj);
        long have = st.count(uid);
        if (have <= 0) { p.addChatMessage(new ChatComponentText("not stored: " + uid)); return; }
        ItemStack proto = st.protoOf(uid);
        if (proto == null || proto.getItem() == null) { p.addChatMessage(new ChatComponentText("no prototype for: " + uid)); return; }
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
        if (given <= 0) { p.addChatMessage(new ChatComponentText("inventory full")); return; }
        st.withdraw(uid, given); // withdraw ONLY what was actually handed out
        p.updateHeldItem();
        p.addChatMessage(new ChatComponentText("took " + given + "x " + uid + " (left " + st.count(uid) + ")"));
    }

    /** /wheelchair list [page] — stored item uids + counts (page = 8 lines) */
    private void list(EntityPlayer p) {
        StorageData st = StorageData.get(p.worldObj);
        if (st.counts.isEmpty() && st.resources.isEmpty()) {
            p.addChatMessage(new ChatComponentText("storage empty — hold an item and /wheelchair store"));
            return;
        }
        StringBuilder sb = new StringBuilder("items(" + st.counts.size() + "): ");
        int i = 0;
        for (Map.Entry<String, Long> e : st.counts.entrySet()) {
            if (i++ >= 8) { sb.append("... (more)"); break; }
            sb.append(e.getKey()).append("x").append(
                    e.getValue().longValue() == wheelchair.value.StorageData.INF ? "\u221e" : e.getValue()).append(' ');
        }
        p.addChatMessage(new ChatComponentText(sb.toString()));
        if (!st.resources.isEmpty()) resdump((EntityPlayerMP) p);
    }

    /** /wheelchair giveres <uid|-uid> [amount] — add/take a resource unit count */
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

    /** /wheelchair facility <list|probe|add|release|remove|toggle|reseed|harvest> ... — 无 GUI 时的唯一操作面（§6）。
     *  支持非玩家 sender（服务端控制台），此时跑在 overworld 上。 */
    /** /wheelchair aecell <inject|extract|list> [modid:name] [n] — drives the REAL bridge
     *  cell handler paths (same objects the AE2 network would use) for console verification. */
    private void aecell(net.minecraft.command.ICommandSender p, String[] args) {
        // 框架：CELL 只在 AE2 在场时注册（AeCompat.init 成功分支）；缺席时零痕迹，响亮拒绝
        if (wheelchair.item.ItemAeCell.CELL == null) {
            p.addChatMessage(new ChatComponentText("AE2 not present, bridge cell inactive"));
            return;
        }
        String op = args.length < 2 ? "list" : args[1];
        wheelchair.ae.WheelchairCellHandler handler = new wheelchair.ae.WheelchairCellHandler();
        net.minecraft.item.ItemStack cellItem =
                new net.minecraft.item.ItemStack(wheelchair.item.ItemAeCell.CELL);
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
            cpw.mods.fml.common.FMLLog.info("[wheelchair] aecell: %s", sb.toString());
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
        wheelchair.value.FacilityHub hub = wheelchair.value.FacilityHub.get();
        if (hub == null) { say(p, "facility hub not ready"); return; }
        String op = args.length < 2 ? "list" : args[1];

        if (op.equals("list")) {
            if (hub.lines.isEmpty()) { say(p, "no facility lines"); return; }
            wheelchair.value.StorageData st = wheelchair.value.StorageData.get(world);
            for (int i = 0; i < hub.lines.size(); i++) {
                wheelchair.value.FacilityLine l = hub.lines.get(i);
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
                                       : (st.count(stockUid) == wheelchair.value.StorageData.INF ? "\u221e" : String.valueOf(st.count(stockUid)))))
                        + (l.error != null ? (" ERR: " + l.error) : ""));
            }
            return;
        }

        if (op.equals("probe")) {
            if (args.length < 3) {
                say(p, "usage: facility probe <uid|entityName> [crop|tree|flower|fruit|mob]");
                return;
            }
            String uid = args[2];
            String type = args.length > 3 ? args[3] : "crop";
            if ("mob".equals(type)) {
                wheelchair.value.FacilityLine.Template tpl = new wheelchair.value.FacilityLine.Template();
                long t0 = System.currentTimeMillis();
                String err = wheelchair.facility.FacilitySampler.resolveMob(uid, tpl, -1);
                long ms = System.currentTimeMillis() - t0;
                say(p, "probe mob " + uid + " " + ms + "ms");
                if (err != null) { say(p, "ERR: " + err); return; }
                say(p, wheelchair.facility.FacilitySampler.describe(tpl));
                return;
            }
            ItemStack subject = facilitySubject(world, uid);
            if (subject == null) {
                say(p, "no item for uid: " + uid + " (store it first or use modid:name@meta)");
                return;
            }
            wheelchair.value.FacilityLine.Template tpl = new wheelchair.value.FacilityLine.Template();
            long t0 = System.currentTimeMillis();
            String err = wheelchair.facility.FacilitySampler.resolve(subject, type, tpl);
            long ms = System.currentTimeMillis() - t0;
            say(p, "probe " + type + " " + uid + " " + ms + "ms");
            if (err != null) { say(p, "ERR: " + err); return; }
            say(p, wheelchair.facility.FacilitySampler.describe(tpl));
            return;
        }

        if (op.equals("add")) {
            String type;
            String uid;
            if (args.length >= 4) { type = args[2]; uid = args[3]; }
            else if (args.length == 3) { type = "crop"; uid = args[2]; }
            else {
                say(p, "usage: facility add <crop|tree|flower|fruit|mob> <uid|entityName>");
                return;
            }
            if ("mob".equals(type)) {
                // mob 行 subject = EntityList 注册名（大小写不敏感），同名合并 S+1；命令造的产线无快照（snapshot=null）
                wheelchair.value.FacilityLine[] row = new wheelchair.value.FacilityLine[1];
                String err = wheelchair.facility.FacilitySampler.addMobLine(world, uid, -1, null, row);
                if (err != null) { say(p, "add failed: " + err); return; }
                say(p, "added/merged #" + (hub.lines.indexOf(row[0]) + 1) + " "
                        + wheelchair.facility.FacilitySampler.describe(row[0].tpl));
                return;
            }
            ItemStack subject = facilitySubject(world, uid);
            if (subject == null) {
                say(p, "no item for uid: " + uid + " (store it first or use modid:name@meta)");
                return;
            }
            wheelchair.value.FacilityLine l = new wheelchair.value.FacilityLine();
            l.type = type;
            l.subject = uid;
            l.form = type.equals("fruit") ? wheelchair.value.FacilityLine.FORM_B
                    : type.equals("mob") ? wheelchair.value.FacilityLine.FORM_MOB
                    : wheelchair.value.FacilityLine.FORM_A;
            l.cap = Math.max(1, WheelchairMod.facilityCap);
            l.period = Math.max(1, WheelchairMod.facilityPeriodTicks);
            String err = wheelchair.facility.FacilitySampler.resolve(subject, type, l.tpl);
            if (err != null) { say(p, "add failed: " + err); return; }
            hub.lines.add(l);
            hub.markDirty();
            say(p, "added #" + hub.lines.size() + " " + wheelchair.facility.FacilitySampler.describe(l.tpl));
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
            wheelchair.value.FacilityLine hit = null;
            for (int i = 0; i < hub.lines.size(); i++) {
                wheelchair.value.FacilityLine l = hub.lines.get(i);
                if ("mob".equals(l.type) && l.subject != null && l.subject.equalsIgnoreCase(want)) { hit = l; break; }
            }
            if (hit == null) { say(p, "没有圈养的 " + want); return; }
            int before = hit.captives.size();
            if (before == 0) {
                say(p, hit.error != null ? ("不可取出: " + hit.error)
                        : "不可取出：该行为命令创建的产线（无个体快照）");
                return;
            }
            String relErr = wheelchair.facility.FacilitySampler.releaseMob(world, (EntityPlayer) p, hit, n);
            if (relErr != null) { say(p, "release failed: " + relErr); return; }
            say(p, "已放出 " + hit.subject + " ×" + Math.min(before, n)
                    + (hub.lines.contains(hit) ? "（剩 " + hit.captives.size() + " 只）" : "（该物种已清空，行删除）"));
            return;
        }

        wheelchair.value.FacilityLine line = facilityLineAt(hub, p, args);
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
            for (int i = 0; i < times; i++) wheelchair.server.FacilityTick.harvest(world, hub, line);
            say(p, "#" + idx + " harvested x" + times
                    + " S=" + line.S + "/" + line.cap
                    + (line.error != null ? (" ERR: " + line.error) : ""));
            return;
        }
        say(p, "usage: facility <list|probe|add|remove|toggle|reseed|harvest> ... (add mob <EntityList名>，如 cow/Zombie)");
    }

    /** 聊天 + 日志双写：dev 实测靠服务端日志读回结果 */
    private static void say(net.minecraft.command.ICommandSender p, String msg) {
        p.addChatMessage(new ChatComponentText(msg));
        cpw.mods.fml.common.FMLLog.info("[wheelchair] facility: %s", msg);
    }

    private static ItemStack facilitySubject(net.minecraft.world.World world, String uid) {
        return StorageData.get(world).protoStack(uid);
    }

    private static wheelchair.value.FacilityLine facilityLineAt(
            wheelchair.value.FacilityHub hub, net.minecraft.command.ICommandSender p, String[] args) {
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

    /** /wheelchair mark <x> <y> <z> [s] — dev aid: fire the staff's mark gesture
     *  through the REAL server path (same staffClick the item calls). 's' = sneak. */
    private void mark(EntityPlayerMP p, String[] args) {
        if (args.length < 4) {
            p.addChatMessage(new ChatComponentText("usage: mark <x> <y> <z> [s]"));
            return;
        }
        int x = parseCoord(p.posX, args[1]), y = parseCoord(p.posY, args[2]), z = parseCoord(p.posZ, args[3]);
        wheelchair.value.EnergyMarkHub hub = wheelchair.value.EnergyMarkHub.get();
        if (hub == null) return;
        int r;
        if (args.length >= 5 && args[4].equalsIgnoreCase("x")) {
            r = hub.unmark(p.worldObj.provider.dimensionId, x, y, z) ? 2 : 0; // dev: force unmark
        } else {
            r = hub.staffClick(p.worldObj, x, y, z); // real staff gesture path
        }
        wheelchair.network.EnergyNet.broadcast(hub, p.worldObj);
        p.addChatMessage(new ChatComponentText("mark -> " + r + " (0 not-machine 1 marked 3 toggled 4 unmarked)"));
    }

    /** /wheelchair debugfill [count] — dev aid: fill the storage with vanilla items in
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
        wheelchair.network.StorageNet.broadcastFull(p, st);
        p.addChatMessage(new ChatComponentText("debugfill: " + added + " items (pool " + pool.size() + ")"));
    }

    /** /wheelchair decontest — diagnostics: dump the decon recipes for the held item */
    private void decontest(EntityPlayerMP p) {
        ItemStack probe = p.inventory.getCurrentItem();
        if (probe == null) {
            p.addChatMessage(new ChatComponentText("hold an item first"));
            return;
        }
        java.util.List<wheelchair.recipe.RecipeIndex.DeconRecipe> rs =
                wheelchair.recipe.RecipeIndex.getRecipes(probe);
        String head = "[wheelchair] decontest " + probe.getItem() + " recipes=" + rs.size()
                + " total=" + wheelchair.recipe.RecipeIndex.map.size();
        p.addChatMessage(new ChatComponentText(head));
        cpw.mods.fml.common.FMLLog.info(head, new Object[0]);
        for (int i = 0; i < rs.size(); i++) {
            wheelchair.recipe.RecipeIndex.DeconRecipe r = rs.get(i);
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
                e.put("price", PriceRegistry.getUnitPrice(it));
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
            cpw.mods.fml.common.FMLLog.info("[wheelchair] BOT %s", new Object[]{s2.toString()});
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
