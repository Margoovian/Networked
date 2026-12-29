package dev.networked.server.compat;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * Moving ships, as Sable makes them for Create Aeronautics. Server thread only.
 *
 * <p>All ships move once, at the start of a level's tick. Then everything on board is moved along by the way that the ship
 * has made, each at its own time: from the ship's last place to its present one. Players are moved in each of their ticks,
 * which is wrong for the additional ticks that Networked gives them, since the ship has not moved again.
 */
public final class Ships {
    public static final String MOD_ID = "sable";
    private static final boolean LOADED = ModList.get().isLoaded(MOD_ID);

    /** In blocks per tick. A ship that moves less than this counts as standing still. */
    private static final double AT_REST = 1.0E-3;

    /** Implemented by ships. */
    public interface Voyager {
        /** Different after each move of any ship. */
        long networked$latestMove();
    }

    private static long moves;
    private static boolean alreadyMovedAlong;

    private Ships() {}

    public static long nextMove() {
        moves++;
        return moves;
    }

    /** Identifies the last move of the ship that this entity is on, or 0. */
    public static long latestMove(Entity entity) {
        if (Sable.HELPER.getTrackingSubLevel(entity) instanceof Voyager ship) {
            return ship.networked$latestMove();
        }

        return 0;
    }

    /** While this runs, ships seem to have been where they are now all along if {@code alreadyMovedAlong}. */
    public static void run(boolean alreadyMovedAlong, Runnable work) {
        boolean previous = Ships.alreadyMovedAlong;
        Ships.alreadyMovedAlong = alreadyMovedAlong;

        try {
            work.run();
        } finally {
            Ships.alreadyMovedAlong = previous;
        }
    }

    public static boolean hidesLastMove() {
        return alreadyMovedAlong;
    }

    /**
     * How far the ship under this entity has just moved. That is how far off the entity can seem in the middle of a tick,
     * when some things on board have been moved along and others have not.
     */
    public static double lastStep(Entity entity) {
        return LOADED ? OnBoard.lastStep(entity) : 0;
    }

    public static boolean isOnMovingShip(Entity entity) {
        return lastStep(entity) > AT_REST;
    }

    /** Loaded only together with Sable. */
    private static final class OnBoard {
        static double lastStep(Entity entity) {
            @Nullable SubLevel ship = Sable.HELPER.getTrackingSubLevel(entity);

            if (ship == null) {
                return 0;
            }

            Vec3 position = entity.position();
            var presentPose = ship.logicalPose();
            var lastPose = ship.lastPose();

            // Where the ship's last move takes something that stood here before it.
            Vec3 positionOnShip = lastPose.transformPositionInverse(position);
            Vec3 movedPosition = presentPose.transformPosition(positionOnShip);

            return movedPosition.distanceTo(position);
        }
    }
}
