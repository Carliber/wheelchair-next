package carliber.server;

import com.mojang.authlib.GameProfile;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import carliber.value.StorageData;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Headless server smoke (dev only): {@code gradlew runServerSmoke} starts a
 * dedicated server with -Dcarliber.smoke=true; 20 ticks in, a FakePlayer drives
 * the /carliber backend and every assertion is logged as a
 * [carliber-smoke] line, then the server shuts itself down.
 *
 * FakePlayer facts (javap, forgeBin 1.7.10): canCommandSenderUseCommand is
 * always false -> we call processCommand directly (permission layer not under
 * test); addChatComponentMessage is a no-op BUT addChatMessage (EntityPlayerMP)
 * still sends a packet through playerNetServerHandler, which is null -> we hang
 * a sendPacket-less NetHandlerPlayServer on it; updateHeldItem() is skipped via
 * isChangingQuantityOnly=true.
 *
 * Counts are asserted as DELTAS against the pre-existing world ledger so the
 * test world never needs wiping between runs.
 */
public final class ServerSmoke {

    private static final int DELAY_TICKS = 20;
    private static final UUID ID = UUID.nameUUIDFromBytes("[CarliberSmoke]".getBytes(Charset.forName("UTF-8")));

    private int ticks;
    private int pass;
    private int fail;

    private ServerSmoke() {}

    public static void install() {
        if (!Boolean.getBoolean("carliber.smoke")) return;
        FMLCommonHandler.instance().bus().register(new ServerSmoke());
        cpw.mods.fml.common.FMLLog.info("[carliber-smoke] armed", new Object[0]);
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        if (++ticks < DELAY_TICKS) return;
        FMLCommonHandler.instance().bus().unregister(this);
        try {
            run();
        } catch (Throwable t) {
            check("no crash", false);
            cpw.mods.fml.common.FMLLog.log(org.apache.logging.log4j.Level.ERROR, t,
                    "[carliber-smoke] crashed", new Object[0]);
        }
        cpw.mods.fml.common.FMLLog.info("[carliber-smoke] PASS %d FAIL %d",
                new Object[]{Integer.valueOf(pass), Integer.valueOf(fail)});
        MinecraftServer.getServer().initiateShutdown();
    }

