package dev.networked.common.protocol;

import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.VarInt;
import net.minecraft.network.codec.StreamCodec;

/**
 * Writes paths in few bytes, and reads back exactly the same ones.
 *
 * <p>Mobs that a player sees are close to each other, so a path begins with the way from the start of the previous one. Its
 * blocks mostly touch each other, so that each further one is a single byte. Anything else takes more bytes, but works too.
 */
final class MobPathsCodec implements StreamCodec<ByteBuf, List<MobPath>> {
    // One byte says how many blocks there are, and has room for two answers.
    private static final int BLOCK_COUNT = 0b0001_1111;
    private static final int HAS_PASSED_FIRST = 0b0010_0000;
    private static final int HAS_TARGET = 0b0100_0000;

    // A step to a block that touches this one, or lies below or above such a block.
    private static final int DIRECTIONS = 9;
    private static final int LOWEST_STEP = -14;
    private static final int HIGHEST_STEP = 13;

    /** Not the number of any step. The way follows in full. */
    private static final int LONG_STEP = 255;

    @Override
    public void encode(ByteBuf buffer, List<MobPath> paths) {
        VarInt.write(buffer, paths.size());
        BlockPos previousStart = BlockPos.ZERO;

        for (MobPath path : paths) {
            VarInt.write(buffer, path.mobId());
            writeSummary(buffer, path);

            if (path.blocks().isEmpty()) {
                continue;
            }

            BlockPos start = path.blocks().getFirst();
            writeWay(buffer, previousStart, start);
            writeSteps(buffer, path.blocks());
            previousStart = start;
        }
    }

    @Override
    public List<MobPath> decode(ByteBuf buffer) {
        int count = VarInt.read(buffer);
        List<MobPath> paths = new ArrayList<>();
        BlockPos previousStart = BlockPos.ZERO;

        for (int index = 0; index < count; index++) {
            int mobId = VarInt.read(buffer);
            int summary = buffer.readUnsignedByte();
            int targetId = (summary & HAS_TARGET) == 0 ? MobPath.NO_TARGET : VarInt.read(buffer);
            int blockCount = summary & BLOCK_COUNT;
            List<BlockPos> blocks = List.of();

            if (blockCount > 0) {
                previousStart = readWay(buffer, previousStart);
                blocks = readSteps(buffer, previousStart, blockCount);
            }

            paths.add(new MobPath(mobId, targetId, (summary & HAS_PASSED_FIRST) != 0, blocks));
        }

        return paths;
    }

    private static void writeSummary(ByteBuf buffer, MobPath path) {
        boolean hasTarget = path.targetId() != MobPath.NO_TARGET;
        int summary = path.blocks().size();

        if (path.hasPassedFirst()) {
            summary |= HAS_PASSED_FIRST;
        }

        if (hasTarget) {
            summary |= HAS_TARGET;
        }

        buffer.writeByte(summary);

        if (hasTarget) {
            VarInt.write(buffer, path.targetId());
        }
    }

    private static void writeSteps(ByteBuf buffer, List<BlockPos> blocks) {
        for (int index = 1; index < blocks.size(); index++) {
            BlockPos from = blocks.get(index - 1);
            BlockPos to = blocks.get(index);
            int step = shortStep(to.getX() - from.getX(), to.getY() - from.getY(), to.getZ() - from.getZ());
            buffer.writeByte(step);

            if (step == LONG_STEP) {
                writeWay(buffer, from, to);
            }
        }
    }

    private static List<BlockPos> readSteps(ByteBuf buffer, BlockPos start, int blockCount) {
        List<BlockPos> blocks = new ArrayList<>(blockCount);
        BlockPos block = start;
        blocks.add(block);

        while (blocks.size() < blockCount) {
            int step = buffer.readUnsignedByte();
            block = step == LONG_STEP ? readWay(buffer, block) : afterShortStep(block, step);
            blocks.add(block);
        }

        return blocks;
    }

    private static int shortStep(int x, int y, int z) {
        boolean isShort = Math.abs(x) <= 1 && Math.abs(z) <= 1 && y >= LOWEST_STEP && y <= HIGHEST_STEP;
        return isShort ? (y - LOWEST_STEP) * DIRECTIONS + (x + 1) * 3 + z + 1 : LONG_STEP;
    }

    private static BlockPos afterShortStep(BlockPos from, int step) {
        int direction = step % DIRECTIONS;
        return from.offset(direction / 3 - 1, step / DIRECTIONS + LOWEST_STEP, direction % 3 - 1);
    }

    private static void writeWay(ByteBuf buffer, BlockPos from, BlockPos to) {
        writeSigned(buffer, to.getX() - from.getX());
        writeSigned(buffer, to.getY() - from.getY());
        writeSigned(buffer, to.getZ() - from.getZ());
    }

    private static BlockPos readWay(ByteBuf buffer, BlockPos from) {
        return from.offset(readSigned(buffer), readSigned(buffer), readSigned(buffer));
    }

    /** Small negative numbers would take five bytes otherwise. */
    private static void writeSigned(ByteBuf buffer, int number) {
        VarInt.write(buffer, number << 1 ^ number >> 31);
    }

    private static int readSigned(ByteBuf buffer) {
        int written = VarInt.read(buffer);
        return written >>> 1 ^ -(written & 1);
    }
}
