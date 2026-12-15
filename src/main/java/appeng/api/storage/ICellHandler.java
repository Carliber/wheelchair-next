package appeng.api.storage;

/** API stub — signatures verbatim from javap. */
public interface ICellHandler {
    boolean isCell(net.minecraft.item.ItemStack is);
    IMEInventoryHandler getCellInventory(net.minecraft.item.ItemStack is,
            ISaveProvider save, StorageChannel channel);
    net.minecraft.util.IIcon getTopTexture_Light();
    net.minecraft.util.IIcon getTopTexture_Medium();
    net.minecraft.util.IIcon getTopTexture_Dark();
    void openChestGui(net.minecraft.entity.player.EntityPlayer player,
            appeng.api.implementations.tiles.IChestOrDrive chest, ICellHandler handler,
            IMEInventoryHandler inv, net.minecraft.item.ItemStack is, StorageChannel channel);
    int getStatusForCell(net.minecraft.item.ItemStack is, IMEInventory handler);
    double cellIdleDrain(net.minecraft.item.ItemStack is, IMEInventory handler);
}
