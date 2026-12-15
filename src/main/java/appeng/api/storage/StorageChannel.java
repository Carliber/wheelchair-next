package appeng.api.storage;

/** API stub — signatures verbatim from javap (public field type included). */
public enum StorageChannel {
    ITEMS(appeng.api.storage.data.IAEItemStack.class),
    FLUIDS(appeng.api.storage.data.IAEItemStack.class);

    public final java.lang.Class<? extends appeng.api.storage.data.IAEStack> type;

    private StorageChannel(java.lang.Class<? extends appeng.api.storage.data.IAEStack> type) {
        this.type = type;
    }
}
