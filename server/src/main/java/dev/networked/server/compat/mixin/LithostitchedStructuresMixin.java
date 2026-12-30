package dev.networked.server.compat.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.networked.server.ServerConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Lithostitched looks up which structure each player is in, and skips those whose chunk is not loaded. But vanilla already says
 * that it is when somebody has asked for it, so after a teleport the server waited until the land was made. Lithostitched looks
 * again a few ticks later.
 */
@Pseudo
@Mixin(targets = "dev.worldgen.lithostitched.impl.worldgen.structure.StructureAttributeHandler", remap = false)
abstract class LithostitchedStructuresMixin {
    @WrapOperation(
            method = "tick",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;isLoaded(Lnet/minecraft/core/BlockPos;)Z"),
            require = 0)
    private static boolean networked$isReallyLoaded(ServerLevel level, BlockPos position, Operation<Boolean> isLoaded) {
        boolean canWait = ServerConfig.HOLD_AT_MISSING_CHUNKS.get();
        int chunkX = SectionPos.blockToSectionCoord(position.getX());
        int chunkZ = SectionPos.blockToSectionCoord(position.getZ());

        return isLoaded.call(level, position) && (!canWait || level.getChunkSource().getChunkNow(chunkX, chunkZ) != null);
    }
}