    private void run() {
        WorldServer w = MinecraftServer.getServer().worldServerForDimension(0);
        FakePlayer p = FakePlayerFactory.get(w, new GameProfile(ID, "[CarliberSmoke]"));
        p.isChangingQuantityOnly = true;
        // commands answer via addChatMessage -> playerNetServerHandler.sendPacket; a bare
        // NetworkManager (no channel) is enough, we only need sendPacket to be a no-op
        p.playerNetServerHandler = new net.minecraft.network.NetHandlerPlayServer(
                MinecraftServer.getServer(), new net.minecraft.network.NetworkManager(false), p) {
            @Override
            public void sendPacket(net.minecraft.network.Packet pkt) {}
        };
        carliber.CommandCarliber cmd = new carliber.CommandCarliber();
        StorageData st = StorageData.get(w);

        // 配方条数全量统计（早于下面注册的测试边，日志 `[carliber] recipe stat(s)` 行；不改断言）
        cmd.processCommand(p, new String[]{"station", "stats"});

        // [1] store: hold 64 stone -> /carliber store
        String stone = StorageData.uidOf(new ItemStack(Blocks.stone, 1));
        long s0 = st.count(stone);
        p.inventory.setInventorySlotContents(0, new ItemStack(Blocks.stone, 64));
        p.inventory.currentItem = 0;
        cmd.processCommand(p, new String[]{"store"});
        check("store 64 stone", st.count(stone) == s0 + 64 && p.inventory.getCurrentItem() == null);

        // [2] take: /carliber take <stone> 16
        cmd.processCommand(p, new String[]{"take", stone, "16"});
        check("take 16 stone", st.count(stone) == s0 + 48 && countInInventory(p, Item.getItemFromBlock(Blocks.stone)) == 16);

        // [3] dismantle: 1 crafting_table -> 4 planks (vanilla shaped recipe, source 0)
        ItemStack table = new ItemStack(Blocks.crafting_table, 1);
        String uidTable = StorageData.uidOf(table);
        String uidPlanks = StorageData.uidOf(
                carliber.recipe.ReverseRecipeIndex.reverse(table).get(0).inputs.get(0));
        long t0 = st.count(uidTable);
        long q0 = st.count(uidPlanks);
        p.inventory.setInventorySlotContents(0, table);
        cmd.processCommand(p, new String[]{"store"});
        check("store crafting_table", st.count(uidTable) == t0 + 1);
        cmd.processCommand(p, new String[]{"dismantle", uidTable, "1"});
        check("dismantle 1 table -> 4 planks",
                st.count(uidTable) == t0 && st.count(uidPlanks) == q0 + 4);

        // [4] craft: 1 crafting_table <- 4 planks via /carliber craft <uid> 1 (source 0 = vanilla 工作台).
        //     Taking apart then putting back together must land on the pre-[3] ledger (design §2.3 loop).
        //     Top up to 9 planks first: [4]+[5] consume 4+5, and a fresh world starts with only 4
        //     ([3]'s output) — without this the boat assert depended on leftovers from earlier runs.
        if (st.count(uidPlanks) < 9) st.deposit(new ItemStack(Blocks.planks, (int) (9 - st.count(uidPlanks))));
        long t4 = st.count(uidTable);
        long q4 = st.count(uidPlanks);
        cmd.processCommand(p, new String[]{"craft", uidTable, "1"});
        check("craft 1 table <- 4 planks (back to dismantle start)",
                st.count(uidTable) == t4 + 1 && st.count(uidPlanks) == q4 - 4);

        // [5] boat = 5x planks@32767 (vanilla CraftingManager.addRecipe Block branch): the wildcard is resolved
        //     against the ledger by item key (dedicated server getSubItems is unreliable - only ever yields @0);
        //     the input's item class + wildcard count are logged as evidence
        ItemStack boat = new ItemStack(net.minecraft.init.Items.boat, 1);
        String uidBoat = StorageData.uidOf(boat);
        long b5 = st.count(uidBoat);
        cmd.processCommand(p, new String[]{"craft", uidBoat, "1"});
        java.util.List<carliber.recipe.Recipe> boatRs = carliber.recipe.ReverseRecipeIndex.reverseRecipes(boat);
        carliber.recipe.Recipe.Ing boatIn = boatRs.isEmpty() ? null : boatRs.get(0).inputs.get(0);
        int boatWild = boatIn == null ? -1 : boatIn.wildcards.size();
        check("craft 1 boat <- 5 planks (wildcards=" + boatWild + ", item="
                        + (boatIn == null ? "?" : boatIn.repr.getItem().getClass().getSimpleName()) + ")",
                boatWild >= 1 && st.count(uidBoat) == b5 + 1 && st.count(uidPlanks) == q4 - 9);
        st.withdraw(uidBoat, 1); // restore the ledger for the next run
        st.deposit(new ItemStack(Blocks.planks, 5));

        // [6] short: no planks at all -> list mode is read-only; execute reports missing; ledger untouched
        long q6 = st.withdraw(uidPlanks, Long.MAX_VALUE);
        long t6 = st.count(uidTable);
        cmd.processCommand(p, new String[]{"craft", uidTable});
        boolean listReadOnly = st.count(uidTable) == t6 && st.count(uidPlanks) == 0;
        String miss = carliber.recipe.ReverseRecipeIndex.reverseRecipes(table).get(0).craft(st, 1);
        check("craft short: list read-only + missing + ledger untouched",
                listReadOnly && miss != null && miss.startsWith("missing")
                        && st.count(uidTable) == t6 && st.count(uidPlanks) == 0);
        while (q6 > 0) { // put the planks back
            int chunk = (int) Math.min(q6, Integer.MAX_VALUE);
            st.deposit(new ItemStack(Blocks.planks, chunk));
            q6 -= chunk;
        }

        // [7] recursive (P3a, design §4.3): planks drained; with the literal "recursive" argument the table craft
        //     first makes planks from a log (planks source 0 = 1 log -> 4 planks), then the table:
        //     log -1, planks back to 0, table +1. [6] without the literal is the cfg-default-off counterpart.
        String uidLog = StorageData.uidOf(new ItemStack(Blocks.log, 1));
        String e7 = st.deposit(new ItemStack(Blocks.log, 1));
        long l7 = st.count(uidLog);
        long q7 = st.withdraw(uidPlanks, Long.MAX_VALUE);
        long t7 = st.count(uidTable);
        cmd.processCommand(p, new String[]{"craft", uidTable, "1", "0", "recursive"});
        check("craft recursive: 1 log -> 4 planks -> 1 table" + (e7 == null ? "" : " (log deposit: " + e7 + ")"),
                e7 == null && st.count(uidLog) == l7 - 1 && st.count(uidTable) == t7 + 1 && st.count(uidPlanks) == 0);
        while (q7 > 0) { // put the planks back
            int chunk = (int) Math.min(q7, Integer.MAX_VALUE);
            st.deposit(new ItemStack(Blocks.planks, chunk));
            q7 -= chunk;
        }

        // [8] custom edge (P3b, design §4.2): a runtime-registered handwritten edge is craft-only —
        //     "测试台 | minecraft:cobblestone*3 | minecraft:gravel*2": 3 cobble -> 2 gravel via /carliber craft <uid> 1 <source>,
        //     never listed by dismantle (reverse); an edge short on its res input reports missing with the ledger untouched
        carliber.recipe.CustomEdges.register("测试台 | minecraft:cobblestone*3 | minecraft:gravel*2");
        carliber.recipe.CustomEdges.register("测试资源台 | minecraft:gravel*1, res:xp*7 | minecraft:flint*1");
        ItemStack gravel = new ItemStack(Blocks.gravel, 1);
        String uidCobble = StorageData.uidOf(new ItemStack(Blocks.cobblestone, 1));
        String uidGravel = StorageData.uidOf(gravel);
        String uidFlint = StorageData.uidOf(new ItemStack(Items.flint, 1));
        st.deposit(new ItemStack(Blocks.cobblestone, 3));
        long c8 = st.count(uidCobble);
        long g8 = st.count(uidGravel);
        long f8 = st.count(uidFlint);
        List<carliber.recipe.Recipe> gr = carliber.recipe.ReverseRecipeIndex.reverseRecipes(gravel);
        List<carliber.recipe.Recipe> fr = carliber.recipe.ReverseRecipeIndex.reverseRecipes(new ItemStack(Items.flint, 1));
        int gi = -1;
        int resIdx = -1;
        for (int i = 0; i < gr.size(); i++) {
            if (gr.get(i).system.equals("测试台")) gi = i;
        }
        for (int i = 0; i < fr.size(); i++) {
            if (fr.get(i).system.equals("测试资源台")) resIdx = i;
        }
        cmd.processCommand(p, new String[]{"craft", uidGravel, "1", String.valueOf(gi)});
        boolean listed8 = false;
        for (carliber.recipe.ReverseRecipeIndex.Source s : carliber.recipe.ReverseRecipeIndex.reverse(gravel)) {
            if (s.source.equals("测试台")) listed8 = true;
        }
        check("custom edge: 3 cobble -> 2 gravel, craft-only (source " + gi + ")",
                gi >= 0 && st.count(uidCobble) == c8 - 3 && st.count(uidGravel) == g8 + 2 && !listed8);
        long x8 = st.takeRes("xp", Long.MAX_VALUE);
        String m8 = resIdx < 0 ? "no edge" : fr.get(resIdx).craft(st, 1);
        check("custom edge res gap: missing + ledger untouched (" + m8 + ")",
                m8.startsWith("missing") && m8.contains("xp") && st.count(uidGravel) == g8 + 2 && st.count(uidFlint) == f8);
        st.addRes("xp", x8);
        st.withdraw(uidGravel, 2);

        // [9] anvil repair edge (P3b): 2x diamond_pickaxe@100 + 17 xp -> 1x diamond_pickaxe@0; a pristine decoy in the ledger
        //     is never taken (wildcard excludes the product itself); not dismantlable. 17 = 17 xp/level x max(1, 1561/834) levels
        ItemStack pickNew = new ItemStack(Items.diamond_pickaxe, 1, 0);
        String uidWorn = StorageData.uidOf(new ItemStack(Items.diamond_pickaxe, 1, 100));
        String uidNew = StorageData.uidOf(pickNew);
        st.deposit(new ItemStack(Items.diamond_pickaxe, 1, 100));
        st.deposit(new ItemStack(Items.diamond_pickaxe, 1, 100));
        st.deposit(new ItemStack(Items.diamond_pickaxe, 1, 0));
        long w9 = st.count(uidWorn);
        long n9 = st.count(uidNew);
        if (st.countRes("xp") < 17) st.addRes("xp", 17 - st.countRes("xp"));
        long x9 = st.countRes("xp");
        List<carliber.recipe.Recipe> pr = carliber.recipe.ReverseRecipeIndex.reverseRecipes(pickNew);
        int pi = -1;
        for (int i = 0; i < pr.size(); i++) if (pr.get(i).system.equals("铁砧修复")) pi = i;
        cmd.processCommand(p, new String[]{"craft", uidNew, "1", String.valueOf(pi)});
        boolean listed9 = false;
        for (carliber.recipe.ReverseRecipeIndex.Source s : carliber.recipe.ReverseRecipeIndex.reverse(pickNew)) {
            if (s.source.equals("铁砧修复")) listed9 = true;
        }
        check("anvil repair: 2 worn pickaxes + 17 xp -> 1 pristine, decoy untouched, craft-only (source " + pi + ")",
                pi >= 0 && st.count(uidWorn) == w9 - 2 && st.count(uidNew) == n9 + 1
                        && st.countRes("xp") == x9 - 17 && !listed9);
        st.withdraw(uidNew, 1); // keep the pristine decoy at its pre-[9] count for the next run
        st.addRes("xp", 17);

        // [10] vanilla brewing (P3b): BFS from the water bottle (potionitem@0) through Item.isPotionIngredient /
        //      PotionHelper.applyIngredient — potionitem@16 has a "酿造台" source, and the first edge out of potion@0 round-trips:
        //      potion@0 -1, material -1, output +1
        boolean brew16 = false;
        for (carliber.recipe.Recipe r : carliber.recipe.ReverseRecipeIndex.reverseRecipes(new ItemStack(Items.potionitem, 1, 16))) {
            if (r.system.equals("酿造台")) brew16 = true;
        }
        carliber.recipe.Recipe e10 = null;
        for (carliber.recipe.Recipe r : carliber.recipe.ReverseRecipeIndex.brewingEdges()) {
            if (r.inputs.get(0).repr.getItemDamage() == 0) { e10 = r; break; }
        }
        String d10 = "no edge out of potion@0";
        boolean ok10 = false;
        if (e10 != null) {
            String u0 = StorageData.uidOf(e10.inputs.get(0).repr);
            String u1 = StorageData.uidOf(e10.inputs.get(1).repr);
            String u2 = StorageData.uidOf(e10.output);
            st.deposit(e10.inputs.get(0).repr.copy());
            st.deposit(e10.inputs.get(1).repr.copy());
            long a = st.count(u0);
            long b = st.count(u1);
            long c = st.count(u2);
            String r10 = e10.craft(st, 1);
            ok10 = r10.startsWith("crafted") && st.count(u0) == a - 1 && st.count(u1) == b - 1 && st.count(u2) == c + 1;
            d10 = u0 + " + " + u1 + " -> " + u2 + ": " + r10;
        }
        check("vanilla brewing: potion@16 has a source; " + d10, brew16 && ok10);

        // [11] schematic reader (P3c, design §9.2): a hand-built 3x3x3 stonebrick .schematic (Schematica Alpha NBT, gzipped)
        //      written to schematics/ reads back as a 27-count bill with nothing skipped
        String err11 = null;
        carliber.schematic.SchematicReader.Bill b11 = null;
        try {
            carliber.schematic.SchematicReader.write("smoke3",
                    carliber.schematic.SchematicReader.sample("minecraft:stonebrick", 3, 3, 3));
            b11 = carliber.schematic.SchematicReader.resolve(carliber.schematic.SchematicReader.read("smoke3"));
        } catch (Exception e) { err11 = String.valueOf(e); }
        Item sbItem = Item.getItemFromBlock(Blocks.stonebrick);
        String uidSB = StorageData.uidOf(new ItemStack(Blocks.stonebrick, 1));
        check("schematic read: 3x3x3 stonebrick -> need 27" + (err11 == null ? "" : " (" + err11 + ")"),
                err11 == null && b11 != null && b11.need.size() == 1 && b11.need.get(uidSB).longValue() == 27L
                        && b11.skipped.isEmpty());

        // [12] schematic stock: storage trimmed to 10 stonebrick -> plain stock hands those 10 (17 short, ledger 0);
        //      repeating with "recursive" crafts the remaining 17 (5 runs x 4 stone -> 4 stonebrick, vanilla 工作台) and
        //      hands them: inventory +27 in total, ledger 3 (the 20 - 17 remainder); ledger restored afterwards
        long q12 = st.withdraw(uidSB, Long.MAX_VALUE);
        st.deposit(new ItemStack(Blocks.stonebrick, 10));
        int inv12 = countInInventory(p, sbItem);
        cmd.processCommand(p, new String[]{"schematic", "stock", "smoke3"});
        boolean stepA = countInInventory(p, sbItem) - inv12 == 10 && st.count(uidSB) == 0;
        cmd.processCommand(p, new String[]{"schematic", "stock", "smoke3", "recursive"});
        check("schematic stock: 10 handed, recursive crafts the 17 short -> inventory 27, ledger 3",
                stepA && countInInventory(p, sbItem) - inv12 == 27 && st.count(uidSB) == 3);
        st.withdraw(uidSB, 3);
        while (q12 > 0) { // put the stone bricks back
            int chunk = (int) Math.min(q12, Integer.MAX_VALUE);
            st.deposit(new ItemStack(Blocks.stonebrick, chunk));
            q12 -= chunk;
        }

        // [13] resource output (P5): a runtime edge "测试熔炉 | minecraft:cobblestone*1 | res:fluid:water*250" is found by
        //     /carliber craft fluid:water 2 <source> and lands in the resource ledger; never listed by dismantle
        carliber.recipe.CustomEdges.register("测试熔炉 | minecraft:cobblestone*1 | res:fluid:water*250");
        st.deposit(new ItemStack(Blocks.cobblestone, 3));
        long w13 = st.countRes("fluid:water");
        long c13 = st.count(uidCobble);
        List<carliber.recipe.Recipe> wr = carliber.recipe.ReverseRecipeIndex.reverseRecipesRes("fluid:water");
        int wi = -1;
        for (int i = 0; i < wr.size(); i++) if (wr.get(i).system.equals("测试熔炉")) wi = i;
        String diag13 = wr.isEmpty() ? "no source" : StorageData.uidOf(wr.get(0).inputs.get(0).repr) + "/" + wr.get(0).inputs.get(0).repr.getUnlocalizedName();
        cmd.processCommand(p, new String[]{"craft", "fluid:water", "2", String.valueOf(wi)});
        boolean listed13 = false;
        for (carliber.recipe.ReverseRecipeIndex.Source s : carliber.recipe.ReverseRecipeIndex.reverse(new ItemStack(Blocks.cobblestone, 1))) {
            if (s.source.equals("测试熔炉")) listed13 = true;
        }
        check("resource output: craft fluid:water x2 -> ledger +500, cobble -2, craft-only (source " + wi + ", in=" + diag13 + ")",
                wi == 0 && st.countRes("fluid:water") == w13 + 500 && st.count(uidCobble) == c13 - 2 && !listed13);

        // [14] recursive through a resource input (P5): "测试水桶台 | res:fluid:water*250 | minecraft:paper*1" with the water
        //      drained — "craft <paper> 1 <source> recursive" first makes 250 water from 1 cobble ([13] edge), then the paper
        ItemStack paper = new ItemStack(Items.paper, 1);
        carliber.recipe.CustomEdges.register("测试水桶台 | res:fluid:water*250 | minecraft:paper*1");
        long w14 = st.takeRes("fluid:water", Long.MAX_VALUE);
        long c14 = st.count(uidCobble);
        long p14 = st.count(StorageData.uidOf(paper));
        List<carliber.recipe.Recipe> pr14 = carliber.recipe.ReverseRecipeIndex.reverseRecipes(paper);
        int pi14 = -1;
        for (int i = 0; i < pr14.size(); i++) if (pr14.get(i).system.equals("测试水桶台")) pi14 = i;
        cmd.processCommand(p, new String[]{"craft", StorageData.uidOf(paper), "1", String.valueOf(pi14), "recursive"});
        check("recursive resource input: 1 cobble -> 250 water -> 1 paper (source " + pi14 + ")",
                pi14 >= 0 && st.count(StorageData.uidOf(paper)) == p14 + 1 && st.countRes("fluid:water") == 0
                        && st.count(uidCobble) == c14 - 1);
        st.addRes("fluid:water", w14);
        st.withdraw(StorageData.uidOf(paper), 1);
        st.deposit(new ItemStack(Blocks.cobblestone, 3)); // what [13]+[14] consumed

        // [15] perf baseline (T517 step 1 — measurement only, logged not asserted): the yardstick for
        //      the P1 optimisations in doc/optimization-backlog.md. accel = one r=16 covered-box scan
        //      (33^3 block visits). The energy half measured the battery TE; that block was removed
        //      2026-12-30, so only the accel scan number remains.
        int cx = (int) Math.floor(p.posX), cy = (int) p.posY, cz = (int) Math.floor(p.posZ);
        carliber.value.AccelHub.Mark am = new carliber.value.AccelHub.Mark(0, cx + 40, cy, cz + 40, 16, 4, -1L);
        java.util.List<int[]> rsink = new java.util.ArrayList<int[]>();
        for (int i = 0; i < 3; i++) carliber.value.AccelHub.scan(w, am, rsink); // warm chunks + JIT
        long a0 = System.nanoTime();
        int AREPS = 20;
        for (int i = 0; i < AREPS; i++) carliber.value.AccelHub.scan(w, am, rsink);
        double scanMs = (System.nanoTime() - a0) / 1e6 / AREPS;
        cpw.mods.fml.common.FMLLog.info("[carliber-smoke] perf: accel scan r=16 (%d blocks) %.3f ms/scan",
                new Object[]{Integer.valueOf(33 * 33 * 33), Double.valueOf(scanMs)});

        // P1 accel slicing: one r=16 mark through the REAL tick path — a full scan is
        // 35937 block visits, sliced at 2048/tick, so the per-tick cost stays bounded.
        int ax = cx + 40, az = cz + 40;
        w.setBlockToAir(ax, cy, az); // a leftover stone would make setBlock return false (same block+meta)
        boolean placed2 = w.setBlock(ax, cy, az, net.minecraft.init.Blocks.stone);
        carliber.value.AccelHub ah = carliber.value.AccelHub.get();
        if (placed2 && ah != null) {
            ah.marks.add(am);
            for (int i = 0; i < 20; i++) ah.tick(); // scan #1 (JIT warm, completes in 18t)
            am.teCache = null;
            for (int i = 0; i < 20; i++) ah.tick(); // scan #2 (OSR warm)
            am.teCache = null;                      // scan #3 = the measured one
            double worst = 0;
            int doneAt = -1;
            long totalNs = 0;
            for (int i = 0; i < 40; i++) {
                long pt = System.nanoTime();
                ah.tick();
                long d = System.nanoTime() - pt;
                totalNs += d;
                double us = d / 1000.0;
                if (us > worst) worst = us;
                if (doneAt < 0 && am.teCache != null) doneAt = i + 1;
            }
            ah.marks.remove(am);
            cpw.mods.fml.common.FMLLog.info("[carliber-smoke] perf: accel sliced rescan avg %.1f us/tick over 40 (worst %.1f), first scan done in %d ticks (2048 blocks/tick over 35937 = 18t)",
                    new Object[]{Double.valueOf(totalNs / 1000.0 / 40), Double.valueOf(worst),
                            Integer.valueOf(doneAt)});

            // [15b] T553 MSPT budget (real tick() path): budgetMs=0 → no extra work (scan does
            //       not advance, lastThrottled set); restored → the scan completes again.
            carliber.value.AccelHub.Mark am2 = new carliber.value.AccelHub.Mark(0, ax, cy, az, 4, 4, -1L);
            ah.marks.add(am2);
            carliber.value.AccelHub.setBudgetMs(0);
            ah.tick();
            boolean paused = am2.teCache == null && ah.lastExtraTicks == 0 && ah.lastThrottled;
            carliber.value.AccelHub.setBudgetMs(8);
            for (int i = 0; i < 20; i++) ah.tick();
            boolean resumed = am2.teCache != null;
            ah.marks.remove(am2);
            check("accel budget: budgetMs=0 pauses extra work (paused=" + paused
                    + "), restored resumes the scan (resumed=" + resumed + ")", paused && resumed);
        }
        if (placed2) w.setBlockToAir(ax, cy, az);

        // [16] station V1 (T502): 站视图正向枚举 + 解锁扣料（控制器方块 ×1）+ station 命令分发
        carliber.station.StationHub shub = carliber.station.StationHub.get();
        int wbn = carliber.station.StationIndex.recipesFor("工作台").size();
        int mmmDark = carliber.station.StationIndex.recipesFor("MMM 暗能律令").size();
        int allEdges = carliber.recipe.ReverseRecipeIndex.allRecipes().size(); // V2 正向枚举（product=null 全匹配）
        int stations = carliber.station.Station.ALL.size();                    // 静态登记站（动态站按 system 名现用现建）
        String fuelUid = StorageData.uidOf(new ItemStack(Blocks.furnace, 1));
        if (st.count(fuelUid) < 1) st.deposit(new ItemStack(Blocks.furnace, 1));
        long before16 = st.count(fuelUid);
        cmd.processCommand(p, new String[]{"station", "list"});
        String unlockMsg = shub == null ? "no hub" : shub.unlock(st, carliber.station.Station.of("furnace"));
        long after16 = st.count(fuelUid);
        // 首次解锁扣 1；重跑（已解锁）零变动 —— 不依赖新世界，也不怕世界残留
        long expectCost = unlockMsg.startsWith("unlocked: ") ? 1L : 0L;
        check("station: " + stations + " registered, workbench " + wbn + " recipe(s), all edges " + allEdges
                        + ", MMM dark " + (mmmDark == 0 ? "0 (mod absent)" : String.valueOf(mmmDark))
                        + "; unlock furnace cost " + expectCost + " (" + unlockMsg + ")",
                wbn > 0 && allEdges >= wbn && stations >= 18
                        && shub != null && shub.isUnlocked("熔炉") && after16 == before16 - expectCost);

        // [17] 无 mod 依赖：mod 缺席的站既不能解锁也不报错（用户口径 2026-12-30）
        boolean lockedBefore = shub != null && shub.isUnlocked("MMM 暗能律令");
        cmd.processCommand(p, new String[]{"station", "unlock", "mmm_darkitem"});
        boolean lockedAfter = shub != null && shub.isUnlocked("MMM 暗能律令");
        if (mmmDark == 0) {
            check("station: mod-absent station is not unlockable and stays silent (before=" + lockedBefore
                    + " after=" + lockedAfter + ")", lockedBefore == lockedAfter);
        } else {
            // mod 在场时这条断言不适用(站可用且可解锁);真整合包环境走这里
            check("station: mod-absent probe skipped (Magic Metal present, dark=" + mmmDark + " recipe(s))", true);
        }

        // [18] fishing facility — vanilla rod must really settle (Forge FishingHooks, no mod needed);
        //      a MMM rod must refuse loudly while Magic Metal is absent (no silent empty line)
        carliber.value.FacilityLine.Template ft = new carliber.value.FacilityLine.Template();
        carliber.value.FacilityLine fline = new carliber.value.FacilityLine();
        String ferr = carliber.facility.FacilitySampler.resolveFishRod(new ItemStack(net.minecraft.init.Items.fishing_rod), null, ft);
        fline.type = "fish";
        fline.subject = "minecraft:fishing_rod@0";
        fline.form = carliber.value.FacilityLine.FORM_FISH;
        fline.tpl = ft;
        java.util.List<ItemStack> fishOut = new java.util.ArrayList<ItemStack>();
        for (int i = 0; i < 20; i++) carliber.facility.FacilitySampler.settle(fline, fishOut);
        check("facility fish: vanilla rod settles " + fishOut.size() + "/20 casts"
                        + (fishOut.isEmpty() ? "" : " (e.g. " + fishOut.get(0).getUnlocalizedName() + ")") + " err=" + ferr,
                ferr == null && !fishOut.isEmpty());
        // 非鱼竿必须拒（拿石头当竿）
        carliber.value.FacilityLine.Template nt = new carliber.value.FacilityLine.Template();
        String nerr = carliber.facility.FacilitySampler.resolveFishRod(new ItemStack(net.minecraft.init.Items.stick), null, nt);
        check("facility fish: non-rod rejected (" + nerr + ")", nerr != null);
        // 鱼池：mod 缺席时鱼饵不可识别 → 拒建行（不静默）
        carliber.value.FacilityLine.Template pt = new carliber.value.FacilityLine.Template();
        String perr = carliber.facility.FacilitySampler.resolveFishPool(new ItemStack(net.minecraft.init.Items.stick), pt);
        check("facility fishpool: non-bait rejected without Magic Metal (" + perr + ")", perr != null);

        // [19] mob capture / release (生物仓库): 手杖普通态右键生物走 captureEntity，
        //      facility release 走 releaseMob。断言语义 = S 与 captives 同步增减、
        //      快照保真（羊色/血量/id）且瞬态键已剥、回放实体落世界。
        //      已存量用相对量（smoke 世界跨运行保留），不假设 S==0 起点。
        carliber.value.FacilityHub hub19 = carliber.value.FacilityHub.get();
        carliber.value.FacilityLine old19 = null;
        int s19 = 0, c19 = 0;
        if (hub19 != null) for (int i = 0; i < hub19.lines.size(); i++) {
            carliber.value.FacilityLine l = hub19.lines.get(i);
            if ("mob".equals(l.type) && "Sheep".equals(l.subject)) { old19 = l; s19 = l.S; c19 = l.captives.size(); }
        }
        net.minecraft.entity.passive.EntitySheep sh1 = new net.minecraft.entity.passive.EntitySheep(w);
        sh1.setFleeceColor(14);
        sh1.setHealth(6.0F);
        carliber.value.FacilityLine[] row19 = new carliber.value.FacilityLine[1];
        String e19a = carliber.facility.FacilitySampler.captureEntity(w, sh1, row19);
        net.minecraft.nbt.NBTTagCompound snap19 = null;
        if (row19[0] != null && !row19[0].captives.isEmpty())
            snap19 = (net.minecraft.nbt.NBTTagCompound) row19[0].captives.get(row19[0].captives.size() - 1);
        boolean snapOk19 = snap19 != null && "Sheep".equals(snap19.getString("id"))
                && snap19.hasKey("Color") && snap19.hasKey("Health")
                && !snap19.hasKey("Pos") && !snap19.hasKey("Motion") && !snap19.hasKey("FallDistance");
        check("mob capture: sheep -> S " + s19 + "->" + (row19[0] == null ? "?" : String.valueOf(row19[0].S))
                        + ", captives " + c19 + "->" + (row19[0] == null ? "?" : String.valueOf(row19[0].captives.size()))
                        + ", snapshot id/Color/Health/transient-stripped=" + snapOk19 + " err=" + e19a,
                e19a == null && row19[0] != null && row19[0].S == s19 + 1 && row19[0].captives.size() == c19 + 1 && snapOk19);
        // 第二只同注册名 → 合并到同一行（不新建行）
        net.minecraft.entity.passive.EntitySheep sh2 = new net.minecraft.entity.passive.EntitySheep(w);
        sh2.setFleeceColor(0);
        String e19b = carliber.facility.FacilitySampler.captureEntity(w, sh2, row19);
        check("mob capture: 2nd sheep merges same row (S=" + (row19[0] == null ? "?" : String.valueOf(row19[0].S)) + ")",
                e19b == null && row19[0] != null && row19[0].S == s19 + 2 && row19[0].captives.size() == c19 + 2
                        && (old19 == null || row19[0] == old19));
        // 释放 1 只 → 实体落世界且羊色保真；再放 1 只 → S 回到起点（无原行则空行删除）
        java.util.HashSet<Object> before19 = new java.util.HashSet<Object>(w.loadedEntityList);
        String r19a = carliber.facility.FacilitySampler.releaseMob(w, (net.minecraft.entity.player.EntityPlayer) p, row19[0], 1);
        Object spawned19 = null;
        for (int i = 0; i < w.loadedEntityList.size(); i++) {
            Object o = w.loadedEntityList.get(i);
            if (!before19.contains(o)) { spawned19 = o; break; }
        }
        boolean spOk19 = spawned19 instanceof net.minecraft.entity.passive.EntitySheep
                && ((net.minecraft.entity.passive.EntitySheep) spawned19).getFleeceColor() == 0;
        if (spawned19 instanceof net.minecraft.entity.Entity) ((net.minecraft.entity.Entity) spawned19).setDead();
        check("mob release: 1 sheep spawned (color kept=" + spOk19 + "), S -> " + (row19[0] == null ? "?" : String.valueOf(row19[0].S)) + " err=" + r19a,
                r19a == null && spOk19 && row19[0] != null && row19[0].S == s19 + 1 && row19[0].captives.size() == c19 + 1);
        before19.clear();
        for (int i = 0; i < w.loadedEntityList.size(); i++) before19.add(w.loadedEntityList.get(i));
        String r19b = carliber.facility.FacilitySampler.releaseMob(w, (net.minecraft.entity.player.EntityPlayer) p, row19[0], 1);
        Object spawned19b = null;
        for (int i = 0; i < w.loadedEntityList.size(); i++) {
            Object o = w.loadedEntityList.get(i);
            if (!before19.contains(o)) { spawned19b = o; break; }
        }
        if (spawned19b instanceof net.minecraft.entity.Entity) ((net.minecraft.entity.Entity) spawned19b).setDead();
        boolean rowGone19 = old19 == null && hub19 != null && row19[0] != null && !hub19.lines.contains(row19[0]);
        check("mob capture: hub ready", hub19 != null);
        check("mob release all: back to baseline (S " + s19 + ", captives " + c19 + ") empty-row-removed=" + rowGone19 + " err=" + r19b,
                r19b == null && row19[0] != null && row19[0].S == s19 && row19[0].captives.size() == c19
                        && (old19 != null || rowGone19));

        // [20] exp lock: 多出自动存入 xp 资源 / 等级不足自动取回 / 存储不足补到最大
        {
            StorageData st20 = StorageData.get(w);
            long xp20 = st20.countRes("xp");
            int lockLv = 30;
            long target20 = carliber.value.XpMath.xpForLevel(lockLv);
            p.experienceLevel = 50;
            p.experience = 0.0F;
            long cur20 = carliber.value.XpMath.totalXpOf(p);
            long moved20 = carliber.value.XpMath.lockToLevel(p, st20, lockLv);
            long expectDelta20 = cur20 - target20;
            boolean okA20 = p.experienceLevel == lockLv && Math.abs(p.experience) < 1e-4F
                    && moved20 == expectDelta20 && st20.countRes("xp") == xp20 + expectDelta20;
            p.experienceLevel = 0;
            p.experience = 0.0F;
            long movedB20 = carliber.value.XpMath.lockToLevel(p, st20, lockLv);
            boolean okB20 = p.experienceLevel == lockLv && Math.abs(p.experience) < 1e-4F
                    && movedB20 == -target20 && st20.countRes("xp") == xp20 + expectDelta20 - target20;
            p.experienceLevel = 0;
            p.experience = 0.0F;
            long cur20c = st20.countRes("xp");
            if (cur20c > 0) st20.takeRes("xp", cur20c);
            st20.addRes("xp", target20 / 2);
            long movedC20 = carliber.value.XpMath.lockToLevel(p, st20, lockLv);
            long got20 = carliber.value.XpMath.totalXpOf(p);
            boolean okC20 = movedC20 == -(target20 / 2) && st20.countRes("xp") == 0
                    && Math.abs(got20 - target20 / 2) <= 1;
            p.experienceLevel = 0;
            p.experience = 0.0F;
            long cur20d = st20.countRes("xp");
            if (cur20d > 0) st20.takeRes("xp", cur20d);
            if (xp20 > 0) st20.addRes("xp", xp20);
            check("exp lock: 50→30 存入 " + expectDelta20 + " / 补到 30 取 " + target20
                    + " / 存储不足补到最大 " + (target20 / 2) + " (got " + got20 + ")",
                    okA20 && okB20 && okC20);
        }

        // [21] 统一能源通货「转」(key=energy): 换算表 + energy 命令 + 旧 rf/eu/zhuan 迁移
        {
            StorageData st21 = StorageData.get(w);
            boolean okZ21 = carliber.value.Energy.toEnergy(carliber.value.Energy.EU, 1) == 4L
                    && carliber.value.Energy.toEnergy(carliber.value.Energy.MEK, 5) == 2L
                    && carliber.value.Energy.toEnergy(carliber.value.Energy.MEK, 1) == 0L
                    && carliber.value.Energy.fromEnergy(carliber.value.Energy.EU, 4) == 1L
                    && carliber.value.Energy.toEnergy(carliber.value.Energy.AETHER, 1) == 200000000L;
            long z0 = st21.countRes(carliber.value.Energy.KEY);
            cmd.processCommand(p, new String[]{"energy", "add", "100"});
            long z1 = st21.countRes(carliber.value.Energy.KEY);
            cmd.processCommand(p, new String[]{"energy", "take", "40"});
            long z2 = st21.countRes(carliber.value.Energy.KEY);
            boolean okCmd21 = z1 == z0 + 100 && z2 == z0 + 60;
            // 旧档迁移：构造旧语义 NBT (rf=7 / eu=3 / zhuan=5) → 读入后都进 energy = 7 + 3*4 + 5
            StorageData m21 = new StorageData();
            net.minecraft.nbt.NBTTagCompound t21 = new net.minecraft.nbt.NBTTagCompound();
            net.minecraft.nbt.NBTTagList rl21 = new net.minecraft.nbt.NBTTagList();
            String[] oldKeys = {"rf", "eu", "zhuan"};
            long[] oldVals = {7L, 3L, 5L};
            for (int i = 0; i < oldKeys.length; i++) {
                net.minecraft.nbt.NBTTagCompound e21 = new net.minecraft.nbt.NBTTagCompound();
                e21.setString("u", oldKeys[i]);
                e21.setLong("c", oldVals[i]);
                rl21.appendTag(e21);
            }
            t21.setTag("res", rl21);
            m21.readFromNBT(t21);
            boolean okMig21 = m21.countRes("rf") == 0L && m21.countRes("eu") == 0L
                    && m21.countRes("zhuan") == 0L
                    && m21.countRes(carliber.value.Energy.KEY) == 24L;
            boolean okOld21 = st21.countRes("rf") == 0L && st21.countRes("eu") == 0L
                    && st21.countRes("zhuan") == 0L;
            check("energy(转): 换算表/RF-EU/旧 rf7+eu3+zhuan5→转24/旧键清零/命令 +100-40",
                    okZ21 && okCmd21 && okMig21 && okOld21);
        }

        // [22] 转 P2 反射协议: 高价值单位预算 floor + 在场探测与 mod 类存在性一致
        {
            boolean okFloor22 = carliber.value.Energy.fromEnergy(carliber.value.Energy.MG, 32L) == 0L
                    && carliber.value.Energy.fromEnergy(carliber.value.Energy.MG, 400L) == 1L
                    && carliber.value.Energy.fromEnergy(carliber.value.Energy.DARK, 1000000L) == 1L
                    && carliber.value.Energy.fromEnergy(carliber.value.Energy.AETHER, 200000000L) == 1L;
            boolean okProbe22 = probeConsistent("mekanism.api.energy.IStrictEnergyStorage", carliber.value.Energy.MEK)
                    && probeConsistent("vazkii.botania.api.mana.IManaPool", carliber.value.Energy.MANA)
                    && probeConsistent("appeng.api.networking.energy.IAEPowerStorage", carliber.value.Energy.AE)
                    && probeConsistent("project.studio.manametalmod.magicenergy.IMagicEnergyMaker", carliber.value.Energy.MG)
                    && probeConsistent("project.studio.manametalmod.dark_magic.IDarkEnergyMaker", carliber.value.Energy.DARK)
                    && probeConsistent("project.studio.manametalmod.Lapuda.IAetherEnergyMaker", carliber.value.Energy.AETHER);
            check("energy(转) P2: 预算 floor + 反射在场探测与 mod 存在性一致", okFloor22 && okProbe22);
        }

        // [23] cheat structure: cfg 门控(默认关) + 打开后现场生成 mineshaft
        {
            boolean was23 = carliber.CarliberMod.cheatStructure;
            carliber.CarliberMod.cheatStructure = false;
            String off23 = carliber.cheat.StructureSummon.summon(w, "mineshaft", 16, 16);
            carliber.CarliberMod.cheatStructure = true;
            String on23 = "";
            try {
                on23 = carliber.cheat.StructureSummon.summon(w, "mineshaft", 16, 16);
                cpw.mods.fml.common.FMLLog.info("[carliber-smoke] structure summon: %s", new Object[]{on23});
            } finally {
                carliber.CarliberMod.cheatStructure = was23;
            }
            check("cheat structure: 配置关拒绝 + 开时 mineshaft 生成 (" + on23 + ")",
                    off23.startsWith("disabled") && on23.startsWith("structure mineshaft")
                            && on23.indexOf("components=") >= 0 && on23.indexOf("components=0") < 0);
        }

        // [24] cheat structure mod: 已注册 IWorldGenerator 列举 + 按选择器调一个（dev 无 mod → 空列表降级）
        {
            boolean was24 = carliber.CarliberMod.cheatStructure;
            carliber.CarliberMod.cheatStructure = false;
            String off24 = carliber.cheat.StructureSummon.summonMod(w, "0", 16, 16);
            carliber.CarliberMod.cheatStructure = true;
            try {
                List<String> lines24 = carliber.cheat.StructureSummon.listMods();
                int count24 = lines24.size() - 1;
                String pick24 = null;
                for (int i = 0; i < lines24.size(); i++) {
                    if (lines24.get(i).indexOf("MeteoriteWorldGen") >= 0) { pick24 = "appeng.worldgen.MeteoriteWorldGen"; break; }
                }
                String on24;
                if (count24 <= 0) {
                    on24 = carliber.cheat.StructureSummon.summonMod(w, "0", 16, 16);
                    check("cheat structure mod: 无注册生成器降级 (" + on24 + ")",
                            off24.startsWith("disabled") && on24.startsWith("no mod generators"));
                } else {
                    boolean hasTc24 = false;
                    for (int i = 0; i < lines24.size(); i++)
                        if (lines24.get(i).indexOf("ThaumcraftWorldGenerator") >= 0) hasTc24 = true;
                    if (hasTc24) {
                        on24 = carliber.cheat.StructureSummon.summonMod(w,
                                "thaumcraft.common.lib.world.ThaumcraftWorldGenerator", 16000, 16000);
                        cpw.mods.fml.common.FMLLog.info("[carliber-smoke] mod structure: %s", new Object[]{on24});
                        check("cheat structure mod: listMods(" + count24 + ") + TC 世界生成 (" + on24 + ")",
                                off24.startsWith("disabled")
                                        && (on24.startsWith("mod structure") || on24.startsWith("no change from")));
                    } else {
                        on24 = carliber.cheat.StructureSummon.summonMod(w, "0", 16, 16);
                        cpw.mods.fml.common.FMLLog.info("[carliber-smoke] mod structure: %s", new Object[]{on24});
                        check("cheat structure mod: listMods(" + count24 + ") + #0 调用 (" + on24 + ")",
                                off24.startsWith("disabled")
                                        && (on24.startsWith("mod structure") || on24.startsWith("no change from")));
                    }
                }
            } finally {
                carliber.CarliberMod.cheatStructure = was24;
            }
        }

        // [25] cheat structure rec: RecurrentComplex 结构列举 + 生成
        {
            boolean was25 = carliber.CarliberMod.cheatStructure;
            carliber.CarliberMod.cheatStructure = false;
            String off25 = carliber.cheat.StructureSummon.summonRec(w, p, "x", 16, 16);
            carliber.CarliberMod.cheatStructure = true;
            try {
                List<String> rc25 = carliber.cheat.StructureSummon.recNames();
                if (rc25 == null) {
                    String r25 = carliber.cheat.StructureSummon.summonRec(w, p, "x", 16, 16);
                    check("cheat structure rec: 无 RC 降级 (" + r25 + ")",
                            off25.startsWith("disabled") && r25.startsWith("RecurrentComplex not installed"));
                } else {
                    String name25 = rc25.contains("AncientChurch") ? "AncientChurch" : rc25.get(0);
                    String r25 = carliber.cheat.StructureSummon.summonRec(w, p, name25, 17000, 17000);
                    cpw.mods.fml.common.FMLLog.info("[carliber-smoke] RC structure: %s (names=%d)",
                            new Object[]{r25, Integer.valueOf(rc25.size())});
                    check("cheat structure rec: list(" + rc25.size() + ") + 生成 " + name25 + " (" + r25 + ")",
                            off25.startsWith("disabled") && r25.indexOf(": changed") >= 0);
                }
            } finally {
                carliber.CarliberMod.cheatStructure = was25;
            }
        }

        // [26] world time/weather lock (T559): /carliber 子命令 + tick 强制 + 真实 WorldInfo 状态
        {
            carliber.value.WorldControl wc26 = carliber.value.WorldControl.get();
            if (wc26 == null) {
                check("world time/weather lock: no overworld hub", false);
            } else {
                cmd.processCommand(p, new String[]{"time", "day"});
                wc26.tick();
                boolean day26 = wc26.dayLock == carliber.value.WorldControl.TIME_DAY
                        && w.getWorldTime() == carliber.value.WorldControl.DAY_TIME;
                cmd.processCommand(p, new String[]{"time", "night"});
                wc26.tick();
                boolean night26 = wc26.dayLock == carliber.value.WorldControl.TIME_NIGHT
                        && w.getWorldTime() == carliber.value.WorldControl.NIGHT_TIME;
                cmd.processCommand(p, new String[]{"weather", "rain"});
                wc26.tick();
                net.minecraft.world.storage.WorldInfo wi26 = w.getWorldInfo();
                boolean rain26 = wc26.weatherLock == carliber.value.WorldControl.WEATHER_RAIN
                        && wi26.isRaining() && !wi26.isThundering() && wi26.getRainTime() > 999000;
                cmd.processCommand(p, new String[]{"weather", "thunder"});
                wc26.tick();
                boolean th26 = wi26.isRaining() && wi26.isThundering();
                cmd.processCommand(p, new String[]{"weather", "clear"});
                wc26.tick();
                boolean clear26 = !wi26.isRaining() && !wi26.isThundering();
                cmd.processCommand(p, new String[]{"weather", "auto"});
                boolean auto26 = wc26.weatherLock == carliber.value.WorldControl.WEATHER_AUTO
                        && wi26.getRainTime() <= 12000;
                cmd.processCommand(p, new String[]{"time", "off"});
                boolean off26 = wc26.dayLock == carliber.value.WorldControl.TIME_OFF;
                check("world time/weather lock: day/night=" + day26 + "/" + night26
                        + " rain/thunder/clear=" + rain26 + "/" + th26 + "/" + clear26
                        + " auto/off=" + auto26 + "/" + off26,
                        day26 && night26 && rain26 && th26 && clear26 && auto26 && off26);
            }
        }

        // [27] T555 undo snapshot: 挖空记录 → /carliber undo 扣回产物并还原方块；整地填土还原；存储不足拒撤
        {
            carliber.value.UndoHub uh27 = carliber.value.UndoHub.get();
            if (uh27 == null) {
                check("undo snapshot: no overworld hub", false);
            } else {
                int bx27 = (int) Math.floor(p.posX) + 60;
                int bz27 = (int) Math.floor(p.posZ) + 60;
                int by27 = (int) Math.floor(p.posY);
                w.setBlockToAir(bx27, by27, bz27);
                w.setBlockToAir(bx27 + 1, by27, bz27);
                w.setBlockToAir(bx27 + 2, by27, bz27);
                w.setBlock(bx27, by27, bz27, Blocks.stone);
                w.setBlock(bx27 + 1, by27, bz27, Blocks.stone);
                w.setBlock(bx27 + 2, by27, bz27, Blocks.stone);
                String cobUid27 = StorageData.uidOf(new ItemStack(Blocks.cobblestone));
                long cobBefore27 = st.count(cobUid27);
                uh27.begin("挖空", p.getCommandSenderName());
                carliber.value.StaffProfile snap27 = new carliber.value.StaffProfile("t27");
                snap27.silk = false; snap27.fortune = 0; snap27.mode = 2;
                List<int[]> cells27 = new ArrayList<int[]>();
                cells27.add(new int[]{bx27, by27, bz27});
                cells27.add(new int[]{bx27 + 1, by27, bz27});
                cells27.add(new int[]{bx27 + 2, by27, bz27});
                carliber.value.StaffDigTask.start(p,
                        new carliber.value.StaffDigTask.ListCells(w, cells27, bx27, by27, bz27, false),
                        snap27, true, true);
                carliber.value.StaffDigTask.tickAll();
                boolean mined27 = w.getBlock(bx27, by27, bz27) instanceof net.minecraft.block.BlockAir
                        && w.getBlock(bx27 + 2, by27, bz27) instanceof net.minecraft.block.BlockAir
                        && uh27.clearCount() == 3 && st.count(cobUid27) == cobBefore27 + 3;
                cmd.processCommand(p, new String[]{"undo"});
                boolean undone27 = w.getBlock(bx27, by27, bz27) == Blocks.stone
                        && w.getBlock(bx27 + 1, by27, bz27) == Blocks.stone
                        && w.getBlock(bx27 + 2, by27, bz27) == Blocks.stone
                        && st.count(cobUid27) == cobBefore27 && uh27.recs.isEmpty();
                // fill revert: water → dirt, undo restores water
                w.setBlock(bx27, by27 - 1, bz27, Blocks.water);
                uh27.begin("整地", p.getCommandSenderName());
                uh27.addFill(0, bx27, by27 - 1, bz27, Blocks.water, 0);
                w.setBlock(bx27, by27 - 1, bz27, Blocks.dirt);
                cmd.processCommand(p, new String[]{"undo"});
                boolean fill27 = w.getBlock(bx27, by27 - 1, bz27) == Blocks.water && uh27.recs.isEmpty();
                // storage short → refused, block untouched, snapshot kept
                uh27.begin("挖空", p.getCommandSenderName());
                carliber.value.UndoHub.Rec r27 = uh27.addClear(0, bx27, by27, bz27, Blocks.stone, 0);
                uh27.recordDrop(r27, "minecraft:diamond@0", 3);
                cmd.processCommand(p, new String[]{"undo"});
                boolean refuse27 = w.getBlock(bx27, by27, bz27) == Blocks.stone && !uh27.recs.isEmpty();
                check("undo snapshot: mined/undone/fill/revert/refuse-short = " + mined27 + "/" + undone27
                        + "/" + fill27 + "/" + refuse27,
                        mined27 && undone27 && fill27 && refuse27);
                uh27.begin("清理", p.getCommandSenderName());
                w.setBlockToAir(bx27, by27, bz27);
                w.setBlockToAir(bx27 + 1, by27, bz27);
                w.setBlockToAir(bx27 + 2, by27, bz27);
                w.setBlockToAir(bx27, by27 - 1, bz27);
            }
        }

        adapterChecks();
    }

