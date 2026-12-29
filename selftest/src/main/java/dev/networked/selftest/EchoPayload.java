package dev.networked.selftest;

import io.netty.buffer.ByteBuf;
import java.util.function.Consumer;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Stands in for any other mod's packet: handled on the server thread in the usual way, and answered. */
record EchoPayload() implements CustomPacketPayload {
    static final EchoPayload INSTANCE = new EchoPayload();

    private static final Type<EchoPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("networkedselftest", "echo"));
    private static final StreamCodec<ByteBuf, EchoPayload> CODEC = StreamCodec.unit(INSTANCE);

    /** Client thread. */
    static boolean answered;

    static Consumer<StageReport> onReport = report -> {};

    static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();

        registrar.playToServer(StageRequest.TYPE, StageRequest.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) {
                ActionStage.get().onRequest(player, payload);
            }
        });

        registrar.playToClient(StageReport.TYPE, StageReport.CODEC, (payload, context) -> onReport.accept(payload));

        registrar.playBidirectional(TYPE, CODEC, (payload, context) -> {
            if (context.flow().isServerbound()) {
                context.reply(INSTANCE);
            } else {
                answered = true;
            }
        });
    }

    @Override
    public Type<EchoPayload> type() {
        return TYPE;
    }
}
