package dev.bcp.common;

import dev.bcp.common.protocol.ClaimResultPayload;
import dev.bcp.common.protocol.VerdictPayload;

/** Implemented by the client jar. Called on the client's main thread. */
public interface ClientHooks {
    void onVerdict(VerdictPayload payload);

    void onClaimResult(ClaimResultPayload payload);
}
