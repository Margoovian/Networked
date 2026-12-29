package dev.networked.server.compat;

import com.mojang.logging.LogUtils;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/** FTB Ultimine breaks a whole vein if its key is held at the moment the server breaks the first block. */
public final class Ultimine {
    private static final Logger LOGGER = LogUtils.getLogger();
    @Nullable
    private static final Access ACCESS = Access.find();

    private record Access(MethodHandle playerData, MethodHandle isPressed, MethodHandle setPressed) {
        @Nullable
        static Access find() {
            if (!ModList.get().isLoaded("ftbultimine")) {
                return null;
            }
            try {
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                Class<?> mod = Class.forName("dev.ftb.mods.ftbultimine.FTBUltimine");
                Class<?> data = Class.forName("dev.ftb.mods.ftbultimine.FTBUltiminePlayerData");
                Object instance = mod.getMethod("getInstance").invoke(null);
                return new Access(
                        lookup.findVirtual(mod, "getOrCreatePlayerData", MethodType.methodType(data, Player.class)).bindTo(instance)
                                .asType(MethodType.methodType(Object.class, Player.class)),
                        lookup.findVirtual(data, "isPressed", MethodType.methodType(boolean.class)).asType(MethodType.methodType(boolean.class, Object.class)),
                        lookup.findVirtual(data, "setPressed", MethodType.methodType(void.class, boolean.class))
                                .asType(MethodType.methodType(void.class, Object.class, boolean.class)));
            } catch (ReflectiveOperationException | RuntimeException e) {
                LOGGER.warn("This version of FTB Ultimine is not supported. Letting go of its key right after a block may leave the vein.", e);
                return null;
            }
        }
    }

    private Ultimine() {}

    public static boolean isKeyDown(ServerPlayer player) {
        if (ACCESS == null) {
            return false;
        }
        try {
            return (boolean) ACCESS.isPressed.invokeExact(ACCESS.playerData.invokeExact((Player) player));
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    public static void setKeyDown(ServerPlayer player, boolean down) {
        if (ACCESS == null) {
            return;
        }
        try {
            ACCESS.setPressed.invokeExact(ACCESS.playerData.invokeExact((Player) player), down);
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
