package dev.networked.server.compat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import net.neoforged.fml.loading.FMLLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Applies the mixins into other mods only if they are there. */
public final class CompatMixinPlugin implements IMixinConfigPlugin {
    private static final Map<String, String> MOD_IDS = Map.of(
            "LithostitchedStructuresMixin", "lithostitched",
            "Tt20CalculatorMixin", Tt20.MOD_ID);

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        String mixinName = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
        return FMLLoader.getCurrent().getLoadingModList().getModFileById(MOD_IDS.get(mixinName)) != null;
    }

    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
