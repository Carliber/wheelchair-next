package carliber.compat.mixins.harvestcraft;

import com.pam.harvestcraft.SlotPamFishTrap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import carliber.compat.helper.Configurables;

@Mixin(SlotPamFishTrap.class)
@Pseudo
public abstract class MixinSlotPamFishTrap {

    @Overwrite(remap = false)
    public int func_75219_a() {
        return Configurables.maxStackSize;
    }

}