    /** EnergyReflect.available(kind) 必须与对应 mod 接口类是否可加载一致。 */
    private boolean probeConsistent(String className, int kind) {
        boolean present;
        try {
            Class.forName(className, false, ServerSmoke.class.getClassLoader());
            present = true;
        } catch (Throwable t) {
            present = false;
        }
        return carliber.value.EnergyReflect.available(kind) == present;
    }

    /** Modpack adapter assertions (T489 P2b): mod absent -> skipped, not counted (vanilla dev run stays PASS n FAIL 0);
     *  mod present -> that mod's FIRST recipe entry must round-trip through ReverseRecipeIndex under its system name. */
    private void adapterChecks() {
        // IC2: Recipes.macerator (IMachineRecipeManager).getRecipes(): Map<IRecipeInput, RecipeOutput>
        try {
            Object mgr = Class.forName("ic2.api.recipe.Recipes").getField("macerator").get(null);
            checkAdapter("IC2 打粉机 adapter", outputOf(firstEntry(mgr.getClass().getMethod("getRecipes").invoke(mgr))), "IC2 打粉机");
        } catch (Throwable t) { absent("IC2 打粉机 adapter", t); }
        // TE: FurnaceManager.getRecipeList(): RecipeFurnace[]
        try {
            Object[] l = (Object[]) Class.forName("cofh.thermalexpansion.util.crafting.FurnaceManager")
                    .getMethod("getRecipeList").invoke(null);
            checkAdapter("TE 红石炉 adapter", outputOf(l == null || l.length == 0 ? null : l[0]), "TE 红石炉");
        } catch (Throwable t) { absent("TE 红石炉 adapter", t); }
        // EIO: AlloyRecipeManager.getInstance().getRecipes(): List<IManyToOneRecipe>
        try {
            Class<?> c = Class.forName("crazypants.enderio.machine.alloy.AlloyRecipeManager");
            Object inst = c.getMethod("getInstance").invoke(null);
            checkAdapter("EIO 合金炉 adapter", outputOf(firstEntry(c.getMethod("getRecipes").invoke(inst))), "EIO 合金炉");
        } catch (Throwable t) { absent("EIO 合金炉 adapter", t); }
        // AE2: AEApi.instance().registries().inscriber().getRecipes(): Collection
        //      probe on appeng.core.AppEng — the project ships appeng.api.* stubs for the AE cell bridge
        try {
            Class.forName("appeng.core.AppEng");
            Object api = Class.forName("appeng.api.AEApi").getMethod("instance").invoke(null);
            Object registries = api.getClass().getMethod("registries").invoke(api);
            Object inscriber = registries.getClass().getMethod("inscriber").invoke(registries);
            checkAdapter("AE2 压印器 adapter", outputOf(firstEntry(inscriber.getClass().getMethod("getRecipes").invoke(inscriber))), "AE2 压印器");
        } catch (Throwable t) { absent("AE2 压印器 adapter", t); }
        // Botania: BotaniaAPI.manaInfusionRecipes: public static List<RecipeManaInfusion>
        try {
            Object recipes = Class.forName("vazkii.botania.api.BotaniaAPI").getField("manaInfusionRecipes").get(null);
            checkAdapter("Botania 魔力池 adapter", outputOf(firstEntry(recipes)), "Botania 魔力池");
        } catch (Throwable t) { absent("Botania 魔力池 adapter", t); }
        // TC: ThaumcraftApi.getCraftingRecipes(): List — 奥术台/坩埚/注魔同一张表;probe the first ShapedArcaneRecipe entry
        try {
            List<?> all = (List<?>) Class.forName("thaumcraft.api.ThaumcraftApi").getMethod("getCraftingRecipes").invoke(null);
            Object first = null;
            if (all != null) {
                for (Object r : all) if (r.getClass().getName().equals("thaumcraft.api.crafting.ShapedArcaneRecipe")) { first = r; break; }
            }
            checkAdapter("TC 奥术台 adapter", recipeOutputOf(first), "TC 奥术台");
        } catch (Throwable t) { absent("TC 奥术台 adapter", t); }
        // Alfheim: AlfheimAPI.INSTANCE.getManaInfuserRecipes(): ArrayList<RecipeManaInfuser extends RecipePetals (getOutput)
        try {
            Object inst = Class.forName("alfheim.api.AlfheimAPI").getField("INSTANCE").get(null);
            checkAdapter("Alfheim 魔力灌注器 adapter",
                    outputOf(firstEntry(inst.getClass().getMethod("getManaInfuserRecipes").invoke(inst))), "Alfheim 魔力灌注器");
        } catch (Throwable t) { absent("Alfheim 魔力灌注器 adapter", t); }
        // Avaritia: ExtremeCraftingManager.getInstance().getRecipeList(): List<IRecipe>
        try {
            Object mgr = Class.forName("fox.spiteful.avaritia.crafting.ExtremeCraftingManager").getMethod("getInstance").invoke(null);
            checkAdapter("Avaritia 极端工作台 adapter",
                    recipeOutputOf(firstEntry(mgr.getClass().getMethod("getRecipeList").invoke(mgr))), "Avaritia 极端工作台");
        } catch (Throwable t) { absent("Avaritia 极端工作台 adapter", t); }
        // ASP: MTRecipeManager.transformerRecipes: public static List<MTRecipeRecord>(public outputStack)
        try {
            Object rec = firstEntry(Class.forName("advsolar.utils.MTRecipeManager").getField("transformerRecipes").get(null));
            checkAdapter("ASP 分子重组仪 adapter",
                    rec == null ? null : (ItemStack) rec.getClass().getField("outputStack").get(rec), "ASP 分子重组仪");
        } catch (Throwable t) { absent("ASP 分子重组仪 adapter", t); }
        // MMM (P4): utils.TileEntityCore.tiles (BlockTileEntityBase{TileName, recipe: List<RecipeOre>}) — first machine with a recipe
        try {
            List<?> tiles = (List<?>) Class.forName("project.studio.manametalmod.utils.TileEntityCore").getField("tiles").get(null);
            ItemStack mmmOut = null;
            for (Object blk : tiles) {
                List<?> rs = (List<?>) blk.getClass().getField("recipe").get(blk);
                if (rs != null && !rs.isEmpty()) {
                    mmmOut = (ItemStack) rs.get(0).getClass().getMethod("getOut").invoke(rs.get(0));
                    break;
                }
            }
            checkAdapter("MMM 通用机器 adapter", mmmOut, "MMM ");
        } catch (Throwable t) { absent("MMM 通用机器 adapter", t); }
        // MMM NPC 商店(直购): NpcSuiteHumanMale/Female → storesList → Icommodity{getItem,getPrice},同 uid 取最低价
        try {
            Class.forName("project.studio.manametalmod.ManaMetalAPI"); // dev 缺席→absent(mod absent)
            int n = carliber.mm.NpcShopIndex.size();
            if (n <= 0) check("MMM NPC 商店目录 (catalog empty)", false);
            else {
                carliber.mm.NpcShopIndex.Entry e = carliber.mm.NpcShopIndex.page(0, 1).get(0);
                check("MMM NPC 商店目录: " + n + " item(s), lowest e.g. " + e.uid + " @" + e.price, e.price > 0);
            }
        } catch (Throwable t) { absent("MMM NPC 商店目录", t); }
        // MMM 虚拟蜂箱(养蜂设施): 蜂后只做标记; 12 分支(不产幼虫) + 花粉/财宝/养蜂币
        try {
            Class.forName("project.studio.manametalmod.ManaMetalAPI"); // dev 缺席→absent(mod absent)
            Class<?> bee = Class.forName("project.studio.manametalmod.produce.beekeeping.BeekeepingCore");
            ItemStack queen = new ItemStack((Item) bee.getField("beequeen1").get(null), 1, 0);
            Item hive = (Item) bee.getField("honeycomb").get(null);
            Item pollen = (Item) bee.getField("Pollen").get(null);
            Item larva = (Item) bee.getField("beelarva").get(null);
            Item coin = (Item) Class.forName("project.studio.manametalmod.itemAndBlockCraft.ItemCraft10")
                    .getField("ItemCoins").get(null);
            carliber.value.FacilityLine.Template tpl = new carliber.value.FacilityLine.Template();
            String err = carliber.facility.FacilitySampler.resolveBee(queen, tpl);
            if (err != null) check("MMM 虚拟蜂箱 resolve 失败: " + err, false);
            else {
                carliber.value.FacilityLine line = new carliber.value.FacilityLine();
                line.form = carliber.value.FacilityLine.FORM_BEE;
                line.tpl = tpl;
                int nHive = 0, nPollen = 0, nCoin = 0, nBad = 0;
                for (int k = 0; k < 400; k++) {
                    java.util.List<ItemStack> out = new java.util.ArrayList<ItemStack>();
                    carliber.facility.FacilitySampler.settle(line, out);
                    for (int j = 0; j < out.size(); j++) {
                        ItemStack s = out.get(j);
                        if (s.getItem() == hive && s.stackSize == 1
                                && (s.getItemDamage() == 0 || s.getItemDamage() == 1)) nHive++;
                        else if (s.getItem() == pollen && s.stackSize == 2) nPollen++;
                        else if (s.getItem() == coin && s.stackSize == 2) nCoin++;
                        else nBad++;
                    }
                    if (out.size() > 0 && out.get(0).getItem() == larva) nBad++;
                }
                check("MMM 虚拟蜂箱 400 轮: 蜜脾=" + nHive + " 花粉=" + nPollen + " 硬币=" + nCoin
                        + " 非预期=" + nBad, nHive > 0 && nPollen > 0 && nCoin > 0 && nBad == 0);
            }
        } catch (Throwable t) { absent("MMM 虚拟蜂箱", t); }
        // Advanced Botany: 该表在 StationIndex.compat(不在 reverseRecipes 视图),按系统名条数断言
        try {
            Class.forName("ab.api.AdvancedBotanyAPI"); // mod absent → CNFE → skip
            int n = carliber.station.StationIndex.recipesFor("Advanced Botany 高级符文板").size();
            check("Advanced Botany 高级符文板 adapter [" + n + " recipe(s)]", n > 0);
        } catch (Throwable t) { absent("Advanced Botany 高级符文板 adapter", t); }
        // WitchingGadgets: 表在 StationIndex.compat(不在 reverseRecipes 视图),按系统名条数断言
        try {
            Class.forName("witchinggadgets.common.util.recipe.SpinningRecipe"); // mod absent → CNFE → skip
            int n = carliber.station.StationIndex.recipesFor("WitchingGadgets 纺车").size();
            check("WitchingGadgets 纺车 adapter [" + n + " recipe(s)]", n > 0);
        } catch (Throwable t) { absent("WitchingGadgets 纺车 adapter", t); }
        // Mek: RecipeHandler$Recipe.values()[i].get(): HashMap -> MachineRecipe.recipeOutput(ItemStackOutput).output (first non-empty enum)
        try {
            Class<?> en = Class.forName("mekanism.common.recipe.RecipeHandler$Recipe");
            Object[] vals = (Object[]) en.getMethod("values").invoke(null);
            ItemStack out = null;
            for (int i = 0; out == null && i < vals.length; i++) {
                Object machine = firstEntry(vals[i].getClass().getMethod("get").invoke(vals[i]));
                if (machine != null) out = outputOf(machine.getClass().getField("recipeOutput").get(machine));
            }
            checkAdapter("Mek adapter", out, "Mek ");
        } catch (Throwable t) { absent("Mek adapter", t); }
        energyReflectChecks();
    }

