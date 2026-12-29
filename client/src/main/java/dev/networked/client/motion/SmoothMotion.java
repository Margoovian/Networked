package dev.networked.client.motion;

import dev.networked.client.ClientConfig;
import dev.networked.common.protocol.MobPath;
import dev.networked.common.protocol.ServerTickPayload;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InterpolationHandler;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Shows mobs and other players moving evenly while the server does not. Client main thread only.
 *
 * <p>Vanilla moves an entity to each new place within three client ticks. A slow server sends the next one much later, so
 * entities stop and go, and after a freeze they jump. Here they follow a {@link MotionPath} at the {@link ServerPace}.
 */
public final class SmoothMotion {
    /** What vanilla takes for every update from the server. Other mods that move entities use what they like. */
    private static final int VANILLA_STEPS = InterpolationHandler.DEFAULT_INTERPOLATION_STEPS;

    /**
     * How far behind the server an entity is shown at most, in server ticks. The next update has to be there before the last
     * one is reached. On a healthy server this is as much as in vanilla.
     */
    private static final int MOST_TICKS_BEHIND = VANILLA_STEPS;

    /** In client ticks. */
    private static final int MOST_HEAD_STEPS = 20;

    /**
     * In blocks. Nobody can see a jump like this happen, so it needs no smoothing. It also leaves entities alone whose places
     * a mod sends in coordinates of its own.
     */
    private static final double FAR = 64;

    /** Mobs do in the end what they did not do in a freeze, so they can go on at full speed. */
    private static ServerPace mobPace = new ServerPace(false);

    /** Players are guessed more carefully, because they turn whenever they like. */
    private static ServerPace playerPace = new ServerPace(true);

    private static final Map<LivingEntity, MotionPath> PATHS = new IdentityHashMap<>();

    /** Also of mobs that do not move yet. */
    private static final Map<LivingEntity, Route> ROUTES = new IdentityHashMap<>();

    /** Whether the entity is being moved from here, and not by the server. */
    private static boolean moving;

    private SmoothMotion() {}

    public static void onServerTick(ServerTickPayload payload) {
        // Another server, reached without logging out, as some proxies do it.
        if (mobPace.isKnown() && payload.tick() < mobPace.latestTick()) {
            PATHS.clear();
            ROUTES.clear();
        }

        payload.mobPaths().forEach(path -> onMobPath(path, payload.tick()));
        mobPace.onServerTick(payload.tick());
        playerPace.onServerTick(payload.tick());
        PATHS.forEach((entity, path) -> path.onServerTick(Placement.of(entity)));
    }

    private static void onMobPath(MobPath plan, int tick) {
        Level level = Minecraft.getInstance().level;

        if (level == null || !(level.getEntity(plan.mobId()) instanceof LivingEntity mob)) {
            return;
        }

        if (plan.blocks().isEmpty()) {
            ROUTES.remove(mob);
        } else {
            ROUTES.put(mob, Route.of(mob, plan, level.getEntity(plan.targetId()), tick));
        }

        MotionPath path = PATHS.get(mob);

        if (path != null) {
            path.setRoute(ROUTES.get(mob), Placement.of(mob));
        }
    }

    /** Before the entities tick, so that they arrive in the same tick. */
    public static void onClientTick(ClientTickEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.isPaused()) {
            return;
        }

        mobPace.onClientTick();
        playerPace.onClientTick();
        ROUTES.keySet().removeIf(mob -> isGone(mob, minecraft.level));

        Iterator<Map.Entry<LivingEntity, MotionPath>> paths = PATHS.entrySet().iterator();

