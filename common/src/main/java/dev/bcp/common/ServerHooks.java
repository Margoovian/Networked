package dev.bcp.common;

import dev.bcp.common.protocol.ClaimItemPayload;
import net.minecraft.server.level.ServerPlayer;

/** Implemented by the server jar. */
public interface ServerHooks {
    /** Called on the <strong>network thread</strong>. Must not touch the world. */
    void onClaimItem(ServerPlayer player, ClaimItemPayload claim);
}
