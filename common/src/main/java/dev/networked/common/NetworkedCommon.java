package dev.networked.common;

import dev.networked.common.protocol.ClaimItemPayload;
import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.ClaimStatus;
import dev.networked.common.protocol.FieldOfViewPayload;
import dev.networked.common.protocol.ServerTickPayload;
import dev.networked.common.protocol.VerdictPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.Nullable;

/** The protocol shared by the server and client jars. Bundled inside both, and loaded once if both are present. */
@Mod(NetworkedCommon.MOD_ID)
public final class NetworkedCommon {
    public static final String MOD_ID = "networked_common";

    @Nullable
    private static volatile ServerHooks serverHooks;

    @Nullable
    private static volatile ClientHooks clientHooks;

    public NetworkedCommon() {
        ClaimItemPayload.CHANNEL.handleOnServer(NetworkedCommon::handleClaimItem);
        FieldOfViewPayload.CHANNEL.handleOnServer(NetworkedCommon::handleFieldOfView);

        VerdictPayload.CHANNEL.handleOnClient(NetworkedCommon::handleVerdict);
        ClaimResultPayload.CHANNEL.handleOnClient(NetworkedCommon::handleClaimResult);
        ServerTickPayload.CHANNEL.handleOnClient(NetworkedCommon::handleServerTick);
    }

    /** Call from the server jar's mod constructor. */
    public static void setServerHooks(ServerHooks hooks) {
        serverHooks = hooks;
    }

    /** Call from the client jar's mod constructor. */
    public static void setClientHooks(ClientHooks hooks) {
        clientHooks = hooks;
    }

    private static void handleClaimItem(ServerPlayer player, ClaimItemPayload payload) {
        ServerHooks hooks = serverHooks;

        if (hooks == null) {
            // The client jar alone, in singleplayer or on a server.
            ClaimResultPayload.CHANNEL.sendTo(player, new ClaimResultPayload(payload.claimId(), payload.entityId(), ClaimStatus.DISABLED, 0));
        } else {
            hooks.onClaimItem(player, payload);
        }
    }

    private static void handleFieldOfView(ServerPlayer player, FieldOfViewPayload payload) {
        ServerHooks hooks = serverHooks;

        if (hooks != null) {
            hooks.onFieldOfView(player, payload);
        }
    }

    private static void handleVerdict(VerdictPayload payload) {
        ClientHooks hooks = clientHooks;

        if (hooks != null) {
            hooks.onVerdict(payload);
        }
    }

    private static void handleClaimResult(ClaimResultPayload payload) {
        ClientHooks hooks = clientHooks;

        if (hooks != null) {
            hooks.onClaimResult(payload);
        }
    }

    private static void handleServerTick(ServerTickPayload payload) {
        ClientHooks hooks = clientHooks;

        if (hooks != null) {
            hooks.onServerTick(payload);
        }
    }
}
