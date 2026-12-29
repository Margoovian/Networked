package dev.networked.common;

import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.ServerTickPayload;
import dev.networked.common.protocol.VerdictPayload;

/** Implemented by the client jar. Called on the client's main thread. */
public interface ClientHooks {
    void onVerdict(VerdictPayload payload);

    void onClaimResult(ClaimResultPayload payload);

    void onServerTick(ServerTickPayload payload);
}
