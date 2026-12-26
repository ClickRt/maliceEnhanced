package com.enchantmentSkill.health;

import com.enchantmentSkill.compat.HealthStorageTraits;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import wither_title.WitherTitleHelper;

/** Applies and verifies a damage offset in this mod's own health storage. */
public final class HealthDeltaBridge {
    private static final float MIN_MOVEMENT = 0.001F;

    private HealthDeltaBridge() {}

    public static boolean useOwnStorage(LivingEntity entity) {
        if (entity == null || entity instanceof Player) return false;
        return !(entity instanceof WitherBoss wither && WitherTitleHelper.isUndefinedWither(wither));
    }

    public static boolean applyDamageVerified(LivingEntity entity, float amount) {
        if (!useOwnStorage(entity) || entity.level().isClientSide() || HealthStorageTraits.customDataWriter(entity)
                || !(amount > 0.0F) || !Float.isFinite(amount)) return false;

        float before = entity.getHealth();
        float maximum = entity.getMaxHealth();
        float previous = HealthDeltaStorage.get(entity);
        if (!Float.isFinite(before) || before <= 0.0F || !Float.isFinite(maximum)
                || !Float.isFinite(previous)) return false;

        float expected = Math.max(0.0F, before - amount);
        float delta = Math.min(previous, expected - maximum);
        if (!HealthDeltaStorage.set(entity, delta)) return false;

        boolean verified = false;
        try {
            float after = entity.getHealth();
            verified = Float.isFinite(after) && after < before - MIN_MOVEMENT
                    && Math.abs(after - expected) <= Math.max(MIN_MOVEMENT, Math.ulp(maximum));
            return verified;
        } finally {
            if (!verified) HealthDeltaStorage.set(entity, previous);
        }
    }
}