    /** P2 转反射协议: 用动态代理伪造各 mod 能源接口, 走 EnergyReflect 的读/容量/抽/注全链 */
    private void energyReflectChecks() {
        ClassLoader cl = ServerSmoke.class.getClassLoader();
        try {
            FakeEnergy h = new FakeEnergy(0, 500, 1000);
            Object te = newProxy(cl, h, "mekanism.api.energy.IStrictEnergyStorage",
                    "mekanism.api.energy.IStrictEnergyAcceptor");
            boolean ok = carliber.value.EnergyReflect.kindOf(te) == carliber.value.Energy.MEK
                    && carliber.value.EnergyReflect.amount(carliber.value.Energy.MEK, te) == 500
                    && carliber.value.EnergyReflect.capacity(carliber.value.Energy.MEK, te) == 1000
                    && carliber.value.EnergyReflect.pull(carliber.value.Energy.MEK, te, 200) == 200
                    && carliber.value.EnergyReflect.amount(carliber.value.Energy.MEK, te) == 300
                    && carliber.value.EnergyReflect.push(carliber.value.Energy.MEK, te, 100) == 100
                    && carliber.value.EnergyReflect.amount(carliber.value.Energy.MEK, te) == 400;
            check("转 P2 反射: Mek J 代理读/容量/抽 200/注 100", ok);
        } catch (Throwable t) { absent("转 P2 反射 Mek", t); }
        try {
            FakeEnergy h = new FakeEnergy(1, 500, 1000000);
            Object te = newProxy(cl, h, "vazkii.botania.api.mana.IManaPool");
            boolean ok = carliber.value.EnergyReflect.kindOf(te) == carliber.value.Energy.MANA
                    && carliber.value.EnergyReflect.amount(carliber.value.Energy.MANA, te) == 500
                    && carliber.value.EnergyReflect.capacity(carliber.value.Energy.MANA, te) == 1000000
                    && carliber.value.EnergyReflect.pull(carliber.value.Energy.MANA, te, 200) == 200
                    && carliber.value.EnergyReflect.amount(carliber.value.Energy.MANA, te) == 300
                    && carliber.value.EnergyReflect.push(carliber.value.Energy.MANA, te, 100) == 100
                    && carliber.value.EnergyReflect.amount(carliber.value.Energy.MANA, te) == 400;
            check("转 P2 反射: Botania 魔力池代理读/容量/抽 200/注 100", ok);
        } catch (Throwable t) { absent("转 P2 反射 Botania", t); }
        try {
            FakeEnergy h = new FakeEnergy(2, 500, 2000);
            Object te = newProxy(cl, h, "appeng.api.networking.energy.IAEPowerStorage");
            boolean ok = carliber.value.EnergyReflect.kindOf(te) == carliber.value.Energy.AE
                    && carliber.value.EnergyReflect.amount(carliber.value.Energy.AE, te) == 500
                    && carliber.value.EnergyReflect.capacity(carliber.value.Energy.AE, te) == 2000
                    && carliber.value.EnergyReflect.pull(carliber.value.Energy.AE, te, 100) == 100
                    && carliber.value.EnergyReflect.amount(carliber.value.Energy.AE, te) == 400
                    && carliber.value.EnergyReflect.push(carliber.value.Energy.AE, te, 50) == 50
                    && carliber.value.EnergyReflect.amount(carliber.value.Energy.AE, te) == 450;
            check("转 P2 反射: AE2 公共储能代理读/容量/抽 100/注 50", ok);
        } catch (Throwable t) { absent("转 P2 反射 AE2", t); }
        String[][] mmm = {
                {"project.studio.manametalmod.magicenergy.IMagicEnergyMaker",
                        "project.studio.manametalmod.magicenergy.IMagicEnergyUse",
                        "project.studio.manametalmod.magicenergy.MagicEnergy"},
                {"project.studio.manametalmod.dark_magic.IDarkEnergyMaker",
                        "project.studio.manametalmod.dark_magic.IDarkEnergyUse",
                        "project.studio.manametalmod.dark_magic.DarkEnergy"},
                {"project.studio.manametalmod.Lapuda.IAetherEnergyMaker",
                        "project.studio.manametalmod.Lapuda.IAetherEnergyUse",
                        "project.studio.manametalmod.Lapuda.AetherEnergy"}};
        for (int i = 0; i < 3; i++) {
            int kind = carliber.value.Energy.MG + i;
            try {
                Class<?> ec = Class.forName(mmm[i][2]);
                Object e1 = ec.getConstructor(int.class).newInstance(Integer.valueOf(600));
                FakeEnergy h1 = new FakeEnergy(3, 0, 1000);
                h1.energy = e1;
                Object maker = newProxy(cl, h1, mmm[i][0]);
                long pulled = carliber.value.EnergyReflect.pull(kind, maker, 200);
                long left = carliber.value.EnergyReflect.amount(kind, maker);
                Object e2 = ec.getConstructor(int.class).newInstance(Integer.valueOf(0));
                FakeEnergy h2 = new FakeEnergy(3, 0, 1000);
                h2.energy = e2;
                Object use = newProxy(cl, h2, mmm[i][1]);
                long pushed = carliber.value.EnergyReflect.push(kind, use, 300);
                long got = carliber.value.EnergyReflect.amount(kind, use);
                boolean ok = carliber.value.EnergyReflect.kindOf(maker) == kind
                        && carliber.value.EnergyReflect.kindOf(use) == kind
                        && carliber.value.EnergyReflect.defaultStore(kind, maker)
                        && carliber.value.EnergyReflect.capacity(kind, maker) == 1000
                        && pulled == 200 && left == 400
                        && pushed == 300 && got == 300;
                check("转 P2 反射: MMM " + carliber.value.Energy.name(kind) + " 代理读/抽 200/注 300", ok);
            } catch (Throwable t) { absent("转 P2 反射 MMM " + carliber.value.Energy.name(kind), t); }
        }
    }

