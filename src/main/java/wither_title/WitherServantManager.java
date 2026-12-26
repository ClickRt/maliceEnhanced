package wither_title;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.WitherSkeleton;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.ForgeEventFactory;

import java.util.List;

final class WitherServantManager {
    private WitherServantManager() {
    }

    static void handleT6SustainUndefined(WitherBoss wither, ServerLevel serverLevel) {
        // 每只凋零仅触发一次：首次半血 → 大爆炸 + 召唤 4 只仆从凋灵骷髅
        if (!wither.getPersistentData().getBoolean(WitherTitleHelper.T6_FIRED_KEY)) {
            if (wither.getHealth() > wither.getMaxHealth() * 0.5F) return;
            wither.getPersistentData().putBoolean(WitherTitleHelper.T6_FIRED_KEY, true);

            // 大爆炸
            serverLevel.explode(wither, wither.position().x, wither.position().y, wither.position().z, 7.0F, Level.ExplosionInteraction.MOB);

            for (int i = 0; i < 4; i++) {
                summonWitherSkeleton(wither);
            }
        }

        // 仆从管理（Goety 式）：每 SERVANT_MANAGE_INTERVAL tick 扫描一次——寿命到期消散 + 继承主人仇恨
        if (wither.tickCount % WitherTitleHelper.SERVANT_MANAGE_INTERVAL == 0) {
            LivingEntity masterTarget = wither.getTarget();
            AABB manageRange = wither.getBoundingBox().inflate(WitherTitleHelper.SERVANT_MANAGE_RANGE);
            for (WitherSkeleton servant : serverLevel.getEntitiesOfClass(WitherSkeleton.class, manageRange,
                    s -> WitherTitleHelper.isWitherServant(s, wither.getUUID()))) {
                tickServantLifetime(servant);
                if (!servant.isRemoved()) {
                    inheritMasterTarget(servant, wither, masterTarget);
                }
            }
        }

        // 自身 10 格内存在 >=1 只该凋零的仆从骷髅 → 每秒恢复 1 点生命值
        if (wither.tickCount % 20 == 0) {
            AABB range = wither.getBoundingBox().inflate(10.0D);
            List<WitherSkeleton> skeletons = serverLevel.getEntitiesOfClass(WitherSkeleton.class, range,
                    s -> WitherTitleHelper.isWitherServant(s, wither.getUUID()));
            if (!skeletons.isEmpty()) {
                wither.heal(1.0F);
            }
        }
    }

    /**
     * Goety setLimitedLife 同思路：仆从寿命到期自动消散（带烟雾+音效提示）。
     * 未写到期时间戳（旧存档/配置为永久）时不做处理。
     */
    private static void tickServantLifetime(WitherSkeleton servant) {
        CompoundTag data = servant.getPersistentData();
        if (!data.contains(WitherTitleHelper.WITHER_SERVANT_EXPIRE_KEY)) return;
        if (servant.level().getGameTime() < data.getLong(WitherTitleHelper.WITHER_SERVANT_EXPIRE_KEY)) return;
        if (servant.level() instanceof ServerLevel sl) {
            sl.sendParticles(ParticleTypes.LARGE_SMOKE, servant.getX(),
                    servant.getY() + servant.getBbHeight() * 0.5D, servant.getZ(),
                    14, 0.3D, 0.5D, 0.3D, 0.04D);
            servant.playSound(SoundEvents.WITHER_SKELETON_AMBIENT, 0.7F, 0.8F);
        }
        servant.discard();
    }

    /**
     * 仆从自身无有效目标时继承主人仇恨（Goety Owned 同思路）；
     * 绝不对主人产生仇恨（误伤反咬兜底）。
     */
    private static void inheritMasterTarget(WitherSkeleton servant, WitherBoss wither, LivingEntity masterTarget) {
        if (servant.getTarget() == wither) {
            servant.setTarget(null);
            servant.setLastHurtByMob(null);
            return;
        }
        LivingEntity cur = servant.getTarget();
        boolean needInherit = cur == null || !cur.isAlive() || cur == wither;
        boolean validMasterTarget = masterTarget != null && masterTarget.isAlive() && masterTarget != wither
                && !WitherTitleHelper.isWitherServant(masterTarget, wither.getUUID());
        if (needInherit && validMasterTarget) {
            servant.setTarget(masterTarget);
        }
    }

