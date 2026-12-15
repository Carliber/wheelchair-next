package appeng.api.storage;

/** API stub — signatures verbatim from javap. */
public interface ICellRegistry {
    void addCellHandler(ICellHandler handler);
    boolean isCellHandled(net.minecraft.item.ItemStack is);
    ICellHandler getHandler(net.minecraft.item.ItemStack is);
    IMEInventoryHandler getCellInventory(net.minecraft.item.ItemStack is,
            ISaveProvider save, StorageChannel channel);
}
