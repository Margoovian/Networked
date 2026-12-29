package dev.networked.server.lane;

import java.util.Comparator;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.PortalProcessor;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.portal.PortalForcer;

/**
 * Loads the other side of a portal while the player still stands in it. Vanilla looks for the exit, or builds one, as soon as
 * the player leaves, and the whole server waits for the chunks. Other mods' portals work as without Networked.
 */
public final class PortalExit {
    /** In blocks. Vanilla builds a new portal at most 16 blocks away, and looks at the blocks around its frame. */
    private static final int REACH = 20;

    /** In blocks. How far away vanilla looks for a portal to come out of. */
    private static final int SEARCH_IN_NETHER = 16;

    private static final int SEARCH_ELSEWHERE = 128;

    private PortalExit() {}

    /** Whether the player can go through without waiting. If not, the missing chunks are asked for. */
    public static boolean prepare(ServerPlayer player, PortalProcessor portal) {
        if (!Arrival.canWait(player)) {
            return true;
        }

        if (portal.isSamePortal((NetherPortalBlock) Blocks.NETHER_PORTAL)) {
            return prepareNetherPortal(player);
        }

        if (portal.isSamePortal((EndPortalBlock) Blocks.END_PORTAL)) {
            boolean canGo = ((PlayerTicks.Owner) player.connection).networked$arrival().canEnterEnd(player);

            if (!canGo) {
                // Vanilla sets this only when the player moves, and otherwise does not ask again.
                portal.setAsInsidePortalThisTick(true);
            }

            return canGo;
        }

        return true;
    }

    /** The same place as in {@link NetherPortalBlock#getPortalDestination}. */
    private static boolean prepareNetherPortal(ServerPlayer player) {
        ServerLevel origin = player.level();
        ServerLevel destination = player.level().getServer().getLevel(origin.dimension() == Level.NETHER ? Level.OVERWORLD : Level.NETHER);

        if (destination == null) {
            return true;
        }

        double scale = DimensionType.getTeleportationScale(origin.dimensionType(), destination.dimensionType());
        BlockPos target = destination.getWorldBorder().clampToBounds(player.getX() * scale, player.getY(), player.getZ() * scale);

        BlockPos exit = findPortal(destination, target).orElse(target);

        return Destination.prepareAround(destination, exit, REACH);
    }

    /** Like {@link PortalForcer#findClosestPortalPosition}, but without loading the chunk of the portal. */
    private static Optional<BlockPos> findPortal(ServerLevel level, BlockPos target) {
        int distance = level.dimension() == Level.NETHER ? SEARCH_IN_NETHER : SEARCH_ELSEWHERE;

        return level.getPoiManager()
                .getInSquare(type -> type.is(PoiTypes.NETHER_PORTAL), target, distance, PoiManager.Occupancy.ANY)
                .map(PoiRecord::getPos)
                .min(Comparator.comparingDouble(position -> position.distSqr(target)));
    }

    /** Only on the way into the End. The way back leads to the player's bed or the world's spawn. */
    static boolean prepareEndPortal(ServerPlayer player) {
        ServerLevel end = player.level().getServer().getLevel(Level.END);

        if (end == null || player.level() == end) {
            return true;
        }

        return Destination.prepareAround(end, ServerLevel.END_SPAWN_POINT, REACH);
    }
}
