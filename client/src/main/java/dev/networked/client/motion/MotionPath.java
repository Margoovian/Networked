package dev.networked.client.motion;

import dev.networked.client.motion.ServerPace.Span;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.entity.PositionPath;
import net.minecraft.world.entity.PositionStep;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The way of one entity through the ticks of the server.
 *
 * <p>Between two known places it is a straight line. After the last one it goes on along the {@link Route} of the mob, or in
 * the same direction if that is unknown, which is a guess. When the server says otherwise, the difference to what was on screen
 * becomes an error that shrinks within a few ticks.
 */
final class MotionPath {
    /** How much of the error is left after each client tick. With this, a mob is back in place about as soon as in vanilla. */
    private static final double MOB_ERROR_LEFT = 0.75;

    /** Players are faster, so that their errors are larger and would show. */
    private static final double PLAYER_ERROR_LEFT = 0.85;

    /** In blocks or degrees. Too small to see. */
    private static final double SMALL_ERROR = 0.01;

    /** In server ticks. Ticks never arrive quite evenly, which is no freeze. */
    private static final double SMALL_STRETCH = 2;

    /** In blocks between two updates. Whatever goes further was probably teleported, and will not go on like that. */
    private static final double FASTEST_GUESS = 8;

    /**
     * In server ticks. A mob without a known route may do anything next, so its guess slows down and never gets further than it
     * would have come in this time.
     */
    private static final double FARTHEST_BLIND_TICKS = 6;

    /** In server ticks. An update that is only a little late should not make a mob turn. */
    private static final double STRAIGHT_TICKS = 1;

    /** In server ticks. A mob that has rested for longer has passed all the waypoints that it can from there. */
    private static final int LONGEST_REST = 20;

    /** The server looked where the entity is at some time in {@code span}. */
    private record Moment(double tick, Span span, Placement placement) {}

    private final ServerPace pace;

    /** Server ticks between two updates of a moving entity. */
    private final int interval;

    /** Players go on moving while the server is frozen, everything else stands still with it. */
    private final boolean movesInRealTime;

    /** By tick. Always at least two: the line that is shown at present, or the last known one. */
    private final List<Moment> moments = new ArrayList<>();

    /** Null if the server has not told it, or if there is none. */
    @Nullable
    private Route route;

    private final WalkingSpeed walkingSpeed = new WalkingSpeed();
    private Placement error = Placement.ZERO;
    private boolean isBlindGuess;

    /** Starts at rest, before the update that is about to be added. */
    MotionPath(ServerPace pace, int interval, boolean movesInRealTime, Placement start) {
        this.pace = pace;
        this.interval = interval;
        this.movesInRealTime = movesInRealTime;

        int lastSilentTick = this.tickInProgress() - interval;
        this.moments.add(this.momentAt(lastSilentTick - interval, start));
        this.moments.add(this.momentAt(lastSilentTick, start));
    }

    /** {@code shown} is what is on screen. */
    void setRoute(@Nullable Route route, Placement shown) {
        this.route = route;
        this.error = shown.minus(this.at(this.shownTick()));
    }

    /** The latest place that the server has sent. */
    Placement latest() {
        return this.last().placement();
    }

    /** The server sent a new place, and maybe how the entity got there. {@code shown} is what is on screen. */
    void add(PositionPath way, float yaw, float pitch, Placement shown) {
        Placement placement = new Placement(way.endPosition(), yaw, pitch);

        if (way instanceof PositionPath.Stepped stepped) {
            this.addCorners(stepped.steps(), placement, shown);
        }

        this.addAt(this.tickInProgress(), placement, shown);
    }

    /** Where the entity bounced since the update before. The last step is where it is now, and is left out here. */
    private void addCorners(List<PositionStep> steps, Placement end, Placement shown) {
        int ticks = steps.stream().mapToInt(PositionStep::tickOffset).sum();
        int ticksUntilCorner = 0;
        Placement start = this.latest();
        Placement way = end.minus(start);

        for (PositionStep corner : steps.subList(0, steps.size() - 1)) {
            ticksUntilCorner += corner.tickOffset();
            int tick = this.tickInProgress() - ticks + ticksUntilCorner;

            // Vanilla never goes back that far, but a mod that sends updates less often may.
            if (tick <= this.last().tick()) {
                continue;
            }

            Placement turned = start.plus(way.scale((double) ticksUntilCorner / ticks));
            this.addAt(tick, turned.withPosition(corner.position()), shown);
        }
    }

    /** Moves everything, because something has pushed the entity on the screen and on the server. */
    void shift(Vec3 way) {
        Placement push = new Placement(way, 0, 0);
        this.moments.replaceAll(moment -> new Moment(moment.tick(), moment.span(), moment.placement().plus(push)));
    }

    private void addAt(int tick, Placement placement, Placement shown) {
        // The server is silent about entities that stand still, so it only began to move after the update it left out.
        int lastSilentTick = tick - this.interval;

        if (this.last().tick() < lastSilentTick) {
            this.moments.add(this.momentAt(lastSilentTick, this.latest()));
        }

        while (this.last().tick() >= tick) {
            this.moments.removeLast();
        }

        this.moments.add(this.momentAt(tick, placement));

        if (this.movesInRealTime) {
            this.stretchLastLine();
        } else {
            this.walkingSpeed.add(this.lastWayPerTick().horizontalDistance());
            this.followRoute();
        }

        this.error = shown.minus(this.at(this.shownTick()));
    }

