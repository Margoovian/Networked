package dev.networked.common;

import dev.networked.common.protocol.ClaimItemPayload;
import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.ClaimStatus;
import dev.networked.common.protocol.FieldOfViewPayload;
import dev.networked.common.protocol.ServerTickPayload;
import dev.networked.common.protocol.VerdictPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.HandlerThread;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.jetbrains.annotations.Nullable;

/** The protocol shared by the server and client jars. Bundled inside both, and loaded once if both are present. */
@Mod(NetworkedCommon.MOD_ID)
public final class NetworkedCommon {
    public static final String MOD_ID = "networked_common";

    private static final String PROTOCOL_VERSION = "1";

    @Nullable
    private static volatile ServerHooks serverHooks;

    @Nullable
    private static volatile ClientHooks clientHooks;

    public NetworkedCommon(IEventBus modBus) {
        modBus.addListener(NetworkedCommon::registerPayloads);
    }

    /** Call from the server jar's mod constructor. */
    public static void setServerHooks(ServerHooks hooks) {
        serverHooks = hooks;
    }

    /** Call from the client jar's mod constructor. */
    public static void setClientHooks(ClientHooks hooks) {
        clientHooks = hooks;
    }

    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        // Optional: players and servers without the mod can still connect.
        PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION).optional();

        // Claims are answered straight from the network thread, without waiting for a tick. What players see is noted there, too.
        registrar
                .executesOn(HandlerThread.NETWORK)
                .playToServer(ClaimItemPayload.TYPE, ClaimItemPayload.CODEC, NetworkedCommon::handleClaimItem)
                .playToServer(FieldOfViewPayload.TYPE, FieldOfViewPayload.CODEC, NetworkedCommon::handleFieldOfView);

        registrar.playToClient(VerdictPayload.TYPE, VerdictPayload.CODEC, NetworkedCommon::handleVerdict);
        registrar.playToClient(ClaimResultPayload.TYPE, ClaimResultPayload.CODEC, NetworkedCommon::handleClaimResult);
        registrar.playToClient(ServerTickPayload.TYPE, ServerTickPayload.CODEC, NetworkedCommon::handleServerTick);
    }

    private static void handleClaimItem(ClaimItemPayload payload, IPayloadContext context) {
        ServerHooks hooks = serverHooks;

        if (hooks == null) {
            // The client jar alone, in singleplayer or on a server.
            context.reply(new ClaimResultPayload(payload.claimId(), payload.entityId(), ClaimStatus.DISABLED, 0));
        } else if (context.player() instanceof ServerPlayer player) {
            hooks.onClaimItem(player, payload);
        }
    }

    private static void handleFieldOfView(FieldOfViewPayload payload, IPayloadContext context) {
        ServerHooks hooks = serverHooks;

        if (hooks != null && context.player() instanceof ServerPlayer player) {
            hooks.onFieldOfView(player, payload);
        }
    }

    private static void handleVerdict(VerdictPayload payload, IPayloadContext context) {
        ClientHooks hooks = clientHooks;

        if (hooks != null) {
            hooks.onVerdict(payload);
        }
    }

    private static void handleClaimResult(ClaimResultPayload payload, IPayloadContext context) {
        ClientHooks hooks = clientHooks;

        if (hooks != null) {
            hooks.onClaimResult(payload);
        }
    }

    private static void handleServerTick(ServerTickPayload payload, IPayloadContext context) {
        ClientHooks hooks = clientHooks;

        if (hooks != null) {
            hooks.onServerTick(payload);
        }
    }
}
