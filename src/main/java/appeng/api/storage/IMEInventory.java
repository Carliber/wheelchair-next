package appeng.api.storage;

/** API stub — signatures verbatim from javap. */
public interface IMEInventory<StackType extends appeng.api.storage.data.IAEStack> {
    StackType injectItems(StackType input, appeng.api.config.Actionable type,
            appeng.api.networking.security.BaseActionSource src);
    StackType extractItems(StackType request, appeng.api.config.Actionable type,
            appeng.api.networking.security.BaseActionSource src);
    appeng.api.storage.data.IItemList<StackType> getAvailableItems(
            appeng.api.storage.data.IItemList<StackType> out);
    StorageChannel getChannel();
}
