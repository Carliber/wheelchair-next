package carliber.compat.mixins.galacticraft;

import micdoodle8.mods.galacticraft.core.tile.TileEntityTreasureChest;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import carliber.compat.helper.Configurables;

@Mixin(TileEntityTreasureChest.class)
@Pseudo
public abstract class MixinTileEntityTreasureChest {

    @Overwrite(remap = false)
    public int func_70297_j_() {
        return Configurables.maxStackSize;
    }

}