    private Object newProxy(ClassLoader cl, FakeEnergy h, String... ifaces) throws Exception {
        Class<?>[] arr = new Class<?>[ifaces.length];
        for (int i = 0; i < ifaces.length; i++) arr[i] = Class.forName(ifaces[i]);
        return Proxy.newProxyInstance(cl, arr, h);
    }

    /** 各协议接口的动态代理 handler: proto 0=Mek 1=Botania 2=AE2 3=MMM */
    private static final class FakeEnergy implements InvocationHandler {
        final int proto;
        long amount, cap;
        Object energy; // MMM 内层 *Energy 真对象

        FakeEnergy(int proto, long amount, long cap) {
            this.proto = proto; this.amount = amount; this.cap = cap;
        }

        public Object invoke(Object proxy, java.lang.reflect.Method m, Object[] a) {
            String n = m.getName();
            if (n.equals("hashCode")) return Integer.valueOf(System.identityHashCode(proxy));
            if (n.equals("equals")) return Boolean.valueOf(proxy == a[0]);
            if (n.equals("toString")) return "FakeEnergy";
            try {
                if (proto == 0) {
                    if (n.equals("getEnergy")) return Double.valueOf(amount);
                    if (n.equals("setEnergy")) { amount = (long) ((Number) a[0]).doubleValue(); return null; }
                    if (n.equals("getMaxEnergy")) return Double.valueOf(cap);
                    if (n.equals("transferEnergyToAcceptor")) {
                        double want = ((Number) a[1]).doubleValue();
                        double acc = Math.min(cap - amount, want);
                        if (acc < 0) acc = 0;
                        amount += (long) acc;
                        return Double.valueOf(acc);
                    }
                    if (n.equals("canReceiveEnergy")) return Boolean.TRUE;
                } else if (proto == 1) {
                    if (n.equals("getCurrentMana")) return Integer.valueOf((int) amount);
                    if (n.equals("recieveMana")) {
                        amount += ((Number) a[0]).longValue();
                        if (amount < 0) amount = 0;
                        if (amount > cap) amount = cap;
                        return null;
                    }
                    if (n.equals("isFull")) return Boolean.valueOf(amount >= cap);
                    if (n.equals("isOutputtingPower")) return Boolean.FALSE;
                    if (n.equals("canRecieveManaFromBursts")) return Boolean.FALSE;
                } else if (proto == 2) {
                    if (n.equals("getAECurrentPower")) return Double.valueOf(amount);
                    if (n.equals("getAEMaxPower")) return Double.valueOf(cap);
                    if (n.equals("isAEPublicPowerStorage")) return Boolean.TRUE;
                    if (n.equals("isInfinite")) return Boolean.FALSE;
                    if (n.equals("injectAEPower")) {
                        double want = ((Number) a[0]).doubleValue();
                        double acc = Math.min(cap - amount, want);
                        if (acc < 0) acc = 0;
                        amount += (long) acc;
                        return Double.valueOf(want - acc); // 未注入余量
                    }
                    if (n.equals("extractAEPower")) {
                        double want = ((Number) a[0]).doubleValue();
                        double got = Math.min(amount, want);
                        amount -= (long) got;
                        return Double.valueOf(got); // 实际提取量
                    }
                } else if (proto == 3) {
                    if (n.equals("getEnergy")) return energy;
                    if (n.equals("getMaxEnergy")) return Integer.valueOf((int) cap);
                    if (n.equals("canOut")) return Boolean.TRUE;
                    if (n.equals("canImport")) return Boolean.TRUE;
                    if (n.equals("needEnergy")) return Boolean.TRUE;
                    if (n.equals("MaxOut")) return Integer.valueOf((int) cap);
                }
            } catch (Throwable t) {
                return null;
            }
            Class<?> rt = m.getReturnType();
            if (rt == boolean.class) return Boolean.FALSE;
            if (rt == int.class) return Integer.valueOf(0);
            if (rt == long.class) return Long.valueOf(0L);
            if (rt == double.class) return Double.valueOf(0D);
            return null;
        }
    }

