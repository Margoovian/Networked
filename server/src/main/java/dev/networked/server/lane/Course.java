package dev.networked.server.lane;

import net.minecraft.world.phys.Vec3;

/**
 * Where a player is going, from what the client said.
 *
 * @param first the oldest of the three latest places that are far enough apart
 * @param heading which way the player has been going since {@code straightSince}
 */
record Course(Sighting first, Sighting next, Sighting latest, Vec3 heading, long straightSince) {
    /** Players never go perfectly straight. This is the cosine of 15 degrees. */
    private static final double STRAIGHT = 0.966;

    /** The speed is measured over once to twice this time. Packets arrive too unevenly for less. */
    private static final long MEASURED_NANOS = 250_000_000L;

    /** Clients say where they are at least once a second, unless they ride along with someone. */
    private static final long OUTDATED_NANOS = 2_000_000_000L;

    private static final double NANOS_PER_SECOND = 1e9;

    /** Where the client said it was. */
    record Sighting(double x, double z, long nanos) {}

    static Course startingAt(Sighting sighting) {
        return new Course(sighting, sighting, sighting, Vec3.ZERO, sighting.nanos);
    }

    Course with(Sighting sighting) {
        if (sighting.nanos - this.next.nanos < MEASURED_NANOS) {
            return new Course(this.first, this.next, sighting, this.heading, this.straightSince);
        }

        Vec3 way = new Vec3(sighting.x - this.next.x, 0, sighting.z - this.next.z).normalize();
        boolean isStraight = way.dot(this.heading) > STRAIGHT;

        return isStraight
                ? new Course(this.next, sighting, sighting, this.heading, this.straightSince)
                : new Course(this.next, sighting, sighting, way, this.next.nanos);
    }

    boolean isUsable(long now) {
        boolean isLongEnough = this.latest.nanos - this.first.nanos >= MEASURED_NANOS;
        return isLongEnough && now - this.latest.nanos < OUTDATED_NANOS;
    }

    double secondsStraight() {
        return (this.latest.nanos - this.straightSince) / NANOS_PER_SECOND;
    }

    /** In blocks per second. */
    Vec3 speed() {
        double seconds = (this.latest.nanos - this.first.nanos) / NANOS_PER_SECOND;
        return new Vec3(this.latest.x - this.first.x, 0, this.latest.z - this.first.z).scale(1 / seconds);
    }
}
