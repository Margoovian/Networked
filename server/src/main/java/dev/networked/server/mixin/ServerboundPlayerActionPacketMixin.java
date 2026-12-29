package dev.networked.server.mixin;

import dev.networked.server.clock.Timestamped;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Gives digging packets a place to remember when they arrived. */
@Mixin(ServerboundPlayerActionPacket.class)
abstract class ServerboundPlayerActionPacketMixin implements Timestamped {
    @Unique
    private boolean networked$arrived;

    @Unique
    private long networked$arrivalNanos;

    @Override
    public void networked$markArrival(long nanos) {
        if (!this.networked$arrived) {
            this.networked$arrived = true;
            this.networked$arrivalNanos = nanos;
        }
    }

    @Override
    public long networked$arrivalNanos() {
        return this.networked$arrivalNanos;
    }
}
