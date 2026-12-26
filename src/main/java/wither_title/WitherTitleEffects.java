package wither_title;

import com.enchantmentSkill.mixin.WitherBossAccessor;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.WitherSkeleton;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Per-title effects and aggro reflection for ordinary and undefined Withers. */
final class WitherTitleEffects {
    private static final UUID T1_ARMOR_UUID = UUID.fromString("5c1a6b6e-0001-4a30-9d21-3d0b0e7a0001");
    private static final UUID T1_TOUGHNESS_UUID = UUID.fromString("5c1a6b6e-0002-4a30-9d21-3d0b0e7a0002");
    private static final AttributeModifier T1_ARMOR =
            new AttributeModifier(T1_ARMOR_UUID, "wither_title_1_armor", 4.0D, AttributeModifier.Operation.ADDITION);
    private static final AttributeModifier T1_TOUGHNESS =
            new AttributeModifier(T1_TOUGHNESS_UUID, "wither_title_1_toughness", 4.0D, AttributeModifier.Operation.ADDITION);

    private static final Map<UUID, int[]> COOLDOWN_SNAPSHOT = new HashMap<>();


    /**
     * 防御机制：自动对产生仇恨的实体产生仇恨
     * 检测64格内对未定义凋灵有仇恨的实体，未定义凋灵也对它们产生仇恨
     * 排除创造模式玩家
     */
    static void handleAggroReflection(WitherBoss wither, ServerLevel serverLevel) {
        // 如果未定义凋灵已经有目标，跳过
        if (wither.getTarget() != null) return;

        // 检查128格范围内的实体
        AABB aggroRange = wither.getBoundingBox().inflate(128.0D);
        List<LivingEntity> nearbyEntities = serverLevel.getEntitiesOfClass(
                LivingEntity.class, aggroRange,
                e -> e.isAlive() && !(e instanceof WitherBoss));

        LivingEntity nearestAttacker = null;
        double nearestDist = Double.MAX_VALUE;

        for (LivingEntity entity : nearbyEntities) {
            // 排除创造/旁观模式玩家（旁观玩家不可被选为目标）
            if (entity instanceof Player player && (player.isCreative() || player.isSpectator())) {
                continue;
            }
            // 排除自己的仆从骷髅（杜绝仆从被误记为仇恨源）
            if (entity instanceof WitherSkeleton servant && WitherTitleHelper.isWitherServant(servant, wither.getUUID())) {
                continue;
            }

            // 检查实体是否对未定义凋灵有仇恨
            boolean isAggro = false;

            // 检查1：实体的目标是未定义凋灵（Mob类型）
            if (entity instanceof net.minecraft.world.entity.Mob mob) {
                if (mob.getTarget() == wither) {
                    isAggro = true;
                }
            }

            // 检查2：玩家正在攻击未定义凋灵（主手或副手持武器，且在攻击范围内）
            if (entity instanceof Player player) {
                // 玩家对未定义凋灵造成过伤害（通过 lastHurtMob 判断）
                if (player.getLastHurtMob() == wither) {
                    isAggro = true;
                }
                // 玩家正在看向未定义凋灵且距离很近（简化检测）
                double dist = player.distanceTo(wither);
                if (dist < 10.0D && player.getAttackStrengthScale(0.5F) > 0.9F) {
                    // 玩家有攻击准备且距离近，可能在攻击
                    isAggro = true;
                }
            }

            // 检查3：实体最近对未定义凋灵造成过伤害（任何LivingEntity）
            if (entity.getLastHurtMob() == wither) {
                isAggro = true;
            }

            // 如果检测到仇恨，记录最近的攻击者
            if (isAggro) {
                double dist = entity.distanceTo(wither);
                if (dist < nearestDist) {
                    nearestDist = dist;
                    nearestAttacker = entity;
                }
            }
        }

        // 如果找到攻击者，未定义凋灵对最近的攻击者产生仇恨
        if (nearestAttacker != null) {
            wither.setTarget(nearestAttacker);
        }
    }

    static void applyT1Armor(WitherBoss wither) {
        AttributeInstance armor = wither.getAttribute(Attributes.ARMOR);
        AttributeInstance toughness = wither.getAttribute(Attributes.ARMOR_TOUGHNESS);
        if (armor != null && armor.getModifier(T1_ARMOR_UUID) == null) {
            armor.addPermanentModifier(T1_ARMOR);
        }
        if (toughness != null && toughness.getModifier(T1_TOUGHNESS_UUID) == null) {
            toughness.addPermanentModifier(T1_TOUGHNESS);
        }
    }

    private static void handleT6SustainUndefined(WitherBoss wither, ServerLevel serverLevel) {
        WitherServantManager.handleT6SustainUndefined(wither, serverLevel);
    }

    static void handleTitle1Shield(WitherBoss wither) {
        if (wither.tickCount % 20 != 0) return;
        AttributeInstance armor = wither.getAttribute(Attributes.ARMOR);
        if (armor != null && armor.getModifier(T1_ARMOR_UUID) == null) {
            armor.addPermanentModifier(T1_ARMOR);
        }
        AttributeInstance toughness = wither.getAttribute(Attributes.ARMOR_TOUGHNESS);
        if (toughness != null && toughness.getModifier(T1_TOUGHNESS_UUID) == null) {
            toughness.addPermanentModifier(T1_TOUGHNESS);
        }
        if (wither.level() instanceof ServerLevel serverLevel && wither.tickCount % 40 == 0) {
            WitherTitleHelper.spawnSphereParticles(serverLevel, wither, ParticleTypes.END_ROD, 2.2D, 16, 0.02D);
        }
    }

    private static void handleTitle6Sustain(WitherBoss wither) {
        WitherServantManager.handleTitle6Sustain(wither);
    }

    static void handleTitle10Cluster(WitherBoss wither) {
        int[] next = ((WitherBossAccessor) wither).getNextHeadUpdate();
        int[] snap = COOLDOWN_SNAPSHOT.computeIfAbsent(wither.getUUID(), k -> new int[2]);
        for (int i = 0; i < next.length; i++) {
            int cur = next[i];
            int remaining = cur - wither.tickCount;
            if (remaining > 0 && snap[i] != cur) {
                if (WitherTitleHelper.isUndefinedWither(wither) && WitherDiveController.isUndefinedCharging(wither)) {
                    cur = wither.tickCount + remaining * 5 / 2;
                } else {
                    cur = wither.tickCount + remaining / 2;
                }
                next[i] = cur;
            }
            snap[i] = cur;
        }
    }

    static void handleTitle11Revival(WitherBoss wither) {
        if (wither.tickCount % 20 == 0 && wither.isPowered()) {
            wither.heal(5.0F);
        }
    }


    static void cleanupCooldownSnapshot(MinecraftServer server, long gameTime) {
        if (gameTime % 200 == 0 && !COOLDOWN_SNAPSHOT.isEmpty()) {
            COOLDOWN_SNAPSHOT.keySet().removeIf(uuid -> {
                Entity e = server.overworld().getEntity(uuid);
                return e == null || e.isRemoved();
            });
        }
    }
}