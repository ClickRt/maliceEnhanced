package weapon;

import com.enchantmentSkill.compat.EntityRelations;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.level.Level;
import wither_title.WitherTitleHelper;

public final class SoulHit {
    private static final float BONUS_MAX_HEALTH_DAMAGE = 0.1f;
    private static final float MAX_HEALTH_REDUCTION = 0.02f;
    private static final float MIN_MAX_HEALTH = 1.0f;
    private static final UUID MAX_HP_REDUCTION_UUID = UUID.fromString("7e3c9b1a-4d62-4f80-9c2e-8a1b0d5e6f73");
    private static final Map<UUID, Double> MAX_HP_REDUCTIONS = new HashMap<UUID, Double>();

    private SoulHit() {}

    public static Entity resolveTarget(Entity target) {
        return EntityRelations.hitTarget(target);
    }

    public static boolean apply(Level level, Entity owner, DamageSource source, Entity target, float damage) {
        return SoulHit.apply(level, owner, source, target, damage, 0.1f);
    }

    public static boolean apply(Level level, Entity owner, DamageSource source, Entity target, float damage, float bonusMaxHealthRatio) {
        WitherBoss wither;
        LivingEntity livingOwner;
        LivingEntity entity;
        LivingEntity living;
        if (level.isClientSide()) {
            return true;
        }
        if (damage <= 0.0f) {
            return false;
        }
        LivingEntity livingEntity = living = target instanceof LivingEntity ? (entity = (LivingEntity)target) : null;
        if (living == null) {
            return target.hurt(source, damage);
        }
        LivingEntity attacker = owner instanceof LivingEntity ? (livingOwner = (LivingEntity)owner) : living;
        float maxHealth = living.getMaxHealth();
        float total = damage + maxHealth * bonusMaxHealthRatio;
        if (living instanceof WitherBoss && WitherTitleHelper.isUndefinedWither(wither = (WitherBoss)living)) {
            boolean applied = SoulSwordEventHandler.applyPureMaliceDamage(living, attacker, total);
            if (applied) {
                SoulHit.reduceMaxHealth(living);
                SoulSwordEventHandler.tryForceKillIfBelowThreshold(living, attacker);
            }
            return applied;
        }
        boolean applied = SoulSwordEventHandler.applyWeaponSoulDamage(living, attacker, total, true);
        if (applied) {
            if (living instanceof EnderDragon) {
                SoulHit.accumulateMaxHealthCut(living, total);
            } else {
                SoulHit.reduceMaxHealth(living);
            }
            SoulSwordEventHandler.tryForceKillIfBelowThreshold(living, attacker);
        }
        return applied;
    }

    public static void clearMaxHpReduction(UUID id) {
        MAX_HP_REDUCTIONS.remove(id);
    }

    private static void reduceMaxHealth(LivingEntity target) {
        double currentMax = target.getMaxHealth();
        double extra = Math.max(0.0, currentMax - Math.max(1.0, currentMax * 0.9800000004470348));
        if (extra > 0.0) {
            SoulHit.accumulateMaxHealthCut(target, extra);
        }
    }

    private static void accumulateMaxHealthCut(LivingEntity target, double cut) {
        AttributeInstance maxHp = target.getAttribute(Attributes.MAX_HEALTH);
        if (maxHp == null || cut <= 0.0) {
            return;
        }
        double cap = Math.max(0.0, maxHp.getBaseValue() - 1.0);
        UUID id = target.getUUID();
        double total = Math.min(cap, MAX_HP_REDUCTIONS.getOrDefault(id, 0.0) + cut);
        MAX_HP_REDUCTIONS.put(id, total);
        maxHp.removeModifier(MAX_HP_REDUCTION_UUID);
        maxHp.addPermanentModifier(new AttributeModifier(MAX_HP_REDUCTION_UUID, "SoulProjectile maxHP reduction", -total, AttributeModifier.Operation.ADDITION));
        if (target.getHealth() > target.getMaxHealth()) {
            target.setHealth(target.getMaxHealth());
        }
    }
}
