package carliber.compat.mixins;

import codechicken.lib.inventory.InventoryNBT;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import carliber.compat.helper.Configurables;

@Mixin(InventoryNBT.class)
@Pseudo
public abstract class MixinCCLInventoryNBT {

    @Overwrite(remap = false)
    public int func_70297_j_() {
        return Configurables.maxStackSize;
    }

}
