package dev.networked.selftest;

import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.joml.Vector3d;

/** A stone raft in the air, 9 by 9 blocks, that flies at a constant speed. Its blocks are really somewhere else in the world. */
final class Ship {
    /** Not at the test's own place: that can be millions of blocks out, too far for the physics engine's small numbers. */
    private static final BlockPos START = new BlockPos(2_000, 100, 2_000);

    /** In every direction. */
    private static final int LOADED_CHUNKS = 4;

    final ServerSubLevel body;
    private final ServerLevel level;
    private final ChunkPos home;

    /** The raft's lowest corner among its own blocks. */
    private final BlockPos corner;

    private final Vector3d blocksPerSecond;

    /** Around the upright axis. */
    double radiansPerSecond;

    Ship(GameTestHelper helper, Vec3 blocksPerSecond) {
        this.level = helper.getLevel();
        this.blocksPerSecond = new Vector3d(blocksPerSecond.x, blocksPerSecond.y, blocksPerSecond.z);

        // Sable puts ships away when they reach a chunk that is not loaded.
        this.home = new ChunkPos(START);
        this.keepLoaded(true);

        this.body = this.assembleRaft();
        var bounds = this.body.getPlot().getBoundingBox();
        this.corner = new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ());

        NeoForge.EVENT_BUS.register(this);
    }

    private ServerSubLevel assembleRaft() {
        BlockPos end = START.offset(8, 0, 8);
        List<BlockPos> blocks = BlockPos.betweenClosedStream(START, end).map(BlockPos::immutable).toList();
        blocks.forEach(position -> this.level.setBlockAndUpdate(position, Blocks.STONE.defaultBlockState()));

        BlockPos lowest = START.offset(-1, -1, -1);
        BlockPos highest = end.offset(1, 1, 1);
        BoundingBox3i surroundingBox = new BoundingBox3i(
                lowest.getX(), lowest.getY(), lowest.getZ(),
                highest.getX(), highest.getY(), highest.getZ());

        return SubLevelAssemblyHelper.assembleBlocks(this.level, START, blocks, surroundingBox);
    }

    private void keepLoaded(boolean loaded) {
        ChunkPos.rangeClosed(this.home, LOADED_CHUNKS).forEach(chunk -> {
            this.level.setChunkForced(chunk.x, chunk.z, loaded);
            this.level.getChunk(chunk.x, chunk.z);
        });
    }

    /** Keeps the speed constant, against gravity and drag. */
    @SubscribeEvent
    void beforeLevel(LevelTickEvent.Pre event) {
        if (event.getLevel() == this.level && !this.body.isRemoved()) {
            RigidBodyHandle handle = SubLevelContainer.getContainer(this.level).physicsSystem().getPhysicsHandle(this.body);
            Vector3d missingSpeed = new Vector3d(this.blocksPerSecond).sub(handle.getLinearVelocity(new Vector3d()));
            Vector3d missingSpin = new Vector3d(0, this.radiansPerSecond, 0).sub(handle.getAngularVelocity(new Vector3d()));

            handle.addLinearAndAngularVelocity(missingSpeed, missingSpin);
        }
    }

    /** The real place of a block. The raft itself is at height 0. */
    BlockPos block(int x, int y, int z) {
        return this.corner.offset(x, y, z);
    }

    void set(int x, int y, int z, BlockState state) {
        this.level.setBlockAndUpdate(this.block(x, y, z), state);
    }

    BlockState get(int x, int y, int z) {
        return this.level.getBlockState(this.block(x, y, z));
    }

    /** From raft coordinates to those a client on board sends. */
    Vec3 aboard(double x, double y, double z) {
        return Vec3.atLowerCornerOf(this.corner).add(x, y, z);
    }

    /** Where that is in the world now. */
    Vec3 inWorld(Vec3 aboard) {
        return this.body.logicalPose().transformPosition(aboard);
    }

    /** The other way round, in raft coordinates. */
    Vec3 onRaft(Vec3 inWorld) {
        return this.body.logicalPose().transformPositionInverse(inWorld).subtract(Vec3.atLowerCornerOf(this.corner));
    }

    double travelledPerTick() {
        if (this.body.isRemoved()) {
            throw new IllegalStateException("Sable has put the ship away");
        }

        return this.body.logicalPose().position().distance(this.body.lastPose().position());
    }

    /** Everything that can have fallen off, too. */
    AABB surroundings() {
        return new AABB(START).inflate(60, 200, 60);
    }

    void remove() {
        NeoForge.EVENT_BUS.unregister(this);

        if (!this.body.isRemoved()) {
            SubLevelContainer.getContainer(this.level).removeSubLevel(this.body, SubLevelRemovalReason.REMOVED);
        }

        this.keepLoaded(false);
    }
}
