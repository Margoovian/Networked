package dev.networked.selftest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.AABB;

/** What {@link GameTestHelper} cannot do in this version of Minecraft. */
final class GameTestExtras {
    /** The far corner of the structure "empty". */
    private static final BlockPos LAST_BLOCK = new BlockPos(8, 5, 8);

    private GameTestExtras() {}

    /** The space that belongs to one test. */
    static AABB testArea(GameTestHelper helper) {
        AABB firstBlock = new AABB(helper.absolutePos(BlockPos.ZERO));
        AABB lastBlock = new AABB(helper.absolutePos(LAST_BLOCK));

        return firstBlock.minmax(lastBlock);
    }

    static <T> void assertValueEqual(T actual, T expected, String name) {
        if (!actual.equals(expected)) {
            throw new GameTestAssertException("Expected " + name + " to be " + expected + ", but was " + actual);
        }
    }
}
