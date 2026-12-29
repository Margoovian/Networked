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
                return lookUp();
            } catch (ReflectiveOperationException | RuntimeException exception) {
                LOGGER.warn(
                        "This version of FTB Ultimine is not supported. Letting go of its key right after a block may leave the vein.",
                        exception);
                return null;
            }
        }

        /** The handles take the player's data as a plain object, because its class is known only at runtime. */
        private static Access lookUp() throws ReflectiveOperationException {
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            Class<?> modClass = Class.forName("dev.ftb.mods.ftbultimine.FTBUltimine");
            Class<?> dataClass = Class.forName("dev.ftb.mods.ftbultimine.FTBUltiminePlayerData");
            Object mod = modClass.getMethod("getInstance").invoke(null);

            MethodHandle playerData = lookup
                    .findVirtual(modClass, "getOrCreatePlayerData", MethodType.methodType(dataClass, Player.class))
                    .bindTo(mod)
                    .asType(MethodType.methodType(Object.class, Player.class));

            MethodHandle isPressed = lookup
                    .findVirtual(dataClass, "isPressed", MethodType.methodType(boolean.class))
                    .asType(MethodType.methodType(boolean.class, Object.class));

            MethodHandle setPressed = lookup
                    .findVirtual(dataClass, "setPressed", MethodType.methodType(void.class, boolean.class))
                    .asType(MethodType.methodType(void.class, Object.class, boolean.class));

            return new Access(playerData, isPressed, setPressed);
        }
    }

    private Ultimine() {}

    public static boolean isKeyDown(ServerPlayer player) {
        if (ACCESS == null) {
            return false;
        }

        // The declared types and the casts have to match the handles exactly.
        try {
            Object playerData = ACCESS.playerData.invokeExact((Player) player);
            return (boolean) ACCESS.isPressed.invokeExact(playerData);
        } catch (Throwable exception) {
            throw new IllegalStateException(exception);
        }
    }

    public static void setKeyDown(ServerPlayer player, boolean down) {
        if (ACCESS == null) {
            return;
        }

        // The declared types and the casts have to match the handles exactly.
        try {
            Object playerData = ACCESS.playerData.invokeExact((Player) player);
            ACCESS.setPressed.invokeExact(playerData, down);
        } catch (Throwable exception) {
            throw new IllegalStateException(exception);
        }
    }
}
