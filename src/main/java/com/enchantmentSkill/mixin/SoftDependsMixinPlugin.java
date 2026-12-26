package com.enchantmentSkill.mixin;

import net.minecraftforge.fml.loading.FMLLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Gate the optional Goety integration before Mixin resolves its target classes. */
public final class SoftDependsMixinPlugin implements IMixinConfigPlugin {
    private static final Set<String> GOETY_MIXINS = Set.of(
            "com.enchantmentSkill.mixin.GoetyTeleportRandomMixin",
            "com.enchantmentSkill.mixin.GoetySummonRitualMixin",
            "com.enchantmentSkill.mixin.CursedCageSoulRitualMixin"
    );

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (!GOETY_MIXINS.contains(mixinClassName)) return true;
        var mods = FMLLoader.getLoadingModList();
        return mods != null && mods.getMods().stream().anyMatch(mod -> "goety".equals(mod.getModId()));
    }

    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String name, ClassNode node, String mixin, IMixinInfo info) {}
    @Override public void postApply(String name, ClassNode node, String mixin, IMixinInfo info) {}
}
