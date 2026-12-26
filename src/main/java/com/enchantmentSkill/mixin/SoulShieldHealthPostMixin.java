package com.enchantmentSkill.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import weapon.armor.SoulArmorEvents;

@Mixin(value = Entity.class, priority = 1100)
public abstract class SoulShieldHealthPostMixin {

    @Inject(method = "onSyncedDataUpdated(Lnet/minecraft/network/syncher/EntityDataAccessor;)V", at = @At("HEAD"))
    private void soulShield$observeHealth(EntityDataAccessor<?> accessor, CallbackInfo ci) {
        if ((Entity) (Object) this instanceof Player player) {
            SoulArmorEvents.restoreAfterWrite(player, accessor);
        }
    }
}
