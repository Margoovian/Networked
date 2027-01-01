package dev.networked.common.protocol;

import dev.networked.common.NetworkedCommon;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/** Client to server: how much the player sees at once, in degrees, so that the server can load that first. */
public record FieldOfViewPayload(float width, float height) {
    private static final ResourceLocation ID = new ResourceLocation(NetworkedCommon.MOD_ID, "field_of_view");

    public static final MessageChannel<FieldOfViewPayload> CHANNEL =
            new MessageChannel<>(ID, FieldOfViewPayload.class, FieldOfViewPayload::write, FieldOfViewPayload::read);

    private void write(FriendlyByteBuf buffer) {
        buffer.writeFloat(this.width);
        buffer.writeFloat(this.height);
    }

    private static FieldOfViewPayload read(FriendlyByteBuf buffer) {
        return new FieldOfViewPayload(buffer.readFloat(), buffer.readFloat());
    }
}
