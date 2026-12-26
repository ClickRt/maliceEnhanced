package com.enchantmentSkill.mixin;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import weapon.armor.SoulArmorEvents;

@Mixin(LivingEntity.class)
public abstract class SoulShieldEffectiveHealthMixin {

    // 原版会把负无穷截断成 0，必须在截断前识别，避免后续直写再扣一次盾。
    @Inject(method = "setHealth", at = @At("HEAD"), cancellable = true)
    private void soulShield$checkInvalidHealth(float value, CallbackInfo ci) {
        if (Float.isFinite(value) || value == Float.POSITIVE_INFINITY) return;
        if ((Object) this instanceof Player player && SoulArmorEvents.shieldGateActive(player)
                && player.getHealth() > 0.0F && SoulArmorEvents.absorbInvalidHealthWrite(player)) {
            ci.cancel();
        }
    }

    @Inject(method = "getHealth", at = @At("RETURN"), cancellable = true)
    private void soulShield$applyCompensation(CallbackInfoReturnable<Float> cir) {
        if ((LivingEntity) (Object) this instanceof Player player) {
            float current = cir.getReturnValueF();
            float protectedHealth = SoulArmorEvents.applyHealthCompensation(player, current);
            if (Float.compare(protectedHealth, current) != 0) cir.setReturnValue(protectedHealth);
        }
    }
}
