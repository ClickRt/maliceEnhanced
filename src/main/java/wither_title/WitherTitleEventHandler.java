package wither_title;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.WitherSkeleton;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingHealEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = "malice_enhanced", bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class WitherTitleEventHandler {
    private static final ThreadLocal<Boolean> EXTRA_DAMAGE = ThreadLocal.withInitial(() -> false);

    public static boolean isFatalHealth(WitherBoss wither) {
        return WitherGuard.isFatalHealth(wither);
    }

    public static boolean isSkullFireSuppressed(WitherBoss wither) {
        return WitherDiveController.isSkullFireSuppressed(wither);
    }

    public static boolean isUndefinedOutOfCombat(WitherBoss wither) {
        return WitherDiveController.isUndefinedOutOfCombat(wither);
    }

    public static void tickUndefinedPostAi(WitherBoss wither) {
        WitherDiveController.tickUndefinedPostAi(wither);
    }

    /** 强制结束当前冲撞（打断用，例如进入新星演出前）。 */
    public static void forceEndDive(WitherBoss wither) {
        WitherDiveController.forceEndDive(wither);
    }

    /** Returns the undefined Wither owner of a damage source, if it has one. */
    public static WitherBoss getUndefinedAttacker(DamageSource source, boolean includeSkull) {
        return WitherGuard.getUndefinedAttacker(source, includeSkull);
    }

    public static boolean isUndefinedAttackGuarded() {
        return WitherGuard.isUndefinedAttackGuarded();
    }

    public static void beginUndefinedSkullHit(WitherBoss wither, LivingEntity target) {
        WitherGuard.beginUndefinedSkullHit(wither, target);
    }

    public static void finishUndefinedSkullHit(WitherBoss wither, LivingEntity target, float soulDamage) {
        WitherGuard.finishUndefinedSkullHit(wither, target, soulDamage);
    }

    public static void completeUndefinedSkullHits(WitherBoss wither) {
        WitherGuard.completeUndefinedSkullHits(wither);
    }

    public static boolean attackUndefinedSoul(WitherBoss wither, LivingEntity target, float damage) {
        return WitherGuard.attackUndefinedSoul(wither, target, damage);
    }

    public static boolean attackUndefinedHurt(WitherBoss wither, LivingEntity target,
                                              float damage, DamageSource source) {
        return WitherGuard.attackUndefinedHurt(wither, target, damage, source);
    }

    public static void completeUndefinedHurt(WitherBoss wither, LivingEntity target,
                                             float healthBefore, boolean applied) {
        WitherGuard.completeUndefinedHurt(wither, target, healthBefore, applied);
    }

    public static void onWitherSkullDiscarded(WitherSkull skull) {
        WitherDiveController.onWitherSkullDiscarded(skull);
    }

    public static void tryFarDive(WitherBoss wither) {
        WitherDiveController.tryFarDive(wither);
    }

    public static void tickUndefinedDive(WitherBoss wither) {
        WitherDiveController.tickUndefinedDive(wither);
    }

    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        WitherTitleAssignment.onJoinLevel(event);
    }

    /**
     * 头颅被外部吞掉（没走 onHit）时计入俯冲窗口。
     * 正常碰撞会先打上 NaturalHit，超时自毁（>=400 tick）不计入。
     */
    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        Entity entity = event.getEntity();
        if (event.getLevel().isClientSide()) return;

        if (entity instanceof WitherBoss wither) {
            Entity.RemovalReason reason = wither.getRemovalReason();
            // 外部摘除需要保留原账本和复活引用。合法卸载可能在 isAlive 改变前发出。
            if (reason != null && (!reason.shouldDestroy() || WitherTitleHelper.isSelfRemovalAllowed())) {
                WitherDiveController.clear(wither.getUUID());
                WitherPhaseNova.forget(wither.getUUID());
                WitherGuard.releaseUndefinedChunk(wither.getUUID(), wither.getServer());
                WitherTitleHelper.unregisterLiveWither(wither);
            }
            return;
        }
        if (!(entity instanceof WitherSkull skull)) return;
        if (skull.getRemovalReason() != Entity.RemovalReason.DISCARDED) return;
        WitherDiveController.onWitherSkullDiscarded(skull);
    }

    // ==================== 受伤处理 ====================

    /**
     * 头衔9 坍缩力场：被标记的蓝色凋零之首（攻击实体或碰撞方块）爆炸后，
     * 在爆炸位置生成引力奇点 —— 原版粒子球体（1格半径），吸力半径10格，
     * 持续吸引除凋零外其余实体；被困住的实体受到的伤害 +50%（isMarkedBySingularity）。
     */
    @SubscribeEvent
    public static void onSkullExplosion(ExplosionEvent.Detonate event) {
        if (event.getLevel().isClientSide()) return;
        Explosion explosion = event.getExplosion();
        if (!(explosion.getDirectSourceEntity() instanceof WitherSkull skull)) return;
        if (!skull.getPersistentData().getBoolean(WitherTitleHelper.SINGULARITY_SKULL_KEY)) return;
        // 消费标记：一次爆炸只生成一个奇点
        skull.getPersistentData().putBoolean(WitherTitleHelper.SINGULARITY_SKULL_KEY, false);
        if (!(event.getLevel() instanceof ServerLevel serverLevel)) return;

        Vec3 pos = explosion.getPosition();
        UUID owner = skull.getOwner() instanceof WitherBoss wither ? wither.getUUID() : null;
        GravitySingularityEntity singularity = new GravitySingularityEntity(serverLevel, pos.x, pos.y, pos.z, owner);
        singularity.setPullRadius(5.0D);
        serverLevel.addFreshEntity(singularity);
    }

    /**
     * 凋零之首爆炸的"演出版"：蓝色之首（冰系头衔3/未定义）炸出霜环，普通之首（火系头衔13/未定义）炸出余烬环。
     * 与上面的奇点生成互不干扰。
     */
    @SubscribeEvent
    public static void onSkullExplosionShow(ExplosionEvent.Detonate event) {
        if (event.getLevel().isClientSide()) return;
        if (!(event.getLevel() instanceof ServerLevel serverLevel)) return;
        if (!(event.getExplosion().getDirectSourceEntity() instanceof WitherSkull skull)) return;
        if (!(skull.getOwner() instanceof WitherBoss wither)) return;
        int title = WitherTitleHelper.getTitleId(wither);
        boolean undefined = WitherTitleHelper.isUndefinedWither(wither);
        Vec3 pos = event.getExplosion().getPosition();
        if (skull.isDangerous()) {
            if (title == 3 || undefined) WitherTitleShow.frostBurst(serverLevel, pos);
        } else if (title == 13 || undefined) {
            WitherTitleShow.emberBurst(serverLevel, pos, 2.0F);
        }
    }

    /**
     * 凋零之首爆炸击飞压制：头衔/未定义凋灵的凋零之首连发命中（尤其飞行实体）会累积向上的
     * 爆炸击退，把目标抛到 20+ 格高，而 5 格限高的凋灵追不上。命中后把垂直速度钳到 0.6
     * （约 2~3 格高），水平击退不变。立即钳 + 下 tick 再钳，兼容 Forge 击退结算时序。
     */
    @SubscribeEvent
    public static void onSkullExplosionLaunch(ExplosionEvent.Detonate event) {
        if (event.getLevel().isClientSide()) return;
        if (!(event.getExplosion().getDirectSourceEntity() instanceof WitherSkull skull)) return;
        if (!(skull.getOwner() instanceof WitherBoss wither)) return;
        if (!WitherTitleHelper.hasTitle(wither)) return;
        List<Entity> affected = event.getAffectedEntities();
        if (affected.isEmpty()) return;
        List<Entity> targets = new java.util.ArrayList<>(affected);
        clampSkullUpwardVelocity(targets);
        if (event.getLevel() instanceof ServerLevel serverLevel) {
            serverLevel.getServer().tell(new TickTask(serverLevel.getServer().getTickCount() + 1,
                    () -> clampSkullUpwardVelocity(targets)));
        }
    }

    private static void clampSkullUpwardVelocity(List<Entity> entities) {
        for (Entity entity : entities) {
            if (!entity.isAlive()) continue;
            Vec3 motion = entity.getDeltaMovement();
            if (motion.y > 0.6D) {
                entity.setDeltaMovement(motion.x, 0.6D, motion.z);
                if (entity instanceof net.minecraft.server.level.ServerPlayer player) {
                    player.connection.send(new ClientboundSetEntityMotionPacket(player));
                }
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingAttack(LivingAttackEvent event) {
        if (!(event.getEntity() instanceof WitherBoss wither)) return;
        if (!WitherTitleHelper.isUndefinedWither(wither)) return;
        if (WitherGuard.isNativeFailClosed()) {
            event.setCanceled(true);
            return;
        }
        // 与 hurt() HEAD/复活判定同一准入：环境/命令伤害不进入未定义凋灵的战斗扣血链，
        // 也不得在结算阶段触发残血尾杀。
        if (!WitherTitleHelper.isLegitHurtAllowed(wither, event.getSource(), event.getAmount())) {
            event.setCanceled(true);
            return;
        }
        // 激活当 tick 放行：同 tick 多段伤害由数据层每 tick 预算分摊
        if (WitherTitleHelper.isHurtDefendBlocking(wither)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingDamage(LivingDamageEvent event) {
        if (!(event.getEntity() instanceof WitherBoss wither)) return;
        if (!WitherTitleHelper.isUndefinedWither(wither)) return;
        if (WitherTitleHelper.isHurtDefendBlocking(wither)) {
            event.setAmount(0.0F);
        }
    }

    @SubscribeEvent
    public static void onLivingHeal(LivingHealEvent event) {
        if (event.getAmount() >= 0.0F) return;
        if (!(event.getEntity() instanceof WitherBoss wither)) return;
        if (!WitherTitleHelper.isUndefinedWither(wither)) return;
        if (WitherTitleHelper.isHurtDefendBlocking(wither)) {
            event.setAmount(0.0F);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingHurt(LivingHurtEvent event) {
        if (EXTRA_DAMAGE.get()) return;
        LivingEntity target = event.getEntity();
        DamageSource source = event.getSource();

        WitherGuard.applyUndefinedAttackMultiplier(event, target, source);

        // 未定义凋灵半血后：其造成的任何伤害（俯冲近战、头颅爆炸溅射等）都给目标挂上治疗压制
        // （普通回血 -50%，setHealth/数据层直写 -80%，2s）；头颅直击另在 WitherSkullMixin 里补标记。
        // 伤害来源可能是凋灵本身（俯冲/爆炸 causing），也可能是凋灵之首（爆炸 direct）。
        WitherBoss healSuppressionAttacker = null;
        if (source.getEntity() instanceof WitherBoss wb) {
            healSuppressionAttacker = wb;
        } else if (source.getDirectEntity() instanceof WitherSkull sk && sk.getOwner() instanceof WitherBoss wb2) {
            healSuppressionAttacker = wb2;
        }
        if (healSuppressionAttacker != null && healSuppressionAttacker != target
                && WitherTitleHelper.isUndefinedWither(healSuppressionAttacker)
                && WitherTitleHelper.isAtOrBelowHalfHealth(healSuppressionAttacker)) {
            WitherTitleHelper.markHealSuppression(target);
        }

        // 未定义凋灵致命伤害拦截 - 使用 外部 Mod 风格的锁血机制
        if (target instanceof WitherBoss wither && WitherTitleHelper.isUndefinedWither(wither)) {
            // 共享准入判定：/kill、虚空、岩浆/无实体环境伤害、创造/旁观玩家、跨维度/已移除攻击者
            // 都不是正规战斗伤害，不能驱动“残血致死判定”把 UNDEFINED_FINAL_SKILL 置真。
            // 与 hurt() HEAD 的 beginLegitHurtScope 使用同一纯谓词，避免事件层与数据层口径不一致。
            if (!WitherTitleHelper.isLegitHurtAllowed(wither, source, event.getAmount())) {
                // 常规环境伤害静默丢弃；仅这里保留疑似命令的 40 tick 限频告警，
                // onLivingAttack 之前只做同一准入判定，不重复计数/刷屏。
                if (WitherTitleHelper.isCommandSource()) {
                    WitherTitleHelper.logSuspiciousHurtAttempt(wither, source, event.getAmount());
                }
                event.setCanceled(true);
                return;
            }

            // 安全检查：确保SynchedEntityData已经注册
            try {
                // 尝试访问数据，如果失败则跳过锁血检查
                wither.getEntityData().get(WitherTitleHelper.UNDEFINED_FINAL_SKILL);
            } catch (Exception e) {
                // 数据还没有注册，跳过本次锁血检查
                return;
            }

            // 检查是否已经进入尾杀阶段（通过 EntityData 判断）
            if (wither.getEntityData().get(WitherTitleHelper.UNDEFINED_FINAL_SKILL)) {
                event.setCanceled(true);
                return;
            }

            // 显示血量可能已被外部直写压低：
            // 先还原成隐藏真血，否则下面的致死判定会拿"假 0 血"直接触发尾杀
            WitherTitleHelper.repairDisplayHealth(wither);

            // 受伤后 30 tick 自定义无敌：后续伤害在事件层直接取消
            // （激活当 tick 放行：同 tick 多段伤害由数据层每 tick 预算分摊）
            if (WitherTitleHelper.isHurtDefendBlocking(wither)) {
                event.setCanceled(true);
                return;
            }

            // 检测致命伤害：必须用"限伤夹紧后"的伤害。
            // 事件层的 amount 是护甲结算前的原始值（LivingEntity.hurt → actuallyHurt →
            // ForgeHooks.onLivingHurt），直接拿它判断会让一刀超大伤害绕过 20 点限伤
            // 直接触发尾杀。夹紧口径与数据层 WitherTitleHealthCapMixin 保持一致：
            // 单段夹 20，且受当 tick 剩余预算约束（同 tick 多段共享 20 点，先到先得）。
            float actualDamage = Math.min(Math.min(event.getAmount(), WitherTitleConfig.hurtLimit()),
                    WitherTitleHelper.getRemainingTickBudget(wither));
            float referenceHealth = Math.max(wither.getHealth(), WitherTitleHelper.getHiddenHp(wither));
            float remainingHealth = referenceHealth - actualDamage;
            if (remainingHealth <= 0) {
                event.setCanceled(true);
                WitherFinalSkill.beginFromLethalHurt(wither);
                return;
            }

            // 事件层也要夹紧：数据层混入万一失效，这一行是最后的限伤。
            // （注意：列表里某些模组会 post 完 LivingHurtEvent 就丢弃结果，
            //   所以事件层只对走 hurt() 的路径有效，直写路径仍需 tick 对账兜底）
            event.setAmount(actualDamage);
        }

        if (target.level().isClientSide) return;

        // 仆从凋灵骷髅被主人（或主人的凋灵之首）波及 → 免伤并清除仇恨记忆
        // 防止 HurtByTargetGoal 反咬主人（否则骷髅挡弹被打后反噬未定义凋灵）
        if (target instanceof WitherSkeleton servant
                && source.getEntity() instanceof WitherBoss owner
                && WitherTitleHelper.isWitherServant(servant, owner.getUUID())) {
            event.setCanceled(true);
            servant.setTarget(null);
            servant.setLastHurtByMob(null);
            return;
        }

        if (target instanceof WitherBoss wither) {
            int title = WitherTitleHelper.getTitleId(wither);
            boolean undefined = WitherTitleHelper.isUndefinedWither(wither);

            if (title == 1 || undefined) {
                if (source.getDirectEntity() instanceof AbstractArrow) {
                    event.setCanceled(true);
                    return;
                }
                event.setAmount(event.getAmount() * 0.9F);
            }
            if (title == 2 || undefined) {
                if (WitherEscapeController.tryTeleportOnHurt(wither, source)) {
                    event.setCanceled(true);
                }
            }
            if ((title == 4 || undefined) && source.getEntity() instanceof LivingEntity attacker) {
                if (EnchantmentHelper.getEnchantmentLevel(Enchantments.SMITE, attacker) > 0) {
                    wither.getPersistentData().putLong(WitherTitleHelper.SMITE_EXPIRE_KEY,
                            wither.level().getGameTime() + 100);
                    // T11 半血恢复独立压制（1 秒 = 20 tick）
                    wither.getPersistentData().putLong(WitherTitleHelper.T11_SMITE_EXPIRE_KEY,
                            wither.level().getGameTime() + 20);
                }
            }
            // Goety 式仆从护卫：未定义凋灵被生物攻击 → 32 格内仆从立即锁定攻击者
            if (undefined && wither.level() instanceof ServerLevel sl
                    && source.getEntity() instanceof LivingEntity attacker
                    && !(attacker instanceof WitherBoss)
                    && !(attacker instanceof Player p && (p.isCreative() || p.isSpectator()))
                    && !WitherTitleHelper.isWitherServant(attacker, wither.getUUID())) {
                for (WitherSkeleton servant : sl.getEntitiesOfClass(WitherSkeleton.class,
                        wither.getBoundingBox().inflate(WitherTitleHelper.SERVANT_MANAGE_RANGE),
                        s -> WitherTitleHelper.isWitherServant(s, wither.getUUID()))) {
                    servant.setTarget(attacker);
                }
            }
        }

        if (source.getDirectEntity() instanceof WitherSkull skull
                && skull.getOwner() instanceof WitherBoss wither
                && !target.is(wither)) {
            int title = WitherTitleHelper.getTitleId(wither);
            boolean undefined = WitherTitleHelper.isUndefinedWither(wither);
            if (title == 3 || undefined) {
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 100, skull.isDangerous() ? 1 : 0), wither);
            }
            if (title == 4 || undefined) {
                if (!smiteLockout(wither)) {
                    wither.heal(2.0F);
                }
            }
            if (title == 5 || undefined) {
                // 演出版落雷：先在地上画预警圈（1 秒），目标还在圈里才结算伤害并劈下闪电
                float lightningDamage = target.getMaxHealth() * 0.1F;
                boolean foreignHurt = WitherTitleHelper.isForeignHurt(target);
                boolean undefinedWither = undefined;
                if (target.level() instanceof ServerLevel serverLevel) {
                    WitherTitleShow.zapWarn(serverLevel, wither, target, () -> {
                        if (!target.isAlive()) return;
                        if (foreignHurt) {
                            if (undefinedWither) attackUndefinedSoul(wither, target, lightningDamage);
                        } else {
                            EXTRA_DAMAGE.set(true);
                            try {
                                target.hurt(target.damageSources().lightningBolt(), lightningDamage);
                            } finally {
                                EXTRA_DAMAGE.set(false);
                            }
                        }
                    });
                } else if (foreignHurt) {
                    if (undefined) attackUndefinedSoul(wither, target, lightningDamage);
                } else {
                    EXTRA_DAMAGE.set(true);
                    try {
                        target.hurt(target.damageSources().lightningBolt(), lightningDamage);
                    } finally {
                        EXTRA_DAMAGE.set(false);
                    }
                }
            }
            if ((title == 8 || undefined) && skull.getPersistentData().getBoolean(WitherTitleHelper.FLAME_SKULL_KEY)) {
                event.setAmount(event.getAmount() * 3.0F);
            }
            if ((title == 13 || undefined) && target.isOnFire()) {
                event.setAmount(event.getAmount() * 2.0F);
            }
        }

        if (WitherTitleHelper.isMarkedBySingularity(target)) {
            event.setAmount(event.getAmount() * 1.5F);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingHurtCap(LivingHurtEvent event) {
        // 未定义凋灵的 20 点限伤不在这里 —— 它在数据层
        // （com.enchantmentSkill.mixin.WitherTitleHealthCapMixin），
        // 这样绕过 hurt() 直写血量的路径同样受限。
        if (event.getEntity() instanceof WitherBoss wither) {
            int title = WitherTitleHelper.getTitleId(wither);
            if (title == 1 || title == 11) {
                if (event.getAmount() > 30.0F) {
                    event.setAmount(30.0F);
                }
            }
        }
    }

    // ==================== 掉落处理(下界之星头衔 NBT) ====================

    @SubscribeEvent
    public static void onLivingDrops(LivingDropsEvent event) {
        if (event.getEntity().level().isClientSide) return;
        if (!(event.getEntity() instanceof WitherBoss wither)) return;

        // 未定义凋灵：将下界之星重命名为"灵魂之心"（逐字静态渐变）
        if (WitherTitleHelper.isUndefinedWither(wither)) {
            // 外部绕过 die() 直接调 dropAllDeathLoot 时，
            // 凋灵其实还活着。这类"补掉落"必须掐掉，否则每次处决都白送一个灵魂之心。
            if (wither.isAlive() && wither.getHealth() > WitherGuard.REFUSE_DEATH_HEALTH) {
                event.setCanceled(true);
                return;
            }
            for (ItemEntity itemEntity : event.getDrops()) {
                ItemStack stack = itemEntity.getItem();
                if (stack.is(Items.NETHER_STAR)) {
                    ItemStack soulHeart = stack.copy();
                    soulHeart.setCount(1);
                    // 动态渐变作为后备（Mixin会在渲染时使用动态渐变覆盖）
                    Style starStyle = Style.EMPTY.withBold(true).withItalic(false);
                    Component gradientName = WitherTitleHelper.gradientTextAnimated(
                            WitherTitleHelper.UNDEFINED_STAR_NAME, 0x07C0F2, 0x4CE2F2, 0xB9E8EB, 0x707CE3, starStyle);
                    soulHeart.setHoverName(gradientName);
                    soulHeart.getOrCreateTag().putBoolean(WitherTitleHelper.UNDEFINED_NBT_KEY, true);
                    itemEntity.setItem(soulHeart);
                }
            }
            return;
        }

        int titleId = WitherTitleHelper.getTitleId(wither);
        if (titleId <= 0) return;
        for (ItemEntity itemEntity : event.getDrops()) {
            ItemStack stack = itemEntity.getItem();
            if (stack.is(Items.NETHER_STAR) && !stack.hasTag()) {
                ItemStack tagged = stack.copy();
                tagged.getOrCreateTag().putInt(WitherTitleHelper.STAR_NBT_KEY, titleId);
                itemEntity.setItem(tagged);
            }
        }
    }

    // ==================== 死亡处理 ====================
    // 头衔4 击杀吸血
    // 未定义凋灵特殊死亡动画由 Mixin 拦截 die() 方法处理

    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity().level().isClientSide) return;
        if (event.getSource().getEntity() instanceof WitherBoss wither
                && (WitherTitleHelper.hasTitle(wither, 4) || WitherTitleHelper.isUndefinedWither(wither))
                && !smiteLockout(wither)) {
            wither.heal(20.0F);
        }
        if (event.getEntity() instanceof ServerPlayer player) {
            WitherGuard.onChallengePlayerDeath(player, event.getSource());
        }
    }

    private static boolean smiteLockout(WitherBoss wither) {
        long expire = wither.getPersistentData().getLong(WitherTitleHelper.SMITE_EXPIRE_KEY);
        return expire > wither.level().getGameTime();
    }

    // ==================== 实体 tick ====================

    @SubscribeEvent
    public static void onLivingTick(LivingEvent.LivingTickEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide || !(entity instanceof WitherBoss wither)) return;

        ServerLevel serverLevel = (ServerLevel) wither.level();

        // 未定义凋灵 tick 处理
        if (WitherTitleHelper.isUndefinedWither(wither)) {
            handleUndefinedWitherTick(wither, serverLevel);
            return;
        }

        int title = WitherTitleHelper.getTitleId(wither);
        if (title <= 0) return;
        switch (title) {
            case 1 -> WitherTitleEffects.handleTitle1Shield(wither);
            case 6 -> WitherServantManager.handleTitle6Sustain(wither);
            case 10 -> WitherTitleEffects.handleTitle10Cluster(wither);
            case 11 -> WitherTitleEffects.handleTitle11Revival(wither);
        }
    }

    // ==================== 未定义凋灵 tick 处理 ====================

    public static boolean nativeDeathBlocked() {
        return WitherGuard.isNativeFailClosed();
    }

    public static void triggerUndefinedLockHealth(WitherBoss wither) {
        WitherFinalSkill.triggerUndefinedLockHealth(wither);
    }

    public static void setUndefinedDeathPos(Vec3 pos) {
        WitherFinalSkill.setUndefinedDeathPos(pos);
    }

    public static Vec3 getUndefinedDeathPos() {
        return WitherFinalSkill.getUndefinedDeathPos();
    }

    public static void tickUndefinedFinalSkill(WitherBoss wither) {
        WitherFinalSkill.tickUndefinedFinalSkill(wither);
    }

    public static boolean purgeUndefinedWither(WitherBoss wither, ServerLevel level) {
        return WitherFinalSkill.purgeUndefinedWither(wither, level);
    }

    private static void handleUndefinedWitherTick(WitherBoss wither, ServerLevel serverLevel) {
        WitherGuard.keepUndefinedChunkLoaded(wither, serverLevel);
        // 存取/重载后确保存活注册表重新指向当前实例（同 UUID 的旧实例残留不得当作身份）。
        WitherTitleHelper.ensureLiveWitherRegistered(wither);
        try {
            if (!Boolean.TRUE.equals(wither.getEntityData().get(WitherTitleHelper.UNDEFINED_DATA))) {
                wither.getEntityData().set(WitherTitleHelper.UNDEFINED_DATA, true);
            }
        } catch (Exception ignored) {
        }
        // 尾杀阶段由 WitherBossMixin.tick 完全接管（禁止行动 + 溶解动画 + 黑洞 + 真死）
        try {
            if (wither.getEntityData().get(WitherTitleHelper.UNDEFINED_FINAL_SKILL)) return;
        } catch (Exception e) {
            return;
        }

        WitherTitleHelper.tickHurtDefend(wither);
        WitherTitleHelper.enforceMaxHealth(wither);
        // 绝对无敌帧：任意 30 tick 内真血累计下降不超过 hurtLimit，超出的写回
        float hidden = WitherTitleHelper.enforceDamageWindow(wither);
        float display;
        try {
            display = wither.getEntityData().get(com.enchantmentSkill.mixin.LivingEntityAccessor.shatter$getDataHealthId());
        } catch (Throwable t) {
            display = hidden;
        }
        // 数据槽永远跟真血走；顺手清掉两套 getHealth delta（会把显示血量拉到负数）
        WitherTitleHelper.restoreDisplayHealth(wither, hidden);

        if (hidden <= 0.5F) {
            triggerUndefinedLockHealth(wither);
            return;
        }

        // 防御机制：自动对产生仇恨的实体产生仇恨（每秒检查一次）
        if (wither.tickCount % 20 == 0) {
            WitherTitleEffects.handleAggroReflection(wither, serverLevel);
        }
        WitherGuard.applyChallengeZone(wither, serverLevel);
        // 新星演出期间本体被钉在空中，冲撞/脱困会互相打架，直接跳过
        if (!WitherPhaseNova.isActive(wither)) {
            WitherDiveController.tryFarDive(wither);
            // 结界/僵局主动脱困：16 格内持续有"赖着不死"实体满 5s → 主动大范围瞬移跑路
            WitherEscapeController.handleBarrierStuckEscape(wither, serverLevel);
        }

        // T1: 护甲/韧性加成（每秒）
        if (wither.tickCount % 20 == 0) {
            WitherTitleEffects.applyT1Armor(wither);
        }

        // T1: 粒子护盾（每 2 秒）
        if (wither.tickCount % 40 == 0) {
            WitherTitleHelper.spawnSphereParticles(serverLevel, wither, ParticleTypes.END_ROD, 2.2D, 16, 0.02D);
        }

        // T10: 集束火箭 —— 发射凋零之首的频率加快 100%
        WitherTitleEffects.handleTitle10Cluster(wither);

        // T6: 半血时爆炸 + 召唤凋灵骷髅
        WitherServantManager.handleT6SustainUndefined(wither, serverLevel);

        // 演出：首次跌破半血 → 护壳 + 三波扩散环，并临时压制头部发射冷却
        if (!wither.getPersistentData().getBoolean("PhaseShowFired")
                && WitherTitleHelper.isAtOrBelowHalfHealth(wither)) {
            wither.getPersistentData().putBoolean("PhaseShowFired", true);
            WitherTitleShow.startPhaseSurge(serverLevel, wither);
        }
        if (WitherTitleHelper.getPhaseTicks(wither) > 0) {
            WitherTitleShow.holdHeadCooldown(wither);
        }
        WitherTitleHelper.tickPhaseCountdown(wither);
        WitherTitleHelper.tickBlinkCountdown(wither);
        // 半血「灵魂新星」整段演出：升空 → 10 波环绕骷髅 → 巨剑坠落 → 范围冲击
        WitherPhaseNova.tick(wither, serverLevel);

        // T11: 半血时每秒恢复 10 点生命值（受亡灵杀手独立压制 1 秒）
        if (wither.tickCount % 20 == 0 && wither.isPowered()) {
            long t11SmiteExpire = wither.getPersistentData().getLong(WitherTitleHelper.T11_SMITE_EXPIRE_KEY);
            long now = wither.level().getGameTime();
            if (t11SmiteExpire > now) {
                // 被亡灵杀手压制期间（1 秒内）：每秒回 (10 - 附魔等级) 血
                int smiteLevel = 0;
                // 查找 32 格内最高亡灵杀手等级
                for (LivingEntity attacker : wither.level().getEntitiesOfClass(LivingEntity.class, wither.getBoundingBox().inflate(32.0))) {
                    int lvl = EnchantmentHelper.getEnchantmentLevel(Enchantments.SMITE, attacker);
                    if (lvl > smiteLevel) smiteLevel = lvl;
                }
                // 保险锁：附魔等级上限按 6 算（防止指令获取 >5 级附魔）
                int cappedSmite = Math.min(smiteLevel, 6);
                float healAmount = Math.max(4, 10 - cappedSmite);
                wither.heal(healAmount);
            } else {
                wither.heal(10.0F);
            }
        }
    }

    // ==================== 服务端 tick ====================

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            // 第三方监听器在 hurt() 内抛未捕获异常会跳过 @At("RETURN")，遗留线程局部正规写帧；
            // 在下一 tick 起点（此刻不在任何 hurt 调用栈中）安全复位，避免下一 tick 直写被误判正规。
            if (!WitherTitleHelper.isInLegitWriteFrame()) {
                WitherTitleHelper.resetLegitWriteStackIfIdle();
            }
            return;
        }
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        if (server == null) return;
        long gameTime = server.overworld().getGameTime();
        // 代理死亡序列到期清除：放在最前，确保不被后续守卫逻辑的异常跳过。
        try {
            com.enchantmentSkill.health.ProxyControllerProbe.tickPendingDeaths(gameTime);
        } catch (Throwable ignored) {
        }
        WitherGuard.releaseFlightOutsideChallenge(server);
        WitherTitleHelper.cleanupStaleMarks(gameTime);
        WitherTitleEffects.cleanupCooldownSnapshot(server, gameTime);
        WitherDiveController.cleanupServerTick(server, gameTime);
        WitherGuard.cleanupServerTick(gameTime);
        // 第三方 hurt 异常可能留下已接受的线程局部帧：END 时仍无活动帧才安全清理
        if (!WitherTitleHelper.isInLegitWriteFrame()) {
            WitherTitleHelper.resetLegitWriteStackIfIdle();
        }
    }

    /** 服务器停止：清空存活注册表与关联内存态，避免跨世界运行残留强引用。 */
    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        WitherTitleHelper.clearLiveRegistry();
        WitherGuard.clearLiveGuardState();
        WitherGuardGeneric.clearAll();
    }

    /**
     * 坐标护栏（tick START，先于世界 tick）：上一 tick 若被外部直写坐标到世界外，
     * 在区块系统开始工作之前就拉回安全位置，避免触发超远区块的加载/生成。
     */
    @SubscribeEvent
    public static void onServerTickUndefinedPositionFence(TickEvent.ServerTickEvent event) {
        WitherGuard.onServerTickUndefinedPositionFence(event);
        if (event.phase == TickEvent.Phase.START) {
            for (WitherBoss wither : WitherTitleHelper.liveWithers()) {
                if (wither.level().isClientSide || !WitherTitleHelper.isUndefinedWither(wither)) continue;
                WitherGuardGeneric.fenceExtremePosition(wither);
            }
        }
    }

    static void clearPurgedWitherTracking(UUID id, ServerLevel level) {
        WitherGuard.clearPurgedWitherTracking(id, level);
    }

    /**
     * 血量兜底巡检（Forge 事件层，完全不依赖 mixin）。
     * <p>有些模组（或它们的升级链）会绕过 setHealth()/SynchedEntityData.set() 直接写
     * 数据槽、反射写字段；此时数据层混入可能根本不触发。这里每 tick 做两件事：
     * <ol>
     *   <li>如果"数据槽掉了、真血没动"→ 说明没有任何一层记过账，按每 tick 预算补扣；</li>
     *   <li>把数据槽强行拉回真血 —— 外部写多少，下一 tick 都回到真血。</li>
     * </ol>
     */
    @SubscribeEvent
    public static void onServerTickUndefinedHealthGuard(TickEvent.ServerTickEvent event) {
        WitherGuard.onServerTickUndefinedHealthGuard(event);
    }

    /**
     * 死亡兜底闸（Forge 事件层，不依赖 die mixin）：
     * 只有真血见底才允许死亡；否则取消死亡并还原血量。
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingDeathUndefinedGuard(LivingDeathEvent event) {
        WitherGuard.onLivingDeathUndefinedGuard(event);
    }

    /**
     * 泛用"复活"巡检：任何模组、任何手段把未定义凋灵标记成已移除
     * （直写 removalReason、手动调 onRemove、或发自定义 despawn 包后再摘实体），
     * 只要不是本 mod 自己的尾杀收尾，就在本 tick 内还原并重新挂回世界。
     * 不认任何具体模组的类名/方法名，因此不受对方更新影响。
     */
    @SubscribeEvent
    public static void onServerTickUndefinedResurrect(TickEvent.ServerTickEvent event) {
        WitherGuard.onServerTickUndefinedResurrect(event);
    }

    // ==================== 下界之星 tooltip ====================

    @SubscribeEvent
    public static void onItemTooltip(ItemTooltipEvent event) {
        WitherTitleTooltip.appendTooltip(event);
    }

}