    /** system 以空格结尾 = 前缀匹配(如 "Mek "),否则精确。 */
    private void checkAdapter(String name, ItemStack out, String system) {
        if (out == null) { check(name + " (no ItemStack output on first entry)", false); return; }
        boolean hit = false;
        List<carliber.recipe.Recipe> rs = carliber.recipe.ReverseRecipeIndex.reverseRecipes(out);
        for (carliber.recipe.Recipe r : rs) {
            if (system.endsWith(" ") ? r.system.startsWith(system) : r.system.equals(system)) { hit = true; break; }
        }
        check(name + " [" + out.getUnlocalizedName() + " -> " + rs.size() + " source(s)]", hit);
    }

    /** Mod absent = skip (not counted); any other probe failure = real FAIL. */
    private void absent(String name, Throwable t) {
        boolean missing = t instanceof ClassNotFoundException || t instanceof NoClassDefFoundError;
        if (missing) {
            cpw.mods.fml.common.FMLLog.info("[carliber-smoke]   skip " + name + " (mod absent)", new Object[0]);
        } else {
            check(name + " (probe threw " + t.getClass().getSimpleName() + ": " + t.getMessage() + ")", false);
        }
    }

    private static Object firstEntry(Object c) {
        if (c instanceof Object[]) { Object[] a = (Object[]) c; return a.length == 0 ? null : a[0]; }
        if (c instanceof Map) { for (Object v : ((Map<?, ?>) c).values()) return v; return null; }
        if (c instanceof Collection) { for (Object v : (Collection<?>) c) return v; return null; }
        return null;
    }

