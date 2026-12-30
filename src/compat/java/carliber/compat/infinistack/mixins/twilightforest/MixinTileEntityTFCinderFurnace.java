package carliber.compat.mixins.twilightforest;

import twilightforest.tileentity.TileEntityTFCinderFurnace;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import carliber.compat.helper.Configurables;

@Mixin(TileEntityTFCinderFurnace.class)
@Pseudo
public abstract class MixinTileEntityTFCinderFurnace {

    @Overwrite(remap = false)
    public int func_70297_j_() {
        return Configurables.maxStackSize;
    }

}
