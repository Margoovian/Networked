package dev.bcp.server.compat.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.bcp.server.compat.ShipPassenger;
import dev.bcp.server.compat.Ships;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Moves players along with their ship once per move of the ship, however often they tick. */
@Mixin(ServerPlayer.class)
abstract class ShipPassengerMixin implements ShipPassenger {
    @Unique
    private long bcp$movedAlongWith;

    @WrapMethod(method = "tick")
    private void bcp$moveAlongOnce(Operation<Void> tick) {
        long move = Ships.latestMove((ServerPlayer) (Object) this);
        Ships.run(move != 0 && move == this.bcp$movedAlongWith, tick::call);
        this.bcp$isInPlace();
    }

    @Override
    public void bcp$isInPlace() {
        this.bcp$movedAlongWith = Ships.latestMove((ServerPlayer) (Object) this);
    }
}
