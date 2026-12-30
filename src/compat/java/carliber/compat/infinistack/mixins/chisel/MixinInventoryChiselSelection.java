package carliber.compat.mixins.chisel;

import team.chisel.inventory.InventoryChiselSelection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import carliber.compat.helper.Configurables;

@Mixin(InventoryChiselSelection.class)
@Pseudo
public abstract class MixinInventoryChiselSelection {

    @Overwrite(remap = false)
    public int func_70297_j_() {
        return Configurables.maxStackSize;
    }

}
