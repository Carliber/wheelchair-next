package wheelchair.item;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import wheelchair.network.PacketOpenTerminal;

/**
 * The wheelchair staff (手杖): one item, page-less cheat tool. Left-click mines
 * with the chain-mining profile shown on the staff page (时运/精准/范围/形状);
 * the staff page edits that profile. No durability (cheat item), limit-1 by
 * nature (isDamageable false +setMaxStackSize(1) — tools stay single-stack per
 * the InfiniStack policy we adopted).
 */
public class ItemStaff extends Item {

    /** singleton, set in preInit */
    public static ItemStaff STAFF;


    public ItemStaff() {
        setUnlocalizedName("wheelchair.staff");
        setMaxStackSize(1);
        setTextureName("wheelchair:staff");
        setCreativeTab(null); // obtainable via /give — not on any creative tab yet
    }

    /**
     * HARVEST LEVEL = MAX (user call): the staff mines everything vanilla can
     * name — obsidian, GCC ores, whatever. Forge compares getHarvestLevel
     * against the block's required level for EVERY tool class.
     */
    @Override
    public int getHarvestLevel(ItemStack stack, String toolClass) {
        return Integer.MAX_VALUE;
    }

    /** dig speed: diamond-pickaxe grade — fast but NOT instant (user call) */
    @Override
    public float getDigSpeed(ItemStack stack, net.minecraft.block.Block block, int meta) {
        return 8.0F;
    }

    /**
     * Chain-dig entry: fires on the CLIENT the moment a break starts (survival
     * long-press and creative instant both hit this). We cancel vanilla and let
     * the server mine — single block when 连锁 is off, the shape otherwise.
     */
    @Override
    public boolean onBlockStartBreak(ItemStack stack, int x, int y, int z, EntityPlayer p) {
        if (p.worldObj.isRemote) {
            wheelchair.WheelchairMod.network.sendToServer(
                    new wheelchair.network.PacketStaffDig(x, y, z));
        }
        return true; // vanilla never breaks it — our server path owns the write
    }

    @Override
    public ItemStack onItemRightClick(ItemStack stack, World world, EntityPlayer p) {
        if (world.isRemote) return stack;
        if (p.isSneaking()) {
            // Shift+right-click into AIR also cycles the mode (onItemUse only fires on a block face)
            cycleMode(p, world);
            return stack;
        }
        // 整地 also fires on right-click into AIR (onItemUse only fires on a block face)
        if (wheelchair.value.StaffProfile.get(world).topMode == 3) {
            landLevel((net.minecraft.entity.player.EntityPlayerMP) p, world);
        }
        return stack;
    }

    /** true when the staff's power-mark gesture owns the right-click — machine
     *  blocks must yield (return false) so ItemStaff.onItemUse can run */
    public static boolean gesturing(EntityPlayer p, World w) {
        ItemStack held = p.getHeldItem();
        if (held == null || held.getItem() != STAFF) return false;
        return w.isRemote ? wheelchair.value.StaffProfile.cTopMode >= 2
                          : wheelchair.value.StaffProfile.get(w).topMode >= 2;
    }

    /** the single mode-cycle write: profile + chat + client mirror push */
    private static void cycleMode(EntityPlayer p, World world) {
        wheelchair.value.StaffProfile prof = wheelchair.value.StaffProfile.get(world);
        prof.topMode = (prof.topMode + 1) % 5;
        prof.markDirty();
        p.addChatMessage(new net.minecraft.util.ChatComponentText(
                "§e手杖模式: " + wheelchair.value.StaffProfile.TOP_MODE_NAMES[prof.topMode]));
        wheelchair.WheelchairMod.network.sendTo(
                new wheelchair.network.PacketStaffCfgSync(prof),
                (net.minecraft.entity.player.EntityPlayerMP) p);
    }

