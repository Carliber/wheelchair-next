package wheelchair.ae;

import java.lang.reflect.Field;

import appeng.api.storage.ICellHandler;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.IMEInventoryHandler;
import appeng.api.storage.ISaveProvider;
import appeng.api.storage.StorageChannel;
import net.minecraft.item.ItemStack;
import net.minecraft.util.IIcon;
import wheelchair.item.ItemAeCell;

/**
 * AE2 cell handler for the bridge cell. Registered from AeCompat.init() only
 * when AE2 is present. Top textures borrow AE2's own chest/drive cell icons
 * (same trick ae2thing uses) via reflection so the stubs stay off the client path.
 */
public final class WheelchairCellHandler implements ICellHandler {

    public boolean isCell(ItemStack is) {
        return is != null && is.getItem() instanceof ItemAeCell;
    }

    public IMEInventoryHandler getCellInventory(ItemStack is, ISaveProvider save, StorageChannel channel) {
        if (channel != StorageChannel.ITEMS) return null;
        return new WheelchairCellInventory();
    }

    public IIcon getTopTexture_Light() {
        return aeIcon("BlockMEChestItems_Light");
    }

    public IIcon getTopTexture_Medium() {
        return aeIcon("BlockMEChestItems_Medium");
    }

    public IIcon getTopTexture_Dark() {
        return aeIcon("BlockMEChestItems_Dark");
    }

    private static IIcon aeIcon(String fieldName) {
        try {
            Class<?> textures = Class.forName("appeng.client.texture.ExtraBlockTextures");
            Field f = textures.getField(fieldName);
            Object holder = f.get(null);
            return (IIcon) holder.getClass().getMethod("getIcon").invoke(holder);
        } catch (Throwable t) {
            return null; // drive rendering may look odd, storage still works
        }
    }

    public void openChestGui(net.minecraft.entity.player.EntityPlayer player,
            appeng.api.implementations.tiles.IChestOrDrive chest, ICellHandler handler,
            IMEInventoryHandler inv, ItemStack is, StorageChannel channel) {
        // default drive behaviour is fine; nothing to add
    }

    public int getStatusForCell(ItemStack is, IMEInventory handler) {
        return 1; // online (green)
    }

    public double cellIdleDrain(ItemStack is, IMEInventory handler) {
        return 0.0; // no idle power — the backend is not a real cell
    }
}
