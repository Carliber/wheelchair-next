package wheelchair.ae;

import appeng.api.config.AccessRestriction;
import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.storage.IMEInventoryHandler;
import appeng.api.storage.StorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import wheelchair.value.StorageData;

/**
 * The AE2-facing inventory of the bridge cell: reads and writes the wheelchair
 * StorageData of the overworld.
 *
 *  - inject  -> StorageData.deposit (real deposit path; INF saturation intact)
 *  - extract -> StorageData.withdraw (real withdrawal path; INF never drains)
 *  - available -> counts mapped to IAEItemStack; INF -> Long.MAX/2, because AE2
 *    sums stack sizes itself (MEInventoryHandler ladd) and Long.MAX_VALUE + n
 *    wraps negative — half the range leaves headroom for any int-sized op.
 */
public final class WheelchairCellInventory implements IMEInventoryHandler<IAEItemStack> {

    private final World world;

    public WheelchairCellInventory() {
        this.world = MinecraftServer.getServer().worldServers[0];
    }

    private StorageData storage() {
        return StorageData.get(world);
    }

    public IAEItemStack injectItems(IAEItemStack input, Actionable type, BaseActionSource src) {
        if (input == null || input.getStackSize() <= 0) return null;
        if (type == Actionable.SIMULATE) return null; // can always take everything
        ItemStack proto = input.getItemStack();
        if (proto == null) return null;
        StorageData st = storage();
        long left = input.getStackSize();
        while (left > 0) {
            int chunk = (int) Math.min(left, Integer.MAX_VALUE);
            ItemStack one = proto.copy();
            one.stackSize = chunk;
            String err = st.deposit(one);
            if (err != null) break; // NBT over budget etc: stop, hand back the rest
            left -= chunk;
        }
        if (left <= 0) return null;
        IAEItemStack rest = input.copy();
        rest.setStackSize(left);
        return rest;
    }

    public IAEItemStack extractItems(IAEItemStack request, Actionable type, BaseActionSource src) {
        if (request == null || request.getStackSize() <= 0) return null;
        ItemStack proto = request.getItemStack();
        if (proto == null) return null;
        StorageData st = storage();
        String uid = StorageData.uidOf(proto);
        long have = st.count(uid);
        if (have <= 0) return null;
        if (type == Actionable.SIMULATE) {
            long out = Math.min(have, request.getStackSize());
            IAEItemStack sim = request.copy();
            sim.setStackSize(out);
            return sim;
        }
        long got = st.withdraw(uid, request.getStackSize());
        if (got <= 0) return null;
        IAEItemStack out = request.copy();
        out.setStackSize(got);
        return out;
    }

    public IItemList<IAEItemStack> getAvailableItems(IItemList<IAEItemStack> out) {
        StorageData st = storage();
        if (st == null) return out;
        java.util.Map.Entry<String, Long>[] entries =
                st.counts.entrySet().toArray(new java.util.Map.Entry[st.counts.size()]);
        for (int i = 0; i < entries.length; i++) {
            long c = entries[i].getValue().longValue();
            if (c <= 0) continue;
            if (c == StorageData.INF) c = Long.MAX_VALUE / 2;
            ItemStack proto = st.protoOf(entries[i].getKey());
            if (proto == null) continue;
            IAEItemStack s = appeng.api.AEApi.instance().storage().createItemStack(proto);
            if (s == null) continue;
            s.setStackSize(c);
            out.addStorage(s);
        }
        return out;
    }

    public StorageChannel getChannel() {
        return StorageChannel.ITEMS;
    }

    public AccessRestriction getAccess() {
        return AccessRestriction.READ_WRITE;
    }

    public boolean isPrioritized(IAEItemStack input) {
        return false;
    }

    public boolean canAccept(IAEItemStack input) {
        return true;
    }

    public int getPriority() {
        return 0;
    }

    public int getSlot() {
        return 1;
    }

    public boolean validForPass(int pass) {
        return true;
    }
}
