package dev.networked.client;

import dev.networked.client.mixin.GameRendererInvoker;
import dev.networked.common.protocol.FieldOfViewPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraftforge.event.TickEvent;
import org.jetbrains.annotations.Nullable;

/** Tells the server how much the player sees at once. Client main thread only. */
final class FieldOfView {
    /** In degrees. Sprinting and flying change the field of view all the time, and less than this makes no difference. */
    private static final float WORTH_TELLING = 5;

    @Nullable
    private static ClientPacketListener toldTo;

    private static float toldWidth;
    private static float toldHeight;

    private FieldOfView() {}

    static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        ClientPacketListener connection = minecraft.getConnection();

        if (connection == null) {
            toldTo = null;
            return;
        }

        GameRenderer renderer = minecraft.gameRenderer;
        float height = (float) ((GameRendererInvoker) renderer).networked$getFov(renderer.getMainCamera(), 1, true);
        float width = width(height, (double) minecraft.getWindow().getWidth() / minecraft.getWindow().getHeight());

        boolean isKnown = connection == toldTo && Math.abs(width - toldWidth) < WORTH_TELLING && Math.abs(height - toldHeight) < WORTH_TELLING;

        // In a minimized window, it is not a number.
        if (isKnown || !(height > 0 && width > 0) || !FieldOfViewPayload.CHANNEL.isKnownToServer()) {
            return;
        }

        FieldOfViewPayload.CHANNEL.sendToServer(new FieldOfViewPayload(width, height));
        toldTo = connection;
        toldWidth = width;
        toldHeight = height;
    }

    private static float width(float height, double aspectRatio) {
        return (float) Math.toDegrees(2 * Math.atan(Math.tan(Math.toRadians(height / 2)) * aspectRatio));
    }
}
