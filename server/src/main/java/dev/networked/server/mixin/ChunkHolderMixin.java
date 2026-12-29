package dev.networked.server.mixin;

import dev.networked.server.lane.Results;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelHeightAccessor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Reports every block change that clients have to be told about.
 *
 * <p>Here and not in {@code ServerChunkCache}, because mods with chunks of their own go around that.
 */
@Mixin(ChunkHolder.class)
abstract class ChunkHolderMixin {
    @Shadow
    @Final
    private LevelHeightAccessor levelHeightAccessor;

    @Inject(method = "blockChanged", at = @At("HEAD"))
    private void networked$noteChange(BlockPos position, CallbackInfoReturnable<Boolean> callback) {
        if (this.levelHeightAccessor instanceof ServerLevel level) {
            Results.onBlockChanged(level, (ChunkHolder) (Object) this);
        }
    }
}
