package dev.networked.common;

import dev.networked.common.protocol.ClaimItemPayload;
import dev.networked.common.protocol.FieldOfViewPayload;
import net.minecraft.server.level.ServerPlayer;

/** Implemented by the server jar. Everything is called on the <strong>network thread</strong> and must not touch the world. */
public interface ServerHooks {
    void onClaimItem(ServerPlayer player, ClaimItemPayload claim);

    void onFieldOfView(ServerPlayer player, FieldOfViewPayload fieldOfView);
}
