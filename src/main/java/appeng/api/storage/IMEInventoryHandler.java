package appeng.api.storage;

/** API stub — the 6 abstract members of the real interface (getSticky and
 *  isAutoCraftingInventory have defaults there and stay off the stub). */
public interface IMEInventoryHandler<StackType extends appeng.api.storage.data.IAEStack>
        extends IMEInventory<StackType> {
    appeng.api.config.AccessRestriction getAccess();
    boolean isPrioritized(StackType input);
    boolean canAccept(StackType input);
    int getPriority();
    int getSlot();
    boolean validForPass(int pass);
}