        while (paths.hasNext()) {
            Map.Entry<LivingEntity, MotionPath> entry = paths.next();
            LivingEntity entity = entry.getKey();
            MotionPath path = entry.getValue();

            if (isGone(entity, minecraft.level)) {
                paths.remove();
                continue;
            }

            if (!canSmooth(entity)) {
                // Mostly because the player has turned this off. Vanilla does not know yet where the entity really is.
                paths.remove();
                moveAsVanilla(entity, path.latest(), VANILLA_STEPS);
                continue;
            }

            move(entity, path);

            if (path.isOver()) {
                paths.remove();
            }
        }
    }

    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        PATHS.clear();
        ROUTES.clear();
        mobPace = new ServerPace(false);
        playerPace = new ServerPace(true);
    }

    // The remaining public methods are called by mixins.

    /** The server says where an entity is. Returns whether it is taken care of, so that vanilla must not move it. */
    public static boolean onUpdate(LivingEntity entity, Vec3 position, float yaw, float pitch, int steps) {
        if (moving || !entity.level().isClientSide()) {
            return false;
        }

        boolean isFar = entity.position().distanceToSqr(position) > FAR * FAR;

        if (steps != VANILLA_STEPS || isFar || !canSmooth(entity)) {
            PATHS.remove(entity);
            return false;
        }

        Placement shown = Placement.of(entity);
        MotionPath path = PATHS.computeIfAbsent(entity, key -> newPath(key, shown));
        path.add(new Placement(position, yaw, pitch), shown);

        return true;
    }

    private static MotionPath newPath(LivingEntity entity, Placement shown) {
        boolean isPlayer = entity instanceof Player;
        MotionPath path = new MotionPath(isPlayer ? playerPace : mobPace, interval(entity), isPlayer, shown);
        path.setRoute(ROUTES.get(entity), shown);

        return path;
    }

    /** The server has moved an entity without going through {@link #onUpdate}. */
    public static void onTeleport(Entity entity) {
        PATHS.remove(entity);
    }

    /** Whether an entity is on its way to where the server says it is. */
    public static boolean isOnTheWay(LivingEntity entity) {
        return latest(entity) != null;
    }

    /** The latest place that the server has sent, or null if vanilla knows it. */
    @Nullable
    private static Placement latest(LivingEntity entity) {
        // In singleplayer, the server asks as well, for its own entities and on its own thread.
        if (moving || !entity.level().isClientSide()) {
            return null;
        }

        MotionPath path = PATHS.get(entity);
        return path == null ? null : path.latest();
    }

    public static Vec3 latestPosition(LivingEntity entity, Vec3 vanilla) {
        Placement latest = latest(entity);
        return latest == null ? vanilla : latest.position();
    }

    public static float latestYaw(LivingEntity entity, float vanilla) {
        Placement latest = latest(entity);
        return latest == null ? vanilla : latest.yaw();
    }

    public static float latestPitch(LivingEntity entity, float vanilla) {
        Placement latest = latest(entity);
        return latest == null ? vanilla : latest.pitch();
    }

    /** Heads turn as in vanilla, but take as long as the server takes until its next update. */
    public static int headSteps(LivingEntity entity, int steps) {
        if (!entity.level().isClientSide() || !isOn() || steps != VANILLA_STEPS) {
            return steps;
        }

        double serverTicksPerClientTick = Math.max(mobPace.serverTicksPerClientTick(), 0.01);
        int slowSteps = (int) Math.round(steps / serverTicksPerClientTick);

        return Mth.clamp(slowSteps, steps, MOST_HEAD_STEPS);
    }

    private static boolean isOn() {
        // Without the server jar the pace stays unknown.
        return mobPace.isKnown() && ClientConfig.SMOOTH_MOTION.get();
    }

    private static boolean isGone(LivingEntity entity, @Nullable Level level) {
        return entity.isRemoved() || entity.level() != level;
    }

    private static boolean canSmooth(LivingEntity entity) {
        return isOn()
                && entity.level().isClientSide()
                && !entity.isPassenger()
                && !entity.isLocalInstanceAuthoritative();
    }

    private static int interval(LivingEntity entity) {
        return Mth.clamp(entity.getType().updateInterval(), 1, MOST_TICKS_BEHIND);
    }

    private static void move(LivingEntity entity, MotionPath path) {
        Placement next = path.advance();

        if (path.isBlindGuess()) {
            next = next.withPosition(stopAtBlocks(entity, next.position()));
        }

        // One step: the entity is there after its next tick, and vanilla does the animations that go with it.
        moveAsVanilla(entity, next, 1);
    }

    private static void moveAsVanilla(LivingEntity entity, Placement target, int steps) {
        InterpolationHandler interpolation = entity.getInterpolation();
        moving = true;

        try {
            interpolation.setInterpolationLength(steps);
            interpolation.interpolateTo(target.position(), target.yaw(), target.pitch());
        } finally {
            interpolation.setInterpolationLength(VANILLA_STEPS);
            moving = false;
        }
    }

    /** A guess may be wrong, but it should not lead through walls and floors. */
    private static Vec3 stopAtBlocks(LivingEntity entity, Vec3 target) {
        if (entity.noPhysics) {
            return target;
        }

        Vec3 way = target.subtract(entity.position());
        Vec3 freeWay = Entity.collideBoundingBox(entity, way, entity.getBoundingBox(), entity.level(), List.of());

        return entity.position().add(freeWay);
    }
}
