package appeng.api.storage;

/** API stub — the two create* members the bridge uses. */
public interface IStorageHelper {
    appeng.api.storage.data.IAEItemStack createItemStack(net.minecraft.item.ItemStack is);
    appeng.api.storage.data.IItemList<appeng.api.storage.data.IAEItemStack> createItemList();
}
