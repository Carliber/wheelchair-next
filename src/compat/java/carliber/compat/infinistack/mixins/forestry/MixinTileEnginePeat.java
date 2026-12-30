package carliber.compat.mixins.forestry;

import carliber.compat.helper.Configurables;
import forestry.energy.tiles.TileEnginePeat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Constant;

@Mixin(TileEnginePeat.class)
@Pseudo
public abstract class MixinTileEnginePeat {

    @ModifyConstant(
            method = "getFreeWasteSlot",
            constant = @Constant(intValue = 64),
            remap = false
    )
    private int modifyDefaultStackLimit(int original) {
        return Configurables.maxStackSize;
    }

}
