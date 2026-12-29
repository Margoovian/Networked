package dev.networked.selftest;

import dev.networked.common.protocol.ClaimItemPayload;
import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.ClaimStatus;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket;
import org.jetbrains.annotations.Nullable;

/** Writes claims and reads the answers as they are in the packets, like the client on the other end. */
final class ClaimPackets {
    /** Forge begins every message with its number in the channel. Ours have a channel each. */
    private static final int ONLY_MESSAGE = 0;

    private ClaimPackets() {}

    static Packet<?> claim(ClaimItemPayload claim) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeByte(ONLY_MESSAGE);
        buffer.writeVarInt(claim.claimId());
        buffer.writeVarInt(claim.entityId());

        return new ServerboundCustomPayloadPacket(ClaimItemPayload.CHANNEL.id(), buffer);
    }

    /** Null if the packet is something else. */
    @Nullable
    static ClaimResultPayload result(Object packet) {
        boolean isResult = packet instanceof ClientboundCustomPayloadPacket custom && custom.getIdentifier().equals(ClaimResultPayload.CHANNEL.id());

        if (!isResult) {
            return null;
        }

        FriendlyByteBuf buffer = ((ClientboundCustomPayloadPacket) packet).getData();
        buffer.readByte();

        return new ClaimResultPayload(buffer.readVarInt(), buffer.readVarInt(), buffer.readEnum(ClaimStatus.class), buffer.readVarInt());
    }
}