    /** recipe entry -> 产物: vanilla IRecipe 走接口,其余(TC IArcaneRecipe 等)反射 getRecipeOutput。 */
    private static ItemStack recipeOutputOf(Object entry) {
        if (entry == null) return null;
        if (entry instanceof net.minecraft.item.crafting.IRecipe) {
            return ((net.minecraft.item.crafting.IRecipe) entry).getRecipeOutput();
        }
        try {
            Object o = entry.getClass().getMethod("getRecipeOutput").invoke(entry);
            return o instanceof ItemStack ? (ItemStack) o : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Entry -> primary ItemStack output: getter getPrimaryOutput/getOutput, else public field output/items[0]. */
    private static ItemStack outputOf(Object entry) throws Exception {
        if (entry == null) return null;
        String[] getters = { "getPrimaryOutput", "getOutput" };
        for (int i = 0; i < getters.length; i++) {
            try {
                Object o = entry.getClass().getMethod(getters[i]).invoke(entry);
                if (o instanceof ItemStack) return (ItemStack) o;
            } catch (NoSuchMethodException e) { /* next */ }
        }
        String[] fields = { "output", "items" };
        for (int i = 0; i < fields.length; i++) {
            try {
                Object o = entry.getClass().getField(fields[i]).get(entry);
                if (o instanceof ItemStack) return (ItemStack) o;
                if (o instanceof List && !((List<?>) o).isEmpty() && ((List<?>) o).get(0) instanceof ItemStack) {
                    return (ItemStack) ((List<?>) o).get(0);
                }
            } catch (NoSuchFieldException e) { /* next */ }
        }
        return null;
    }

    private static int countInInventory(FakePlayer p, Item item) {
        int n = 0;
        for (int i = 0; i < p.inventory.mainInventory.length; i++) {
            ItemStack s = p.inventory.mainInventory[i];
            if (s != null && s.getItem() == item) n += s.stackSize;
        }
        return n;
    }

    private void check(String name, boolean ok) {
        if (ok) {
            pass++;
            cpw.mods.fml.common.FMLLog.info("[carliber-smoke]   ok   " + name, new Object[0]);
        } else {
            fail++;
            cpw.mods.fml.common.FMLLog.severe("[carliber-smoke]   FAIL " + name, new Object[0]);
        }
    }
}
