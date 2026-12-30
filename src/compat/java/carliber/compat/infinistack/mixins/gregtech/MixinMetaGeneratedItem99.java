package carliber.compat.mixins.gregtech;

import gregtech.common.items.MetaGeneratedItem99;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Constant;
import carliber.compat.helper.Configurables;

@Mixin(MetaGeneratedItem99.class)
@Pseudo
public abstract class MixinMetaGeneratedItem99 {

    @ModifyConstant(
            method = "getItemStackLimit",
            constant = @Constant(intValue = 64),
            remap = false
    )
    public int replaceItemStackLimit(int original) {
        return Configurables.maxStackSize;
    }

}
