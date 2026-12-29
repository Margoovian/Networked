package dev.networked.common;

import dev.networked.common.protocol.ClaimItemPayload;
import net.minecraft.server.level.ServerPlayer;

/** Implemented by the server jar. */
public interface ServerHooks {
    /** Called on the <strong>network thread</strong>. Must not touch the world. */
    void onClaimItem(ServerPlayer player, ClaimItemPayload claim);
}
