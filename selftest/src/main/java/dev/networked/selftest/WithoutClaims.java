package dev.networked.selftest;

import com.mojang.serialization.MapCodec;
import dev.networked.server.ServerConfig;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Unit;

/** Item claims are switched off while the tests of this batch run. */
final class WithoutClaims implements TestEnvironmentDefinition<Unit> {
    static final WithoutClaims INSTANCE = new WithoutClaims();
    static final MapCodec<WithoutClaims> CODEC = MapCodec.unit(INSTANCE);

    private WithoutClaims() {}

    @Override
    public Unit setup(ServerLevel level) {
        ServerConfig.FAST_ITEM_CLAIMS.set(false);
        return Unit.INSTANCE;
    }

    @Override
    public void teardown(ServerLevel level, Unit saved) {
        ServerConfig.FAST_ITEM_CLAIMS.set(true);
    }

    @Override
    public MapCodec<WithoutClaims> codec() {
        return CODEC;
    }
}
