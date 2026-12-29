package dev.networked.selftest;

import java.nio.file.Files;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** The second player. Joins the host's world and leaves when the host closes it. */
final class RaceGuest {
    private boolean started;
    private boolean connecting;
    private boolean joined;
    private boolean stopping;

    RaceGuest() {
        RaceProcess.startWatchdog();
    }

    @SubscribeEvent
    void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();

        if (!this.started) {
            this.started = true;
            RaceProcess.quiet(minecraft);
            RaceProcess.LOGGER.info("NETWORKED_RACE guest has the server mod: {}", ModList.get().isLoaded("networked_server"));
        }

        if (this.stopping) {
            return;
        }

        if (minecraft.player != null) {
            this.joined = true;
            RaceProcess.keepChatOpen(minecraft);
        } else if (this.joined || minecraft.gui.screen() instanceof DisconnectedScreen) {
            this.stopping = true;
            RaceProcess.LOGGER.info("NETWORKED_RACE guest is leaving{}", this.joined ? "" : ". FAIL: it never joined");
            RaceProcess.stop(minecraft, !this.joined);
        } else if (!this.connecting && RaceProcess.atTitle(minecraft) && Files.exists(RaceProcess.HOST_READY)) {
            this.connecting = true;
            connectToHost(minecraft);
        }
    }

    private static void connectToHost(Minecraft minecraft) {
        String address = RaceProcess.ADDRESS + ":" + RaceProcess.PORT;
        ServerAddress parsedAddress = ServerAddress.parseString(address);
        ServerData server = new ServerData("Networked race", address, ServerData.Type.OTHER);

        ConnectScreen.startConnecting(minecraft.gui.screen(), minecraft, parsedAddress, server, false, null);
    }
}
