package dev.networked.client.motion;

import dev.networked.common.protocol.MobPath;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Where a mob plans to walk, as told by the server. Follows the blocks as vanilla's {@code PathNavigation} does.
 *
 * <p>Mobs that are after somebody get a new short path all the time. So at the end of theirs they go straight to their target,
 * but only once it has moved away. Until then vanilla gives them no new path, and they stand still.
 */
final class Route {
    /** In blocks. A mob that is further away was pushed off, or does something else. */
    private static final double FARTHEST = 1.5;

    /** In blocks. Vanilla looks for a new path when the target has moved this far. */
    private static final double TARGET_MOVED = 1;

    /** In blocks. Mobs turn while they walk, not at once. */
    private static final double TURN_LENGTH = 0.5;

    /** How much of its speed a mob keeps in each tick, on most blocks. It makes up for the rest by walking. */
    private static final double SPEED_KEPT = 0.546;

    /** In blocks. Vanilla lets mobs cut a corner only this close to it. */
    private static final double CORNER = 2;

    /** Where the mob is after a while. {@code isPastEnd} means that it has left the path to get to its target. */
    record Walk(Placement placement, boolean isPastEnd) {}

    /** From the one that the mob comes from to the last one that is known. Never empty. */
    private final List<Vec3> waypoints;

    /** How close the mob gets to a waypoint before it turns to the next one. */
    private final double reach;

    /** From a waypoint to the middle of its block. Zero for narrow mobs. */
    private final double wayToMiddle;

    /** Where the entity that the mob is after is shown at present, or null if there is none. */
    @Nullable
    private final Supplier<Vec3> target;

    /** How close the mob gets to its target. */
    private final double targetReach;

    /** Which waypoint the mob is on its way to. After the last one, their number. */
    private int next;

    /** The server tick up to which {@link #next} is right. */
    private int tick;

    Route(List<Vec3> waypoints, int next, int tick, double width, @Nullable Supplier<Vec3> target, double targetWidth) {
        this.waypoints = waypoints;
        this.next = next;
        this.tick = tick;
        this.reach = width > 0.75 ? width / 2 : 0.75 - width / 2;
        this.wayToMiddle = 0.5 - middleFor(width);
        this.target = target;
        this.targetReach = (width + targetWidth) / 2;
    }

    static Route of(Entity mob, MobPath path, @Nullable Entity target, int tick) {
        double width = mob.getBbWidth();
        double middle = middleFor(width);

        List<Vec3> waypoints = path.blocks().stream()
                .map(block -> new Vec3(block.getX() + middle, floorAt(mob.level(), block), block.getZ() + middle))
                .toList();

        int next = path.hasPassedFirst() ? 1 : 0;

        if (target == null) {
            return new Route(waypoints, next, tick, width, null, 0);
        }

        return new Route(waypoints, next, tick, width, target::position, target.getBbWidth());
    }

    /** As in vanilla. Wide mobs walk between the blocks. */
    private static double middleFor(double width) {
        return (int) (width + 1) * 0.5;
    }

    /** Paths name the block that the mob is in, but on slabs and snow it stands higher than the bottom of it. */
    private static double floorAt(Level level, BlockPos block) {
        double floorHeight = level.getBlockFloorHeight(block);
        boolean isLow = floorHeight > 0 && floorHeight < 1;

        return isLow ? block.getY() + floorHeight : block.getY();
    }

    int tick() {
        return this.tick;
    }

    /** The mob was here in this server tick. Call for one tick after the other, as vanilla passes one waypoint in each. */
    void follow(int tick, Vec3 position) {
        this.tick = tick;

        if (this.isPassed(this.next, position.x, position.y, position.z)) {
            this.next++;
        }
    }

    boolean isNear(Vec3 position) {
        return this.distanceToLine(Math.min(this.next, this.waypoints.size() - 1), position) < FARTHEST;
    }

    /**
     * Where the mob is after this many server ticks. It stops at the end, or at its target.
     *
     * @param way that the mob makes per tick at the start
     * @param speed that it usually walks at
     */
    Walk walk(Placement start, Vec3 way, double speed, double ticks) {
        Walker walker = new Walker(start, way, speed);

        for (double ticksLeft = ticks; ticksLeft > 0; ticksLeft--) {
            walker.tick(Math.min(ticksLeft, 1));
        }

        return walker.result();
    }

    /** Null if the mob waits at the end. It stays on the ground otherwise, even if its target is up in the air. */
    @Nullable
    private Vec3 chasedPosition() {
        if (this.target == null) {
            return null;
        }

        Vec3 end = this.waypoints.get(this.waypoints.size() - 1);
        Vec3 position = this.target.get();
        Vec3 positionOnGround = new Vec3(position.x, end.y, position.z);

        return positionOnGround.closerThan(end, TARGET_MOVED) ? null : positionOnGround;
    }

