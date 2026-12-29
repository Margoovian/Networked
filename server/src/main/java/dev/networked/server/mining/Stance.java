package dev.networked.server.mining;

import dev.networked.server.compat.Ultimine;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;

/**
 * What a player was doing when they finished a block. If the server finishes it a moment later, they have often moved on,
 * but the result has to be the same. Mods that break more than one block look at all of this.
 */
public record Stance(int slot, float yRot, float xRot, boolean ultimineKey) {
    public static Stance of(ServerPlayer player) {
        return new Stance(player.getInventory().getSelectedSlot(), player.getYRot(), player.getXRot(), Ultimine.isKeyDown(player));
    }

    /** The head follows the body only in the player's next tick, but clients aim with the latest rotation. */
    public static void turnHead(ServerPlayer player) {
        player.setYHeadRot(player.getYRot());
    }

    /** Puts the player back into this stance while {@code work} runs. */
    public <T> T resume(ServerPlayer player, Supplier<T> work) {
        Stance current = of(player);
        this.assume(player);

        try {
            return work.get();
        } finally {
            current.assume(player);
        }
    }

    private void assume(ServerPlayer player) {
        player.getInventory().setSelectedSlot(this.slot);
        player.setYRot(this.yRot);
        player.setXRot(this.xRot);
        turnHead(player);
        Ultimine.setKeyDown(player, this.ultimineKey);
    }
}
