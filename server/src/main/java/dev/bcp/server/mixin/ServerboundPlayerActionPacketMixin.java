package dev.bcp.server.mixin;

import dev.bcp.server.clock.Timestamped;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ServerboundPlayerActionPacket.class)
abstract class ServerboundPlayerActionPacketMixin implements Timestamped {
    @Unique
    private boolean bcp$arrived;
    @Unique
    private long bcp$arrivalNanos;

    @Override
    public void bcp$markArrival(long nanos) {
        if (!this.bcp$arrived) {
            this.bcp$arrived = true;
            this.bcp$arrivalNanos = nanos;
        }
    }

    @Override
    public long bcp$arrivalNanos() {
        return this.bcp$arrivalNanos;
    }
}
