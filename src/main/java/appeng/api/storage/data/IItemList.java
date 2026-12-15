package appeng.api.storage.data;

/** API stub — only addStorage is used by the bridge (real interface extends
 *  IItemContainer/Iterable too; omitted members stay absent on the stub, which
 *  only changes what the compiler sees, not the erased descriptors). */
public interface IItemList<StackType extends IAEStack> extends java.lang.Iterable<StackType> {
    void addStorage(StackType option);
    int size();
}
