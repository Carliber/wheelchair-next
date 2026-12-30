package carliber.compat.mixins.galacticraft;

import micdoodle8.mods.galacticraft.core.inventory.InventoryBuggyBench;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import carliber.compat.helper.Configurables;

@Mixin(InventoryBuggyBench.class)
@Pseudo
public abstract class MixinInventoryBuggyBench {

    @Overwrite(remap = false)
    public int func_70297_j_() {
        return Configurables.maxStackSize;
    }

}