    static void handleTitle6Sustain(WitherBoss wither) {
        CompoundTag data = wither.getPersistentData();
        if (!data.getBoolean(WitherTitleHelper.T6_FIRED_KEY)) {
            // 每只凋零仅触发一次：生命值降为一半时
            if (wither.getHealth() <= wither.getMaxHealth() * 0.5F) {
                data.putBoolean(WitherTitleHelper.T6_FIRED_KEY, true);
                boolean griefing = ForgeEventFactory.getMobGriefingEvent(wither.level(), wither);
                wither.level().explode(wither, wither.getX(), wither.getY(), wither.getZ(), 7.0F, false,
                        griefing ? Level.ExplosionInteraction.MOB : Level.ExplosionInteraction.NONE);
                for (int i = 0; i < 4; i++) {
                    summonWitherSkeleton(wither);
                }
            }
            return;
        }
        // 自身 10 格内存在 >=1 只该凋零的仆从骷髅时，每秒恢复 1 点生命值
        if (wither.tickCount % 20 != 0) return;
        List<WitherSkeleton> servants = wither.level().getEntitiesOfClass(WitherSkeleton.class,
                wither.getBoundingBox().inflate(10.0D),
                s -> WitherTitleHelper.isWitherServant(s, wither.getUUID()));
        if (!servants.isEmpty()) {
            wither.heal(1.0F);
            LivingEntity target = wither.getTarget();
            for (WitherSkeleton servant : servants) {
                // 纠偏：仆从绝不对主人产生仇恨（误伤反咬兜底）
                if (servant.getTarget() == wither) {
                    servant.setTarget(null);
                    servant.setLastHurtByMob(null);
                    continue;
                }
                if (target != null && servant.getTarget() == null) {
                    servant.setTarget(target);
                }
            }
        }
    }

    /**
     * 头衔6 仆从凋灵骷髅：
     * 认召唤的凋零为主人；自带 抗性提升I / 速度II / 生命恢复II（各30秒）；
     * 全套随机附魔钻石甲 + 随机附魔钻石剑；最大血量 60。
     */
    private static void summonWitherSkeleton(WitherBoss wither) {
        if (!(wither.level() instanceof ServerLevel serverLevel)) return;
        RandomSource random = serverLevel.getRandom();
        UndefinedWitherServant skeleton =
                new UndefinedWitherServant(WitherTitleEntities.UNDEFINED_WITHER_SERVANT.get(), serverLevel);
        skeleton.setPos(wither.getX() + (random.nextDouble() - 0.5D) * 4.0D,
                wither.getY(), wither.getZ() + (random.nextDouble() - 0.5D) * 4.0D);
        skeleton.getPersistentData().putUUID(WitherTitleHelper.WITHER_OWNER_KEY, wither.getUUID());
        skeleton.finalizeSpawn(serverLevel, serverLevel.getCurrentDifficultyAt(skeleton.blockPosition()),
                MobSpawnType.MOB_SUMMONED, (SpawnGroupData) null, null);
        equipEnchanted(skeleton, EquipmentSlot.HEAD, Items.DIAMOND_HELMET, random);
        equipEnchanted(skeleton, EquipmentSlot.CHEST, Items.DIAMOND_CHESTPLATE, random);
        equipEnchanted(skeleton, EquipmentSlot.LEGS, Items.DIAMOND_LEGGINGS, random);
        equipEnchanted(skeleton, EquipmentSlot.FEET, Items.DIAMOND_BOOTS, random);
        equipEnchanted(skeleton, EquipmentSlot.MAINHAND, Items.DIAMOND_SWORD, random);
        AttributeInstance maxHealth = skeleton.getAttribute(Attributes.MAX_HEALTH);
        if (maxHealth != null) {
            maxHealth.setBaseValue(60.0D);
        }
        skeleton.setHealth(60.0F);
        // Goety 式有限生命：写入到期 gameTime（配置为 0 则永久，保持旧行为）
        int lifetime = WitherTitleConfig.servantLifetimeTicks();
        if (lifetime > 0) {
            skeleton.getPersistentData().putLong(WitherTitleHelper.WITHER_SERVANT_EXPIRE_KEY,
                    serverLevel.getGameTime() + lifetime);
        }
        // 自带增益：抗性提升I、速度II、生命恢复II（各 30 秒 = 600 tick）
        int buffTicks = 30 * 20;
        skeleton.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, buffTicks, 0));
        skeleton.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, buffTicks, 1));
        skeleton.addEffect(new MobEffectInstance(MobEffects.REGENERATION, buffTicks, 1));
        // 立即继承主人当前目标（setTarget 内置拒绝主人/同主仆从，安全）
        skeleton.setTarget(wither.getTarget());
        serverLevel.addFreshEntity(skeleton);
    }

    private static void equipEnchanted(WitherSkeleton skeleton, EquipmentSlot slot, Item item, RandomSource random) {
        ItemStack stack = new ItemStack(item);
        EnchantmentHelper.enchantItem(random, stack, 15 + random.nextInt(16), false);
        skeleton.setItemSlot(slot, stack);
    }
}
