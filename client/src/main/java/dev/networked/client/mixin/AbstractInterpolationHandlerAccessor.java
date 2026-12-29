package dev.networked.client.mixin;

import net.minecraft.world.entity.AbstractInterpolationHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Gives access to how many client ticks an entity takes to its next place. */
@Mixin(AbstractInterpolationHandler.class)
public interface AbstractInterpolationHandlerAccessor {
    @Accessor("interpolationSteps")
    int networked$steps();

    @Accessor("interpolationSteps")
    void networked$setSteps(int steps);
}
