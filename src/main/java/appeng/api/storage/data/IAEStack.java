package appeng.api.storage.data;

/** API stub — only the members the wheelchair AE bridge calls; runtime class is AE2's.
 *  Generic signature mirrors the real interface so erased descriptors match. */
public interface IAEStack<StackType extends IAEStack> {
    long getStackSize();
    StackType setStackSize(long size);
    StackType copy();
}
