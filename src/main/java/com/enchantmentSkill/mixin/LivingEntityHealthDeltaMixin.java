package com.enchantmentSkill.mixin;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import wither_title.WitherTitleHelper;
import com.enchantmentSkill.health.HealthDeltaBridge;
import com.enchantmentSkill.health.HealthDeltaStorage;

/**
 * Generic shadow health channel used by the Undefined Wither's attacks.
 *
 * The channel is deliberately orthogonal to DATA_HEALTH: getHealth() reads
 * min(originalHealth, maxHealth + delta), so a normal LivingEntity target can
 * be damaged even when its setHealth()/hurt() path has a per-hit clamp.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityHealthDeltaMixin {

    private static final String DELTA_TAG = "malice_enhanced:generic_health_delta";

    @Inject(method = "getHealth", at = @At("RETURN"), cancellable = true)
    private void shatter$foldHealthDelta(CallbackInfoReturnable<Float> cir) {
        LivingEntity entity = (LivingEntity) (Object) this;
        if (!HealthDeltaBridge.useOwnStorage(entity)) return;
        float health = cir.getReturnValue();
        if (!Float.isFinite(health)) {
            cir.setReturnValue(0.0F);
            return;
        }
        float delta = HealthDeltaStorage.get(entity);
        if (delta == 0.0F) return;
        float maxHealth;
        try {
            maxHealth = entity.getMaxHealth();
        } catch (Throwable t) {
            // 实体仍在构造中（attribute 表未填充）：保持原版血量，不折叠。
            return;
        }
        if (!Float.isFinite(maxHealth)) return;
        float effective = Math.min(health, maxHealth + delta);
        cir.setReturnValue(Math.max(0.0F, effective));
    }

    @Inject(method = "isDeadOrDying", at = @At("RETURN"), cancellable = true)
    private void shatter$foldDeadState(CallbackInfoReturnable<Boolean> cir) {
        LivingEntity entity = (LivingEntity) (Object) this;
        if (!HealthDeltaBridge.useOwnStorage(entity)) return;
        // delta 为 0 时折叠结果与原版完全一致，必须提前返回：
        // getMaxHealth() 依赖 attribute 表，而 isDeadOrDying/isAlive 会在实体构造期间
        // （如 Forge 的 AttachCapabilitiesEvent 回调）被外部代码调用，此时表尚未填充。
        // 原版这两个方法只读 SynchedEntityData，我们的折叠不能引入对属性表的依赖。
        if (HealthDeltaStorage.get(entity) == 0.0F) return;
        if (getEffectiveHealth(entity) <= 0.0F) cir.setReturnValue(true);
    }

    @Inject(method = "isAlive", at = @At("RETURN"), cancellable = true)
    private void shatter$foldAliveState(CallbackInfoReturnable<Boolean> cir) {
        LivingEntity entity = (LivingEntity) (Object) this;
        if (!HealthDeltaBridge.useOwnStorage(entity)) return;
        // 同 isDeadOrDying：delta 为 0 时折叠是恒等变换，提前返回以保住原版语义。
        // 原版 isAlive() 仅读 SynchedEntityData 的 DATA_HEALTH，不依赖 attribute 表；
        // 实体构造期间属性尚未注册，这里若调用 getMaxHealth() 会抛 NPE。
        if (HealthDeltaStorage.get(entity) == 0.0F) return;
        if (getEffectiveHealth(entity) <= 0.0F) cir.setReturnValue(false);
    }

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    private void shatter$readHealthDelta(CompoundTag tag, CallbackInfo ci) {
        if (!tag.contains(DELTA_TAG)) return;
        float value = tag.getFloat(DELTA_TAG);
        if (Float.isFinite(value)) HealthDeltaStorage.set((LivingEntity) (Object) this, value);
    }

    @Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
    private void shatter$writeHealthDelta(CompoundTag tag, CallbackInfo ci) {
        tag.putFloat(DELTA_TAG, HealthDeltaStorage.get((LivingEntity) (Object) this));
    }

    private static float getEffectiveHealth(LivingEntity entity) {
        float health = entity.getHealth();
        if (!Float.isFinite(health)) return 0.0F;
        float maxHealth;
        try {
            maxHealth = entity.getMaxHealth();
        } catch (Throwable t) {
            // 实体尚在构造中（attribute 表未填充）时 getMaxHealth() 会抛 NPE。
            // 此场景下退化为原版语义：不做折叠，直接返回原始血量。
            return health;
        }
        if (!Float.isFinite(maxHealth)) return health;
        return Math.max(0.0F, Math.min(health, maxHealth + HealthDeltaStorage.get(entity)));
    }
}
