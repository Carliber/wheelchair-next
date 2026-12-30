package carliber.compat.mixins.thaumcraft;

import thaumcraft.common.tiles.TileGrate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import carliber.compat.helper.Configurables;

@Mixin(TileGrate.class)
@Pseudo
public abstract class MixinTileGrate {

    @Overwrite(remap = false)
    public int func_70297_j_() {
        return Configurables.maxStackSize;
    }

}