    /**
     * Staff gestures (user call 2026-10-25): Shift+right-click ANYWHERE cycles
     * the top mode 普通 -> 连锁挖矿 -> 设置电力 (chat feedback + name suffix).
     * In 设置电力 mode a plain right-click on an energy machine: unmarked ->
     * mark (direction auto), marked -> toggle 存⇄取; unmark via the energy
     * page [X]. Other modes: right-click does nothing special.
     */
    @Override
    public boolean onItemUse(ItemStack stack, EntityPlayer p, World world, int x, int y, int z,
                             int side, float hx, float hy, float hz) {
        if (world.isRemote) return false; // server owns every write
        wheelchair.value.StaffProfile prof = wheelchair.value.StaffProfile.get(world);
        if (p.isSneaking()) { // mode cycle — any target
            cycleMode(p, world);
            return true;
        }
        if (prof.topMode == 3) { landLevel((net.minecraft.entity.player.EntityPlayerMP) p, world); return true; } // 整地: 右键任意处触发
        if (prof.topMode == 4) { // 加速: 右键方块加入/再点移除
            wheelchair.value.AccelHub hub = wheelchair.value.AccelHub.get();
            if (hub == null) return false;
            int r = hub.staffClickBlock(world, x, y, z, prof.time);
            if (r == 0) return false; // air — nothing to mark
            p.addChatMessage(new net.minecraft.util.ChatComponentText(
                    r == 1 ? "§b已加速标记 " + machineName(world, x, y, z)
                           : "§c已移除加速 " + machineName(world, x, y, z)));
            wheelchair.network.AccelNet.broadcast(hub);
            return true;
        }
        if (prof.topMode != 2) return false; // only 设置电力 marks machines
        wheelchair.value.EnergyMarkHub hub = wheelchair.value.EnergyMarkHub.get();
        if (hub == null) return false;
        int r = hub.staffClick(world, x, y, z);
        if (r == 0) return false; // not an energy machine — vanilla behaviour
        if (r == 1) p.addChatMessage(new net.minecraft.util.ChatComponentText(
                "§a已标记 " + machineName(world, x, y, z) + " (" + dirWord(hub, world, x, y, z) + ")"));
        if (r == 3) p.addChatMessage(new net.minecraft.util.ChatComponentText(
                "§e方向切换: " + dirWord(hub, world, x, y, z)));
        if (r == 4) p.addChatMessage(new net.minecraft.util.ChatComponentText(
                "§c已取消 " + machineName(world, x, y, z)));
        wheelchair.network.EnergyNet.broadcast(hub, world);
        return true;
    }

    /** live mode suffix on the item name (client mirror) — 普通无后缀 */
    @Override
    public String getItemStackDisplayName(ItemStack s) {
        String base = net.minecraft.util.StatCollector.translateToLocal(
                getUnlocalizedName(s) + ".name");
        return base + wheelchair.value.StaffProfile.modeSuffix();
    }

    /** 加速模式右键生物: 单体加速标记 (加入/再点移除);
     *  普通模式(0)右键生物 = 捕捉进设施产线（牧场 D 形态，实体消失、同注册名行 S+1）。
     *  其余模式 vanilla 行为。普通态右键生物无 vanilla 行为，零冲突。 */
    @Override
    public boolean itemInteractionForEntity(ItemStack stack, EntityPlayer p, EntityLivingBase target) {
        if (p.worldObj.isRemote) return false;
        wheelchair.value.StaffProfile prof = wheelchair.value.StaffProfile.get(p.worldObj);
        if (!p.isSneaking() && prof.topMode == 0) {
            wheelchair.value.FacilityLine[] row = new wheelchair.value.FacilityLine[1];
            String err = wheelchair.facility.FacilitySampler.captureEntity(p.worldObj, target, row);
            if (err != null) {
                p.addChatMessage(new net.minecraft.util.ChatComponentText("\u00a7c捕捉失败: " + err));
                return false; // 失败不消耗交互，vanilla 行为照旧
            }
            target.setDead(); // 实体转入虚拟牧场，不产生掉落
            wheelchair.value.FacilityLine l = row[0];
            p.addChatMessage(new net.minecraft.util.ChatComponentText(
                    "\u00a7a已捕捉 " + target.getCommandSenderName() + " -> " + l.subject
                            + " S=" + l.S + "/" + l.cap
                            + (l.tpl.infMilk ? " \u00a7e牛奶\u221e(R3)" : "")));
            return true;
        }
        if (!p.isSneaking() && prof.topMode == 4) {
            wheelchair.value.AccelHub hub = wheelchair.value.AccelHub.get();
            if (hub == null) return false;
            int r = hub.staffClickEntity(p.worldObj, target, prof.time);
            if (r == 0) return false;
            p.addChatMessage(new net.minecraft.util.ChatComponentText(
                    r == 1 ? "§b已加速 " + target.getCommandSenderName()
                           : "§c已移除加速 " + target.getCommandSenderName()));
            wheelchair.network.AccelNet.broadcast(hub);
            return true;
        }
        return false;
    }

    /** 整地 (top mode 3): fill air/water with dirt below the player's feet
     *  down to bedrock inside the home chunk; clear every NBT-free block
     *  above — drops go to storage via the frame-sliced dig task. */
    private static void landLevel(net.minecraft.entity.player.EntityPlayerMP p, World world) {
        // frame-sliced (16 x-slices, one per tick) — no single-tick 65k block scan
        wheelchair.value.StaffDigTask.startLand(p, world);
        p.addChatMessage(new net.minecraft.util.ChatComponentText("§a整地: 开始(分帧执行)"));
    }

    private static String machineName(World w, int x, int y, int z) {
        return w.getBlock(x, y, z).getLocalizedName();
    }

    private static String dirWord(wheelchair.value.EnergyMarkHub hub, World w, int x, int y, int z) {
        wheelchair.value.EnergyMarkHub.Mark m = hub.find(w.provider.dimensionId, x, y, z);
        return m == null ? "" : (m.store ? "\u00a7a存" : "\u00a7c取");
    }
}
