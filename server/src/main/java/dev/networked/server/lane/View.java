package dev.networked.server.lane;

import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;

/** Which land a player has on the screen. All angles are in degrees. */
record View(float yaw, float pitch, float width, float height) {
    /** Vanilla's own field of view on a wide screen, for players without the client mod. */
    static final View DEFAULT = new View(0, 0, 102, 70);

    View turnedTo(float yaw, float pitch) {
        return new View(yaw, pitch, this.width, this.height);
    }

    View withFieldOfView(float width, float height) {
        return new View(this.yaw, this.pitch, width, height);
    }

    /** What is seen from a place, as if from above. */
    Area from(double x, double z) {
        double lookX = -Math.sin(Math.toRadians(this.yaw));
        double lookZ = Math.cos(Math.toRadians(this.yaw));

        // One chunk further back, so that chunks count which are only partly on the screen.
        return new Area(x - lookX * SectionPos.SECTION_SIZE, z - lookZ * SectionPos.SECTION_SIZE, lookX, lookZ, Math.cos(this.angleToEachSide()));
    }

    /** Whoever looks down sees more to the sides at the bottom of the screen, and in the end what is behind as well. */
    private double angleToEachSide() {
        double down = Math.toRadians(Math.max(this.pitch, 0));
        double forward = Math.cos(down) - Math.tan(Math.toRadians(this.height / 2)) * Math.sin(down);

        return Math.atan2(Math.tan(Math.toRadians(this.width / 2)), forward);
    }

    /** A wedge with its tip at the given place. */
    record Area(double x, double z, double lookX, double lookZ, double narrowest) {
        boolean contains(ChunkPos chunk) {
            double awayX = chunk.getMiddleBlockX() - this.x;
            double awayZ = chunk.getMiddleBlockZ() - this.z;

            return awayX * this.lookX + awayZ * this.lookZ >= this.narrowest * Mth.length(awayX, awayZ);
        }
    }
}
