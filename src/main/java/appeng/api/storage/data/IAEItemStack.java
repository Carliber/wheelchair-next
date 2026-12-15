package appeng.api.storage.data;

/** API stub — only the members the wheelchair AE bridge calls. */
public interface IAEItemStack extends IAEStack<IAEItemStack> {
    net.minecraft.item.ItemStack getItemStack();
    IAEItemStack copy();
}