    /**
     * One update brings all the way that a player made during a freeze, and would show it within two ticks. So the line begins
     * earlier, by as much time as the player had.
     */
    private void stretchLastLine() {
        Moment to = this.last();
        Moment from = this.moments.get(this.moments.size() - 2);

        // It is the update of the frozen tick or the one after, depending on what the server froze at. The longer time never
        // makes the player too fast.
        double betweenStarts = to.span().start() - from.span().start();
        double betweenEnds = to.span().end() - from.span().end();
        double startTick = to.tick() - Math.max(betweenStarts, betweenEnds);

        if (startTick < from.tick() - SMALL_STRETCH) {
            Moment earlierFrom = new Moment(startTick, from.span(), from.placement());
            this.moments.clear();
            this.moments.add(earlierFrom);
            this.moments.add(to);
        }
    }

    /** Counts which waypoints the mob has passed by now. It was somewhere on the last line, or at its start for longer. */
    private void followRoute() {
        if (this.route == null) {
            return;
        }

        int lastTick = (int) this.last().tick();
        int firstTick = Math.max(this.route.tick() + 1, lastTick - LONGEST_REST);

        for (int tick = firstTick; tick <= lastTick; tick++) {
            this.route.follow(tick, this.at(tick).position());
        }
    }

    /** The server has finished this tick. If an update is missing by now, the entity has stopped. */
    void onServerTick(Placement shown) {
        int nextUpdate = (int) this.last().tick() + this.interval;

        if (this.pace.latestTick() >= nextUpdate && !this.endsAtRest()) {
            this.addAt(nextUpdate, this.latest(), shown);
        }
    }

    /** What to show now. Call once per client tick, after the pace has moved on. */
    Placement advance() {
        double tick = this.shownTick();

        while (this.moments.size() > 2 && this.moments.get(1).tick() <= tick) {
            this.moments.removeFirst();
        }

        double errorLeft = this.movesInRealTime ? PLAYER_ERROR_LEFT : MOB_ERROR_LEFT;
        this.error = this.isErrorSmall() ? Placement.ZERO : this.error.scale(errorLeft);
        return this.at(tick).plus(this.error);
    }

    /** Whether {@link #advance} has just returned a place where nobody said that the entity can go. */
    boolean isBlindGuess() {
        return this.isBlindGuess;
    }

    /** Nothing changes any more until the server sends something new. */
    boolean isOver() {
        return this.shownTick() >= this.last().tick() && this.endsAtRest() && this.error == Placement.ZERO;
    }

    /** The next update has to be there before the last one is reached, so everything is shown one update late. */
    private double shownTick() {
        return this.pace.now() - this.interval;
    }

    /** What a tick sends arrives before the message that the tick is finished. */
    private int tickInProgress() {
        return this.pace.latestTick() + 1;
    }

    private Moment momentAt(int tick, Placement placement) {
        return new Moment(tick, this.pace.spanOf(tick), placement);
    }

    private Placement at(double tick) {
        this.isBlindGuess = false;
        int next = 1;

        while (next < this.moments.size() - 1 && this.moments.get(next).tick() < tick) {
            next++;
        }

        Moment from = this.moments.get(next - 1);
        Moment to = this.moments.get(next);
        double progress = (tick - from.tick()) / (to.tick() - from.tick());

        if (progress > 1) {
            return this.guess(from, to, tick);
        }

        Placement way = to.placement().minus(from.placement());
        return from.placement().plus(way.scale(Math.max(progress, 0)));
    }

    private Placement guess(Moment from, Moment to, double tick) {
        boolean isTeleport = to.placement().position().distanceTo(from.placement().position()) > FASTEST_GUESS;

        if (this.endsAtRest() || isTeleport) {
            return to.placement();
        }

        double ticksAhead = tick - to.tick();
        Vec3 wayPerTick = this.lastWayPerTick();

        if (this.isOnRoute()) {
            return this.guessOnRoute(to.placement(), wayPerTick, ticksAhead);
        }

        this.isBlindGuess = true;

        if (!this.movesInRealTime) {
            ticksAhead = FARTHEST_BLIND_TICKS * (1 - Math.exp(-ticksAhead / FARTHEST_BLIND_TICKS));
        }

        // Not upwards, because that is mostly the start of a jump.
        Vec3 wayWithoutJump = new Vec3(wayPerTick.x, Math.min(wayPerTick.y, 0), wayPerTick.z);
        Vec3 guessedPosition = to.placement().position().add(wayWithoutJump.scale(ticksAhead));

        return to.placement().withPosition(guessedPosition);
    }

    private Placement guessOnRoute(Placement last, Vec3 wayPerTick, double ticksAhead) {
        double straightTicks = Math.min(ticksAhead, STRAIGHT_TICKS);
        Vec3 straightWay = new Vec3(wayPerTick.x, 0, wayPerTick.z).scale(straightTicks);
        Placement start = last.withPosition(last.position().add(straightWay));
        double speed = this.walkingSpeed.typicalOr(wayPerTick.horizontalDistance());

        Route.Walk walk = this.route.walk(start, wayPerTick, speed, ticksAhead - straightTicks);

        this.isBlindGuess = walk.isPastEnd();
        return walk.placement();
    }

    private Vec3 lastWayPerTick() {
        Moment from = this.moments.get(this.moments.size() - 2);
        Moment to = this.last();
        Vec3 way = to.placement().position().subtract(from.placement().position());

        return way.scale(1 / (to.tick() - from.tick()));
    }

    private boolean isOnRoute() {
        return this.route != null && this.route.isNear(this.latest().position());
    }

    private Moment last() {
        return this.moments.getLast();
    }

    private boolean endsAtRest() {
        Placement before = this.moments.get(this.moments.size() - 2).placement();
        return this.latest().equals(before);
    }

    private boolean isErrorSmall() {
        return this.error.position().length() < SMALL_ERROR
                && Math.abs(this.error.yaw()) < SMALL_ERROR
                && Math.abs(this.error.pitch()) < SMALL_ERROR;
    }
}
