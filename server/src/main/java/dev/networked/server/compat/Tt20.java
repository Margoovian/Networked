package dev.networked.server.compat;

import com.mojang.logging.LogUtils;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import org.slf4j.Logger;

/**
 * TT20 makes timers shorter when the TPS is low. Networked gives players their missing ticks instead, so with both, players
 * would eat, shoot and mine several times too fast. During a player's time, TT20 is therefore told that the TPS is fine.
 * Everything else that TT20 speeds up, such as fluids, crops and mobs, stays as it is.
 */
public final class Tt20 {
    public static final String MOD_ID = "tt20";
    private static final Logger LOGGER = LogUtils.getLogger();

    /** How many hooks there are, each in one of the methods that {@link #callHookedMethods} calls. */
    private static final int HOOKS = 2;

    private static volatile boolean compatible = true;
    private static int hooksReached;

    private Tt20() {}

    public static boolean isLoaded() {
        return ModList.get().isLoaded(MOD_ID);
    }

    /** False if this version of TT20 cannot be told. Then it keeps the timers, and Networked leaves them alone. */
    public static boolean isCompatible() {
        return compatible;
    }

    /** Called by each hook, so that {@link #onServerStarting} can tell whether they are in place. */
    public static void hookReached() {
        hooksReached++;
    }

    @SubscribeEvent
    public static void onServerStarting(ServerAboutToStartEvent event) {
        if (!isLoaded()) {
            return;
        }

        hooksReached = 0;

        try {
            callHookedMethods();
        } catch (ReflectiveOperationException exception) {
            LOGGER.warn("Could not find TT20's TPS calculator", exception);
        }

        compatible = hooksReached == HOOKS;

        if (compatible) {
            LOGGER.info("TT20 found. Networked keeps the time of players, and TT20 that of the world.");
        } else {
            LOGGER.warn(
                    "This version of TT20 is not supported. It keeps the time of players, so realTimePlayers and realTimeMining are off.");
        }
    }

    private static void callHookedMethods() throws ReflectiveOperationException {
        Object calculator = Class.forName("net.snackbag.tt20.TT20").getField("TPS_CALCULATOR").get(null);
        calculator.getClass().getMethod("getMostAccurateTPS").invoke(calculator);
        calculator.getClass().getMethod("applicableMissedTicks").invoke(calculator);
    }
}
