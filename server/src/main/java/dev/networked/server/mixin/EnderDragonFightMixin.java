package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.networked.server.ServerConfig;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.end.EnderDragonFight;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The dragon fight only asks whether its chunks are loaded, but vanilla waits until they are when somebody enters the End. */
@Mixin(EnderDragonFight.class)
abstract class EnderDragonFightMixin {
    @WrapOperation(
            method = "isArenaLoaded",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/level/ServerLevel;getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;"))
    private ChunkAccess networked$lookWithoutWaiting(ServerLevel level, int chunkX, int chunkZ, ChunkStatus status, boolean load, Operation<ChunkAccess> getChunk) {
        if (ServerConfig.HOLD_AT_MISSING_CHUNKS.get()) {
            return level.getChunkSource().getChunkNow(chunkX, chunkZ);
        }

        return getChunk.call(level, chunkX, chunkZ, status, load);
    }
}
