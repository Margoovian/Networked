package dev.networked.common.protocol;

import java.util.List;
import net.minecraft.core.BlockPos;

/**
 * Where a mob plans to walk, and whom it is after. Without blocks, it has no plan any more.
 *
 * @param hasPassedFirst whether the mob comes from the first block, or is still on its way to it
 */
public record MobPath(int mobId, int targetId, boolean hasPassedFirst, List<BlockPos> blocks) {
    /** Most mobs need about eight seconds for this many. */
    public static final int MOST_BLOCKS = 16;

    /** Not the id of any entity. Vanilla uses it in the same way. */
    public static final int NO_TARGET = 0;

    public static MobPath none(int mobId) {
        return new MobPath(mobId, NO_TARGET, false, List.of());
    }
}
