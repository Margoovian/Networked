package dev.networked.selftest;

import java.util.function.Consumer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Stands in for any other mod's packet: handled on the server thread in the usual way, and answered. */
record EchoPayload() {
    static final EchoPayload INSTANCE = new EchoPayload();

    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("networkedselftest", "echo"),
            () -> VERSION,
            NetworkRegistry.acceptMissingOr(VERSION),
            NetworkRegistry.acceptMissingOr(VERSION));

    /** Client thread. */
    static boolean answered;

    static Consumer<StageReport> onReport = report -> {};

    static void register() {
        CHANNEL.messageBuilder(StageRequest.class, 0)
                .encoder(StageRequest::write)
                .decoder(StageRequest::read)
                .consumerMainThread((request, context) -> ActionStage.get().onRequest(context.get().getSender(), request))
                .add();

        CHANNEL.messageBuilder(StageReport.class, 1)
                .encoder(StageReport::write)
                .decoder(StageReport::read)
                .consumerMainThread((report, context) -> onReport.accept(report))
                .add();

        CHANNEL.messageBuilder(EchoPayload.class, 2)
                .encoder(EchoPayload::write)
                .decoder(buffer -> INSTANCE)
                .consumerMainThread((echo, context) -> onEcho(context.get()))
                .add();
    }

    private static void onEcho(NetworkEvent.Context context) {
        if (context.getDirection().getReceptionSide().isServer()) {
            CHANNEL.reply(INSTANCE, context);
        } else {
            answered = true;
        }
    }

    static void sendToServer(Object message) {
        CHANNEL.sendToServer(message);
    }

    static void sendToPlayer(ServerPlayer player, Object message) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), message);
    }

    private void write(FriendlyByteBuf buffer) {}
}
