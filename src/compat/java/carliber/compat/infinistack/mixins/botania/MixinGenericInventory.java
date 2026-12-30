package carliber.compat.mixins.botania;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import carliber.compat.helper.Configurables;

@Mixin(targets = "vazkii.botania.common.core.helper.InventoryHelper$GenericInventory")
@Pseudo
public abstract class MixinGenericInventory {

    @Overwrite(remap = false)
    public int func_70297_j_() {
        return Configurables.maxStackSize;
    }

}
