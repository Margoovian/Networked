package dev.networked.server.compat.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.networked.server.compat.ShipPassenger;
import dev.networked.server.compat.Ships;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Moves players along with their ship once per move of the ship, however often they tick. */
@Mixin(ServerPlayer.class)
abstract class ShipPassengerMixin implements ShipPassenger {
    @Unique
    private long networked$movedAlongWith;

    @WrapMethod(method = "tick")
    private void networked$moveAlongOnce(Operation<Void> tick) {
        long latestMove = Ships.latestMove((ServerPlayer) (Object) this);
        boolean isOnShip = latestMove != 0;
        boolean alreadyMovedAlong = isOnShip && latestMove == this.networked$movedAlongWith;

        Ships.run(alreadyMovedAlong, tick::call);
        this.networked$isInPlace();
    }

    @Override
    public void networked$isInPlace() {
        this.networked$movedAlongWith = Ships.latestMove((ServerPlayer) (Object) this);
    }
}