    /** As in {@code PathNavigation.followThePath}. */
    private boolean isPassed(int waypoint, double x, double y, double z) {
        if (waypoint >= this.waypoints.size()) {
            return false;
        }

        Vec3 position = this.waypoints.get(waypoint);
        boolean isThere = Math.abs(position.x - x) <= this.reach
                && Math.abs(position.z - z) <= this.reach
                && Math.abs(position.y - y) < 1;

        return isThere || waypoint + 1 < this.waypoints.size() && this.isCornerCut(position, this.waypoints.get(waypoint + 1), x, y, z);
    }

    /** As in {@code PathNavigation.shouldTargetNextNodeInDirection}. The mob may go on once the next two are on opposite sides. */
    private boolean isCornerCut(Vec3 corner, Vec3 after, double x, double y, double z) {
        double cornerX = corner.x + this.wayToMiddle - x;
        double cornerY = corner.y - y;
        double cornerZ = corner.z + this.wayToMiddle - z;
        double cornerDistance = Mth.lengthSquared(cornerX, cornerY, cornerZ);

        if (cornerDistance >= CORNER * CORNER) {
            return false;
        }

        double afterX = after.x + this.wayToMiddle - x;
        double afterY = after.y - y;
        double afterZ = after.z + this.wayToMiddle - z;
        boolean isCloseEnough = cornerDistance < 0.5 || Mth.lengthSquared(afterX, afterY, afterZ) < cornerDistance;

        return isCloseEnough && cornerX * afterX + cornerY * afterY + cornerZ * afterZ < 0;
    }

    /** To the line that ends at this waypoint. */
    private double distanceToLine(int waypoint, Vec3 position) {
        Vec3 end = this.waypoints.get(waypoint);
        Vec3 start = this.waypoints.get(Math.max(waypoint - 1, 0));
        Vec3 line = end.subtract(start);
        double lengthSquared = line.lengthSqr();

        if (lengthSquared == 0) {
            return end.distanceTo(position);
        }

        double part = Mth.clamp(position.subtract(start).dot(line) / lengthSquared, 0, 1);
        return start.add(line.scale(part)).distanceTo(position);
    }

    /** Walks ahead in thought. Plain numbers, because it does up to 40 ticks for every mob in each client tick. */
    private final class Walker {
        private final Placement start;
        private final double speed;

        @Nullable
        private final Vec3 chasedPosition = Route.this.chasedPosition();

        private int next = Route.this.next;
        private double x;
        private double y;
        private double z;
        private double wayX;
        private double wayZ;
        private double walked;

        Walker(Placement start, Vec3 way, double speed) {
            this.start = start;
            this.speed = speed;
            this.x = start.position().x;
            this.y = start.position().y;
            this.z = start.position().z;
            this.wayX = way.x;
            this.wayZ = way.z;
        }

        /** {@code part} is less than 1 for a tick that is not over yet. */
        void tick(double part) {
            if (Route.this.isPassed(this.next, this.x, this.y, this.z)) {
                this.next++;
            }

            this.wayX *= SPEED_KEPT;
            this.wayZ *= SPEED_KEPT;

            if (!this.isPastEnd()) {
                this.walkTo(Route.this.waypoints.get(this.next), Route.this.reach, part);
            } else if (this.chasedPosition != null && this.distanceTo(this.chasedPosition) > Route.this.targetReach) {
                this.walkTo(this.chasedPosition, Route.this.targetReach, part);
            }

            this.x += this.wayX * part;
            this.z += this.wayZ * part;
            this.walked += Math.hypot(this.wayX, this.wayZ) * part;
        }

        private void walkTo(Vec3 goal, double goalReach, double part) {
            double distance = this.distanceTo(goal);

            if (distance == 0) {
                return;
            }

            double push = this.speed * (1 - SPEED_KEPT) / distance;
            this.wayX += (goal.x - this.x) * push;
            this.wayZ += (goal.z - this.z) * push;

            double step = Math.hypot(this.wayX, this.wayZ) * part;
            double distanceToReach = distance - goalReach;

            if (distanceToReach > 0) {
                this.y += (goal.y - this.y) * Math.min(step / distanceToReach, 1);
            }
        }

        private double distanceTo(Vec3 goal) {
            return Math.hypot(goal.x - this.x, goal.z - this.z);
        }

        private boolean isPastEnd() {
            return this.next >= Route.this.waypoints.size();
        }

        Walk result() {
            float yawOfWay = (float) Math.toDegrees(Mth.atan2(this.wayZ, this.wayX)) - 90;
            float yaw = Mth.rotLerp((float) Math.min(this.walked / TURN_LENGTH, 1), this.start.yaw(), yawOfWay);
            Vec3 position = new Vec3(this.x, this.y, this.z);

            return new Walk(new Placement(position, yaw, this.start.pitch()), this.isPastEnd());
        }
    }
}
