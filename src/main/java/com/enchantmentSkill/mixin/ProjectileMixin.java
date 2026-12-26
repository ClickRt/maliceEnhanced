package com.enchantmentSkill.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.WitherSkull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 「无从认知」凋灵二阶段环绕头颅（{@code PhaseSkullMode != 0}）在环绕期间不参与弹射物互撞，
 * 免得它在轨道上被别的头颅/箭矢提前打掉。
 */
@Mixin(Projectile.class)
public abstract class ProjectileMixin {

    @Inject(method = "canHitEntity", at = @At("RETURN"), cancellable = true)
    private void witherTitle$phaseSkullPassThrough(Entity target, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue()) return;
        if (target instanceof WitherSkull targetSkull && isPhaseSkull(targetSkull)) {
            cir.setReturnValue(false);
            return;
        }
        if ((Object) this instanceof WitherSkull self && isPhaseSkull(self)) {
            cir.setReturnValue(false);
        }
    }

    private static boolean isPhaseSkull(WitherSkull skull) {
        return skull.getPersistentData().getByte("PhaseSkullMode") != 0;
    }
}
