package carliber;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.SidedProxy;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLLoadCompleteEvent;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import cpw.mods.fml.relauncher.Side;
import net.minecraftforge.common.config.Configuration;
import carliber.network.PacketAccelAction;
import carliber.network.PacketAccelSync;
import carliber.network.PacketEnchAction;
import carliber.network.PacketEnchBatch;
import carliber.network.PacketEnergyAction;
import carliber.network.PacketEnergySync;
import carliber.network.PacketOpenTerminal;
import carliber.network.PacketStaffCfg;
import carliber.network.PacketStaffCfgSync;
import carliber.network.PacketStaffDig;
import carliber.network.PacketStorageAction;
import carliber.network.PacketStorageSync;
import carliber.proxy.CommonProxy;
import carliber.recipe.RecipeIndex;
import carliber.value.PriceRegistry;

import java.io.File;

/**
 * 轮椅Mod（重启树）— 阶段: 无限存储（数据层 + O 键存储页 GUI，原型 v25）.
 * 数据格式与 2.x 完全兼容（carliber_storage / carliber_protos WorldSavedData）,
 * 老存档直接迁移.
 */
@Mod(modid = CarliberMod.MODID, name = CarliberMod.NAME, version = CarliberMod.VERSION)
public class CarliberMod {
    public static final String MODID = "carliber";
    public static final String NAME = "carliber的跳过人生 mod";
    public static final String VERSION = "0.3.0";

    /** journey mode: withdrawals (items AND resources) do not drain stored counts */
    public static boolean journeyMode = false;
    /** journey mode detail: NBT/enchanted items ('~' uid) get their own switch, default = still drained */
    public static boolean journeyKeepNbt = false;
    /** EU->RF conversion factor (community convention 1EU=4RF, config-adjustable) */
    public static int euToRf = 4;
    /** enchant page: 上限 checkbox — ON (default) = respect the game max level,
     *  OFF = typed levels may go up to MAX_LEVEL_CAP (255) */
    public static boolean enchLimit = true;
    /** enchant page: 适配 — only list enchantments that can apply to the item */
    public static boolean enchAdaptive = true;
    /** virtual facility: cycle length in ticks (all line types, default 10s) */
    public static int facilityPeriodTicks = 200;
    /** virtual facility: growth-stock cap (S upper bound, default 64) */
    public static int facilityCap = 64;
    /** mob store: per-line captive NBT snapshot ceiling (default 65536; loud rejection, MAX_VALUE = unlimited) */
    public static int mobSnapshotCap = 65536;
    /** craft: recursive sub-crafting default (design doc doc/craft-design.md §4.3); the per-command literal "recursive" turns it on regardless */
    public static boolean craftRecursive = false;
    /** craft: built-in handwritten edges (AE2 charger / fluix crystal / crystal seed growth); cfg craft.custom lines load regardless */
    public static boolean craftCustomDefaults = true;
    /** craft: handwritten conversion edges "carrier | input,input | output" (CustomEdges, doc/craft-design.md §4.2) */
    public static String[] craftCustom = new String[0];

    public static SimpleNetworkWrapper network;

    @Mod.Instance(MODID)
    public static CarliberMod instance;

