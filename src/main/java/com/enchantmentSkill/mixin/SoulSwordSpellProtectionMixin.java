package com.enchantmentSkill.mixin;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import weapon.SoulBowArrow;

/** Protect this mod's own arrow during flight. */
@Mixin(Entity.class)
public abstract class SoulSwordSpellProtectionMixin {

    @Inject(method = "remove(Lnet/minecraft/world/entity/Entity$RemovalReason;)V",
            at = @At("HEAD"), cancellable = true)
    private void soulSword$protectSpell(Entity.RemovalReason reason, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (self instanceof SoulBowArrow arrow && arrow.blocksExternalClear(reason)) {
            ci.cancel();
        }
    }

    @Inject(method = "setRemoved", at = @At("HEAD"), cancellable = true)
    private void soulBow$protectSetRemoved(Entity.RemovalReason reason, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (self instanceof SoulBowArrow arrow && arrow.blocksExternalClear(reason)) {
            ci.cancel();
        }
    }
}
