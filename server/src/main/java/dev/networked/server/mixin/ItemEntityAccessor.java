package dev.networked.server.mixin;

import java.util.UUID;
import net.minecraft.world.entity.item.ItemEntity;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Opens up for whom a dropped item is. */
@Mixin(ItemEntity.class)
public interface ItemEntityAccessor {
    /** The only player who may pick it up, or null for anyone. */
    @Nullable
    @Accessor("target")
    UUID networked$getTarget();
}
