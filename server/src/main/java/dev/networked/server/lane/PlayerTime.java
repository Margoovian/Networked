package dev.networked.server.lane;

import dev.networked.server.ServerConfig;
import dev.networked.server.compat.Tt20;
import org.jetbrains.annotations.Nullable;

/** Tells whether the running code belongs to a player, whose time is kept at normal speed by {@link PlayerTicks}. */
public final class PlayerTime {
    /** The server thread while it does something for a player. */
    @Nullable
    private static volatile Thread inside;

    private PlayerTime() {}

    public static boolean isOn() {
        return ServerConfig.REAL_TIME_PLAYERS.get() && Tt20.isCompatible();
    }

    /** True if nothing else may speed up the timers used right now, because they already run at normal speed. */
    public static boolean isNow() {
        return inside == Thread.currentThread() && isOn();
    }

    /** Server thread. */
    public static void run(Runnable work) {
        Thread outer = inside;
        inside = Thread.currentThread();

        try {
            work.run();
        } finally {
            inside = outer;
        }
    }
}
