package carliber.compat.mixins.compactstorage;

import carliber.compat.helper.Configurables;
import com.tattyseal.compactstorage.tileentity.TileEntityChestBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Overwrite;

@Mixin(TileEntityChestBuilder.class)
@Pseudo
public abstract class MixinTileEntityChestBuilder {

    @Overwrite(remap = false)
    public int func_70297_j_() {
        return Configurables.maxStackSize;
    }

}
