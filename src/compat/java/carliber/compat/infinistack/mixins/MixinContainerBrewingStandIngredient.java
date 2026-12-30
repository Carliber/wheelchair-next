package carliber.compat.mixins;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import carliber.compat.helper.Configurables;

@Mixin(targets = "net.minecraft.inventory.ContainerBrewingStand$Ingredient")
public abstract class MixinContainerBrewingStandIngredient {

    @Overwrite
    public int getSlotStackLimit()
    {
        return Configurables.maxStackSize;
    }

}