    @SidedProxy(clientSide = "carliber.proxy.ClientProxy", serverSide = "carliber.proxy.CommonProxy")
    public static CommonProxy proxy;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent e) {
        Configuration cfg = new Configuration(new File(e.getModConfigurationDirectory(), MODID + ".cfg"));
        cfg.load();
        carliber.value.StorageData.MAX_PROTO_BYTES = cfg.get("storage", "maxProtoItemKB", 4,
                "Max compressed NBT size in KB for a single stored prototype item").getInt() * 1024;
        carliber.value.StorageData.PROTO_BUDGET_BYTES = (long) cfg.get("storage", "protoBudgetKB", 1024,
                "Total compressed KB budget for ALL stored NBT prototypes").getInt() * 1024;
        journeyMode = cfg.get("journey", "enabled", false,
                "Journey mode: withdrawing items/fluids/resources from the digital storage does not drain the stored counts").getBoolean(false);
        journeyKeepNbt = cfg.get("journey", "keepNbtEnch", false,
                "Journey mode: also keep NBT/enchanted items (items with a '~' uid); default they still drain").getBoolean(false);
        euToRf = Math.max(1, cfg.get("energy", "euToRf", 4,
                "EU to RF conversion (community convention 1EU=4RF)").getInt());
        enchLimit = cfg.get("ench", "limitLevels", true,
                "Enchant page: checkbox 上限 ON = respect each enchantment's game max level (default); unchecked = levels up to 255").getBoolean(true);
        facilityPeriodTicks = Math.max(1, cfg.get("facility", "periodSeconds", 10,
                "Virtual facility cycle length in seconds (shared by crop/tree/flower/fruit lines)").getInt()) * 20;
        facilityCap = Math.max(1, cfg.get("facility", "cap", 64,
                "Virtual facility growth-stock cap (S upper bound)").getInt());
        mobSnapshotCap = cfg.get("facility", "mobSnapshotCap", 65536,
                "Per-line NBT snapshot ceiling for captured mobs (loud rejection beyond; Integer.MAX_VALUE = unlimited)").getInt();
        craftRecursive = cfg.get("craft", "recursive", false,
                "Craft: when an input is short, recursively craft it from its own source-0 recipe first (depth<=4, nodes<=256); the literal argument 'recursive' turns it on per command").getBoolean(false);
        craftCustomDefaults = cfg.get("craft", "customDefaults", true,
                "Craft: load the built-in handwritten edges (AE2 charger / fluix crystal / crystal seed growth)").getBoolean(true);
        craftCustom = cfg.get("craft", "custom", new String[0],
                "Craft: handwritten conversion edges, one per line: carrier | input,input,... | output\n"
              + "token: modid:name[@meta|@*][*n] item (default meta 0, @* = any meta), ore:<name>[*n] ore dictionary,"
              + " res:<key>[*n] resource ledger (mana, xp, aspect:<tag>)\n"
              + "output must be an item token; *n = per-run amount (default 1). Craft-only, never dismantled."
              + " Lines starting with # are comments").getStringList(); // 不走 cfg.getStringList:它在此 Forge 写出 custom { S:craft } 段名对调(2026-12-28 实测)
        carliber.value.AccelHub.setDeny(cfg.get("accel", "deny", new String[]{"carliber:battery"},
                "Acceleration marks never extra-tick these blocks (one block registry name per line,\n"
              + "e.g. carliber:battery). Keep energy-transfer blocks here: extra ticks amplify their own loop.\n"
              + "carliber:battery is always denied even if removed from this list; '#' lines are comments").getStringList());
        if (cfg.hasChanged()) cfg.save();

        proxy.preInit(); // client: keybind O + task queue
        // ported InfiniStack compat layer (MIT): load its config — reflective so
        // the -source 1.6 main tree never needs the compat classes at compile time
        try {
            Class.forName("carliber.compat.infinistack.helper.Configurables")
                    .getMethod("init", FMLPreInitializationEvent.class).invoke(null, e);
        } catch (Throwable t) {
            cpw.mods.fml.common.FMLLog.warning("[carliber] compat config init failed: %s",
                    new Object[]{String.valueOf(t)});
        }
        carliber.item.ItemStaff staff = new carliber.item.ItemStaff();
        carliber.item.ItemStaff.STAFF = staff;
        cpw.mods.fml.common.registry.GameRegistry.registerItem(staff, "staff");
        // energy node: the storage-pool battery only (the infinite test generator and
        // the energy-trash sink were test-only blocks, removed 2026-12-29)
        cpw.mods.fml.common.registry.GameRegistry.registerBlock(
                new carliber.block.BlockBattery(), "battery");
        // TE mapping — WITHOUT this FML's writeToNBT hook throws "missing a mapping"
        // on chunk save
        cpw.mods.fml.common.registry.GameRegistry.registerTileEntity(
                carliber.block.BlockBattery.TileBattery.class, "carliber:battery");
        network = NetworkRegistry.INSTANCE.newSimpleChannel(MODID);
        network.registerMessage(PacketOpenTerminal.Handler.class, PacketOpenTerminal.class, 0, Side.SERVER);
        network.registerMessage(PacketStorageAction.Handler.class, PacketStorageAction.class, 1, Side.SERVER);
        network.registerMessage(PacketStorageSync.Handler.class, PacketStorageSync.class, 2, Side.CLIENT);
        network.registerMessage(PacketEnchAction.Handler.class, PacketEnchAction.class, 3, Side.SERVER);
        network.registerMessage(PacketEnchBatch.Handler.class, PacketEnchBatch.class, 4, Side.SERVER);
        network.registerMessage(PacketStaffCfg.Handler.class, PacketStaffCfg.class, 5, Side.SERVER);
        network.registerMessage(PacketStaffDig.Handler.class, PacketStaffDig.class, 6, Side.SERVER);
        network.registerMessage(PacketStaffCfgSync.Handler.class, PacketStaffCfgSync.class, 7, Side.CLIENT);
        network.registerMessage(PacketEnergySync.Handler.class, PacketEnergySync.class, 8, Side.CLIENT);
        network.registerMessage(PacketEnergyAction.Handler.class, PacketEnergyAction.class, 9, Side.SERVER);
        network.registerMessage(PacketAccelSync.Handler.class, PacketAccelSync.class, 10, Side.CLIENT);
        network.registerMessage(PacketAccelAction.Handler.class, PacketAccelAction.class, 11, Side.SERVER);
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent e) {
        // drain netty-thread packet work onto the server thread (1.7.10 has no addScheduledTask)
        cpw.mods.fml.common.FMLCommonHandler.instance().bus().register(
                new carliber.network.ServerTaskQueue());
        // frame-sliced staff mining runs on the same server-tick bus
        cpw.mods.fml.common.FMLCommonHandler.instance().bus().register(
                new carliber.value.StaffDigTask());
        // energy-mark transfer engine (mark list + 存/取 + telemetry)
        carliber.server.EnergyTick.install();
        // acceleration-mark engine (TE extra ticks + entity timers)
        carliber.value.AccelHub.install();
        // virtual facility cycle (crop/tree/flower/fruit lines)
        carliber.server.FacilityTick.install();
        // headless dedicated-server smoke (-Dcarliber.smoke=1, gradle runServerSmoke)
        carliber.server.ServerSmoke.install();
        // AE2 bridge cell: ME network reads/writes the carliber storage — item + handler
        // registration live in AeCompat.init (only when AE2 is present; silent skip otherwise)
        carliber.ae.AeCompat.init();
        NetworkRegistry.INSTANCE.registerGuiHandler(this, proxy);
        // 手杖配方 = 与 vanilla 木铲完全一样 (X/#/#, X=木板)。两个配方共存于同一
        // 输入 — 这就是合成切换 (‹ ›) 的测试场景: 同输入多产物循环
        cpw.mods.fml.common.registry.GameRegistry.addRecipe(
                new net.minecraft.item.ItemStack(carliber.item.ItemStaff.STAFF),
                "X", "#", "#",
                'X', net.minecraft.init.Blocks.planks,
                '#', net.minecraft.init.Items.stick);
    }

    @Mod.EventHandler
    public void postInit(FMLPostInitializationEvent e) {
        proxy.postInit(); // client: short-count digit renderer (container GUIs + HUD)
        // every item stacks to Integer.MAX_VALUE (user feature): reflective patch
        // of Item.maxStackSize (mapped field, works dev + obf)
        int patched = 0;
        for (Object o : net.minecraft.item.Item.itemRegistry) {
            if (o == null) continue;
            net.minecraft.item.Item it = (net.minecraft.item.Item) o;
            // InfiniStack policy (user call): items that are ALREADY limit-1
            // (tools / weapons / rods / armor) keep their 1 — that keeps every
            // vanilla limit-1 check intact (isItemEnchantable, isItemTool, anvil,
            // furnace fuel slot ...). Only originally-stackable items get intmax.
            if (it.getItemStackLimit() == 1) continue;
            try {
                cpw.mods.fml.common.ObfuscationReflectionHelper.setPrivateValue(
                        net.minecraft.item.Item.class, it,
                        Integer.valueOf(Integer.MAX_VALUE),
                        "maxStackSize", "field_77777_bU"); // MCP name dev, SRG name production
                patched++;
            } catch (Throwable t) {
                cpw.mods.fml.common.FMLLog.warning("[carliber] maxStackSize patch failed on %s",
                        new Object[]{String.valueOf(o)});
            }
        }
        cpw.mods.fml.common.FMLLog.info("[carliber] maxStackSize -> Integer.MAX_VALUE on %s items",
                new Object[]{Integer.valueOf(patched)});
    }

    @Mod.EventHandler
    public void loadComplete(FMLLoadCompleteEvent e) {
        RecipeIndex.build();
        PriceRegistry.build(); // also on the client, so search/pricing work when connected to a remote server
        carliber.recipe.CustomEdges.reload(craftCustomDefaults, java.util.Arrays.asList(craftCustom)); // items/ores registered by now
    }

    @Mod.EventHandler
    public void serverStarting(FMLServerStartingEvent e) {
        AsjBiomeCompat.fixWebBiomeId(); // before ASJCore validates it in FMLServerStartedEvent
        RecipeIndex.build();
        PriceRegistry.build();
        e.registerServerCommand(new CommandCarliber());
    }
}
