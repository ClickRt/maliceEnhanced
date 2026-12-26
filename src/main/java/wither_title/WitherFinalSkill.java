package wither_title;

import com.enchantmentSkill.advancements.ModAdvancements;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Style;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.WitherSkeleton;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import weapon.IronSpellsCompat;
import weapon.spell.SoulBlackHoleEntity;

import java.util.List;
import java.util.UUID;

final class WitherFinalSkill {
    private static final Logger LOGGER = LoggerFactory.getLogger("WitherFinalSkill");
    /** 尾杀收尾只结算一次（掉落/经验/成就）；移除失败时下一 tick 只重试移除，不再重复发奖励 */
    private static final String UNDEFINED_SETTLED_KEY = "UndefinedSettled";
    private static final String SOUL_BLACK_HOLE_TAIL = "SoulBlackHoleTail";
    private static Vec3 undefinedDeathPos = Vec3.ZERO;


    private WitherFinalSkill() {
    }

    /** Forge 受伤事件的致命路径：立即锁血并发出音波，保留独立于倒计时入口的时机。 */
    static void beginFromLethalHurt(WitherBoss wither) {
        if (WitherGuard.isNativeFailClosed()) return;
        // 记录死亡位置
        undefinedDeathPos = wither.position();

        // 立即锁血，防止客户端看到 0 血
        wither.setHealth(0.3999f);
        WitherTitleHelper.clearHurtDefend(wither);
        wither.hurtTime = 0;
        wither.deathTime = 0;
        wither.invulnerableTime = 100; // 给予短暂无敌，防止连续触发
        wither.getEntityData().set(WitherTitleHelper.UNDEFINED_FINAL_SKILL, true);
        startCountdown(wither);

        // 清除装备
        wither.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        wither.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
        wither.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
        wither.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
        wither.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        wither.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        // 与 triggerUndefinedLockHealth 对齐：锁血时必须结束俯冲虚影，
        // 否则 DIVE_GHOST 会一直留在客户端，渲染成半透明残影
        WitherTitleHelper.setDiveGhost(wither, false);
        wither.noPhysics = false;

        // 音波尾杀的致命受伤入口还会立即发出一次预警音波。
        if (wither.level() instanceof ServerLevel serverLevel && !usesBlackHole(wither)) {
            fireSonicBoomBarrage(serverLevel, wither.position(), wither);
        }
    }

    /**
     * 统一锁血入口（供 LivingEntityMixin 的 getHealth/setHealth/die 拦截调用）
     * 设置尾杀标志并清除装备，攻击效果由尾杀倒计时触发。
     */
    static void triggerUndefinedLockHealth(WitherBoss wither) {
        if (WitherGuard.isNativeFailClosed()) return;
        // 已进入尾杀阶段则不重复触发
        try {
            if (wither.getEntityData().get(WitherTitleHelper.UNDEFINED_FINAL_SKILL)) return;
        } catch (Throwable ignored) {
        }

        // 记录死亡位置
        undefinedDeathPos = wither.position();

        // 设置尾杀标志（SynchedEntityData 未注册时由 NBT 兜底）
        try {
            wither.getEntityData().set(WitherTitleHelper.UNDEFINED_FINAL_SKILL, true);
            startCountdown(wither);
        } catch (Throwable ignored) {
        }
        wither.getPersistentData().putBoolean(WitherTitleHelper.UNDEFINED_FINAL_SKILL_NBT_KEY, true);
        WitherDiveController.forceEndDive(wither);
        // 进入尾杀：中断演出，恢复物理，清掉天上的巨剑
        WitherPhaseNova.abort(wither);
        WitherTitleHelper.clearHurtDefend(wither);
        WitherTitleHelper.clearDamageWindow(wither);
        wither.hurtTime = 0;
        wither.deathTime = 0;
        wither.invulnerableTime = 100;

        // 清除装备
        wither.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        wither.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
        wither.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
        wither.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
        wither.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        wither.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);

        // 尾杀攻击在溶解动画结束后触发。
    }

    /**
     * 设置未定义凋灵的死亡位置（供 Mixin 调用）
     */
    static void setUndefinedDeathPos(Vec3 pos) {
        undefinedDeathPos = pos;
    }

    /**
     * 获取未定义凋灵的死亡位置（供 Mixin 尾杀动画使用）
     */
    static Vec3 getUndefinedDeathPos() {
        return undefinedDeathPos;
    }

    /**
     * 尾杀阶段 tick 逻辑（由 LivingEntityMixin 的 tick 拦截调用，仅服务端）：
     * 绝对无敌 —— 冻结在死亡位置、每 tick 直写底层血量、免疫一切（die/heal/hurt/remove 均被 Mixin 拦截）
     * 阶段1（0~200 tick）：末影龙风格溶解死亡动画
     * 阶段2（第200 tick）：蓝色粒子爆发，再生成联动黑洞或音波
     * 阶段3（黑洞或音波结束后）：彻底死亡，掉落"灵魂之星" + 600,000 经验
     */
    static void tickUndefinedFinalSkill(WitherBoss wither) {
        if (WitherGuard.isNativeFailClosed()) return;
        if (!(wither.level() instanceof ServerLevel serverLevel)) return;

        Vec3 deathPos = undefinedDeathPos == Vec3.ZERO ? wither.position() : undefinedDeathPos;

        // 冻结在死亡位置：禁止一切移动/AI 行为
        wither.setDeltaMovement(Vec3.ZERO);
        wither.setPos(deathPos.x, deathPos.y, deathPos.z);
        wither.hurtTime = 0;
        wither.deathTime = 0;
        wither.setNoActionTime(0);

        // 俯冲虚影兜底：俯冲被处决/致命伤害打断时 DIVE_GHOST 可能仍是 true，
        // 客户端会一直按 0.1 alpha 半透明渲染 —— 看起来就是"尾杀结束了还站着一个虚影"。
        try {
            if (WitherTitleHelper.isDiveGhost(wither)) {
                WitherTitleHelper.setDiveGhost(wither, false);
                wither.noPhysics = false;
            }
        } catch (Throwable ignored) {
        }

        // 每 tick 直写底层真实血量（对抗任何回血/直写），绝对锁血
        try {
            wither.getEntityData().set(com.enchantmentSkill.mixin.LivingEntityAccessor.shatter$getDataHealthId(), 0.3999F);
        } catch (Throwable ignored) {
        }

        // 每 tick 更新 BOSS 血条名称 —— 尾杀阶段原版 customServerAiStep 停跑，
        // 动态渐变由这里接管（服务端每 tick setName 广播到客户端）
        try {
            ((com.enchantmentSkill.mixin.WitherBossBossBarAccessor) wither).shatter$getBossEvent()
                    .setName(WitherTitleHelper.getUndefinedDisplayName());
        } catch (Throwable ignored) {
        }

        // 倒计时
        int deathTime;
        try {
            deathTime = wither.getEntityData().get(WitherTitleHelper.UNDEFINED_DEATH_TIME);
        } catch (Throwable t) {
            deathTime = duration(wither);
        }
        deathTime--;
        try {
            wither.getEntityData().set(WitherTitleHelper.UNDEFINED_DEATH_TIME, deathTime);
        } catch (Throwable ignored) {
        }
        int elapsed = duration(wither) - deathTime;

        // ===== 阶段1：末影龙式溶解死亡动画（0 ~ 200）=====
        if (elapsed <= WitherTitleHelper.UNDEFINED_DISSOLVE_TICKS) {
            // 身体碎裂剥落：从凋灵身体体积（约3.5×3.5×2格）内爆出白蓝粒子
            // 前半段（0~100）粒子量递增 —— 身体逐渐崩解
            if (elapsed <= 100) {
                int burst = 6 + elapsed / 10;
                for (int i = 0; i < burst; i++) {
                    double ox = (serverLevel.getRandom().nextDouble() - 0.5D) * 3.5D;
                    double oy = serverLevel.getRandom().nextDouble() * 3.0D;
                    double oz = (serverLevel.getRandom().nextDouble() - 0.5D) * 3.5D;
                    // 白色光点（身体碎裂的"光尘"）+ 灵魂粒子
                    serverLevel.sendParticles(ParticleTypes.END_ROD,
                            deathPos.x + ox, deathPos.y + oy, deathPos.z + oz,
                            1, 0.0D, 0.0D, 0.0D, 0.0D);
                    if (i % 3 == 0) {
                        serverLevel.sendParticles(ParticleTypes.SOUL,
                                deathPos.x + ox, deathPos.y + oy, deathPos.z + oz,
                                1, 0.0D, 0.02D, 0.0D, 0.0D);
                    }
                }
            }
            // 第100 tick：本体"溶解"消失（invisible 同步客户端，只剩粒子与光柱）
            if (elapsed == 100) {
                wither.setInvisible(true);
                serverLevel.playSound(null, deathPos.x, deathPos.y, deathPos.z,
                        SoundEvents.WARDEN_SONIC_CHARGE, wither.getSoundSource(), 3.0F, 0.8F);
            }
            // 后半段（100~200）：身体已消失，粒子渐稀 + 上升余烬
            if (elapsed > 100) {
                int after = Math.max(1, 12 - (elapsed - 100) / 8);
                for (int i = 0; i < after; i++) {
                    double ox = (serverLevel.getRandom().nextDouble() - 0.5D) * 3.5D;
                    double oz = (serverLevel.getRandom().nextDouble() - 0.5D) * 3.5D;
                    serverLevel.sendParticles(ParticleTypes.END_ROD,
                            deathPos.x + ox, deathPos.y + serverLevel.getRandom().nextDouble() * 3.0D, deathPos.z + oz,
                            1, 0.0D, 0.04D, 0.0D, 0.0D);
                }
            }
            // 向上的光柱（每 tick，贯穿全程）
            serverLevel.sendParticles(ParticleTypes.END_ROD,
                    deathPos.x, deathPos.y + 1.5D, deathPos.z, 2, 0.25D, 5.0D, 0.25D, 0.0D);
            // 音效
            if (elapsed == 1) {
                serverLevel.playSound(null, deathPos.x, deathPos.y, deathPos.z,
                        SoundEvents.WITHER_DEATH, wither.getSoundSource(), 3.0F, 0.5F);
                serverLevel.playSound(null, deathPos.x, deathPos.y, deathPos.z,
                        SoundEvents.END_PORTAL_SPAWN, wither.getSoundSource(), 2.0F, 1.0F);
            }
        }

        // ===== 阶段2：动画结束 —— 蓝色粒子大爆发与第一波音波 =====
        if (elapsed == WitherTitleHelper.UNDEFINED_DISSOLVE_TICKS) {
            for (int i = 0; i < 400; i++) {
                double theta = serverLevel.getRandom().nextDouble() * Math.PI * 2.0D;
                double phi = Math.acos(2.0D * serverLevel.getRandom().nextDouble() - 1.0D);
                double speed = 0.4D + serverLevel.getRandom().nextDouble() * 0.8D;
                serverLevel.sendParticles(ParticleTypes.DRAGON_BREATH,
                        deathPos.x, deathPos.y + 1.5D, deathPos.z, 0,
                        Math.sin(phi) * Math.cos(theta) * speed,
                        Math.cos(phi) * speed,
                        Math.sin(phi) * Math.sin(theta) * speed, 0.0D);
            }
            serverLevel.sendParticles(ParticleTypes.SONIC_BOOM,
                    deathPos.x, deathPos.y + 1.5D, deathPos.z, 3, 0.0D, 0.0D, 0.0D, 0.0D);
            serverLevel.playSound(null, deathPos.x, deathPos.y, deathPos.z,
                    SoundEvents.GENERIC_EXPLODE, wither.getSoundSource(), 3.0F, 0.6F);
            serverLevel.playSound(null, deathPos.x, deathPos.y, deathPos.z,
                    SoundEvents.WITHER_SPAWN, wither.getSoundSource(), 1.0F, 1.5F);

            if (!usesBlackHole(wither) || !spawnTailBlackHole(serverLevel, deathPos, wither)) {
                if (usesBlackHole(wither)) {
                    wither.getPersistentData().remove(SOUL_BLACK_HOLE_TAIL);
                    deathTime = duration(wither) - elapsed;
                    wither.getEntityData().set(WitherTitleHelper.UNDEFINED_DEATH_TIME, deathTime);
                }
                fireSonicBoomBarrage(serverLevel, deathPos, wither);
            }
        }

        if (!usesBlackHole(wither) && elapsed == WitherTitleHelper.SOUL_BOOM_SECOND_WAVE_TICK) {
            fireSoulBoomWave(serverLevel, deathPos, wither);
        }
        if (deathTime <= 0) {
            trulyKillUndefinedWither(wither, serverLevel);
        }
    }

    private static void startCountdown(WitherBoss wither) {
        wither.getPersistentData().putBoolean(SOUL_BLACK_HOLE_TAIL, IronSpellsCompat.isLoaded());
        wither.getEntityData().set(WitherTitleHelper.UNDEFINED_DEATH_TIME, duration(wither));
    }

    private static boolean usesBlackHole(WitherBoss wither) {
        return wither.getPersistentData().getBoolean(SOUL_BLACK_HOLE_TAIL);
    }

    private static int duration(WitherBoss wither) {
        return usesBlackHole(wither) ? WitherTitleHelper.UNDEFINED_DISSOLVE_TICKS + SoulBlackHoleEntity.DURATION_TICKS
                : WitherTitleHelper.UNDEFINED_FINAL_TOTAL_TICKS;
    }

    private static boolean spawnTailBlackHole(ServerLevel level, Vec3 origin, WitherBoss owner) {
        var hit = level.clip(new net.minecraft.world.level.ClipContext(origin, origin.add(0, -32.0, 0),
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, owner));
        Vec3 pos = hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK
                ? hit.getLocation().add(0, 0.5, 0) : origin;
        return SoulBlackHoleEntity.spawn(level, pos, owner, 21.0F, 100.0F);
    }

    /**
     * 彻底死亡：掉落"灵魂之星" + 600,000 经验，移除实体
     */
    private static void trulyKillUndefinedWither(WitherBoss wither, ServerLevel serverLevel) {
        if (WitherGuard.isNativeFailClosed()) return;
        Vec3 deathPos = undefinedDeathPos == Vec3.ZERO ? wither.position() : undefinedDeathPos;

        // 收尾只做一次：移除万一失败，下一 tick 只重试移除，不再重复发奖励
        boolean settled = wither.getPersistentData().getBoolean(UNDEFINED_SETTLED_KEY);
        // 俯冲虚影兜底
        try {
            WitherTitleHelper.setDiveGhost(wither, false);
        } catch (Throwable ignored) {
        }

        if (!settled) {
            wither.getPersistentData().putBoolean(UNDEFINED_SETTLED_KEY, true);

            serverLevel.playSound(null, deathPos.x, deathPos.y, deathPos.z,
                    SoundEvents.WITHER_DEATH, wither.getSoundSource(), 400.0F, 1.0F);

            // 灵魂之星（下界之星 + 渐变名 + 专属NBT）
            ItemStack soulStar = new ItemStack(Items.NETHER_STAR);
            soulStar.setHoverName(WitherTitleHelper.gradientTextAnimated(
                    WitherTitleHelper.SOUL_STAR_NAME, 0x07C0F2, 0x4CE2F2, 0xB9E8EB, 0x707CE3,
                    Style.EMPTY.withBold(true)));
            soulStar.getOrCreateTag().putBoolean(WitherTitleHelper.UNDEFINED_NBT_KEY, true);
            ItemEntity drop = new ItemEntity(serverLevel, deathPos.x, deathPos.y + 1.0D, deathPos.z, soulStar);
            drop.setPickUpDelay(20);
            serverLevel.addFreshEntity(drop);

            // 死亡掉落经验（默认 600,000，可配置）
            int xp = WitherTitleConfig.deathXp();
            while (xp > 0) {
                int value = Math.min(xp, 10000);
                xp -= value;
                serverLevel.addFreshEntity(new net.minecraft.world.entity.ExperienceOrb(
                        serverLevel, deathPos.x, deathPos.y + 1.0D, deathPos.z, value));
            }

            WitherTitleHelper.clearHurtDefend(wither);
            awardTearNightmare(wither, serverLevel, deathPos);
        }

        // 彻底移除：先走正规 setRemoved（线程白名单放行本 mod 这一次），
        // 失败再逐级兜底 —— 否则服务端实体还在、客户端又收不到移除包，
        // 就会留下"看不见但一直在"的虚影（本 tick 会重试，直到真正移除）
        WitherTitleHelper.beginSelfRemoval();
        try {
            wither.setRemoved(Entity.RemovalReason.KILLED);
            if (!wither.isRemoved()) {
                wither.remove(Entity.RemovalReason.KILLED);
            }
        } finally {
            WitherTitleHelper.endSelfRemoval();
        }
        if (wither.isRemoved()) {
            // 自己收尾成功：从存活注册表移除，避免复活巡检把它拉回来
            WitherTitleHelper.unregisterLiveWither(wither);
        }
        if (!wither.isRemoved()) {
            try {
                serverLevel.getChunkSource().removeEntity(wither);
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * 深度清除一只「无从认知」凋灵——荡魔之刃的右键/左键走这里。
     *
     * <p>常规 {@code discard()} 会被凋灵自身的自愈/复活钩子（以及其他
     * 移除守卫）接住再拉回来，所以这里按「先摘技能状态 → 再移除 → 再退到区块实体表
     * 硬摘 → 最后清掉它所有仆从」的顺序做，只有确认 {@code isRemoved()} 才返回 true。
     */
    static boolean purgeUndefinedWither(WitherBoss wither, ServerLevel level) {
        if (wither == null || level == null || level.isClientSide()) return false;
        if (!WitherTitleHelper.isUndefinedWither(wither)) return false;
        if (wither.isRemoved()) return false;

        UUID id = wither.getUUID();
        Vec3 pos = wither.position();

        // 先把「正在演出的技能状态」摘干净，否则血量/移除会被这些状态机写回去
        try {
            WitherTitleHelper.setDiveGhost(wither, false);
        } catch (Throwable ignored) {
        }
        WitherTitleHelper.clearHurtDefend(wither);
        WitherTitleHelper.clearDamageWindow(wither);
        try {
            if (WitherTitleHelper.isFinalSkill(wither)) {
                WitherTitleHelper.clearSpuriousFinalSkill(wither);
            }
        } catch (Throwable ignored) {
        }

        // 移除本身包在 selfRemoval 里，绕过我们自己的移除守卫
        WitherTitleHelper.beginSelfRemoval();
        try {
            wither.setRemoved(Entity.RemovalReason.KILLED);
            if (!wither.isRemoved()) {
                wither.remove(Entity.RemovalReason.KILLED);
            }
        } finally {
            WitherTitleHelper.endSelfRemoval();
        }
        if (wither.isRemoved()) {
            WitherTitleHelper.unregisterLiveWither(wither);
        }

        // 还活着就退到区块实体表里硬摘（有些 mod 的重生钩子只看 setRemoved）
        if (!wither.isRemoved()) {
            try {
                level.getChunkSource().removeEntity(wither);
            } catch (Throwable ignored) {
            }
            if (wither.isRemoved()) {
                WitherTitleHelper.unregisterLiveWither(wither);
            }
        }

        // 状态表清理：漏掉任何一个都会让下一次召唤继承脏状态
        WitherDiveController.clear(id);
        WitherPhaseNova.forget(id);
        WitherTitleHelper.clearHiddenHp(wither);
        WitherTitleEventHandler.clearPurgedWitherTracking(id, level);
        purgeMasterMinions(level, wither, id);

        try {
            level.sendParticles(ParticleTypes.REVERSE_PORTAL, pos.x, pos.y + 1.5D, pos.z, 300, 3.0D, 3.0D, 3.0D, 0.12D);
            level.sendParticles(ParticleTypes.PORTAL, pos.x, pos.y + 1.5D, pos.z, 200, 2.5D, 2.5D, 2.5D, 0.4D);
            level.playSound(null, pos.x, pos.y, pos.z, SoundEvents.ENDER_DRAGON_GROWL,
                    SoundSource.HOSTILE, 2.0F, 1.3F);
        } catch (Throwable ignored) {
        }

        LOGGER.warn("[entity-purge] 未定义凋灵已被深度清除: uuid={} pos={}", id, pos);
        return wither.isRemoved();
    }

    /** 清掉这只凋灵名下所有仆从：凋灵骷髅、头颅、引力奇点、闪电球、星冕光束。 */
    private static void purgeMasterMinions(ServerLevel level, WitherBoss wither, UUID masterId) {
        AABB wholeWorld = new AABB(-3.0E7D, -3.0E7D, -3.0E7D, 3.0E7D, 3.0E7D, 3.0E7D);
        for (Entity e : level.getEntities((Entity) null, wholeWorld,
                t -> isMasterMinion(t, wither, masterId))) {
            try {
                if (e instanceof LivingEntity) {
                    e.discard();
                    continue;
                }
                e.remove(Entity.RemovalReason.DISCARDED);
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean isMasterMinion(Entity e, WitherBoss wither, UUID masterId) {
        if (e == null || e == wither || e instanceof Player) return false;
        if (e instanceof WitherSkeleton skeleton) {
            return WitherTitleHelper.isWitherServant(skeleton, masterId);
        }
        if (e instanceof WitherSkull skull) {
            Entity owner = skull.getOwner();
            return owner == wither || (owner != null && owner.getUUID().equals(masterId));
        }
        if (e instanceof GravitySingularityEntity g) {
            return masterId.equals(g.getOwnerUUID());
        }
        if (e instanceof BallLightningEntity b) {
            return masterId.equals(b.getOwnerUUID());
        }
        if (e instanceof StarCoronaBeamEntity s) {
            return masterId.equals(s.getOwnerUUID());
        }
        return false;
    }

    /**
     * 「撕裂噩梦」成就：击杀未定义凋灵。
     * 尾杀全程锁血且 die 被吞、末了走 setRemoved，原版 player_killed_entity 不会触发；
     * 而 800 tick 尾杀结束时 getKillCredit 早被 LivingEntity.tick 清空（lastHurtByPlayerTime 仅 100 tick）。
     * 因此以死亡点 64 格内的非旁观玩家为准发放，击杀归属若为玩家则额外保底补发。
     */
    private static void awardTearNightmare(WitherBoss wither, ServerLevel serverLevel, Vec3 deathPos) {
        AABB range = new AABB(
                deathPos.x - 64.0D, deathPos.y - 64.0D, deathPos.z - 64.0D,
                deathPos.x + 64.0D, deathPos.y + 64.0D, deathPos.z + 64.0D);
        boolean awarded = false;
        for (ServerPlayer player : serverLevel.getEntitiesOfClass(ServerPlayer.class, range,
                p -> !p.isSpectator())) {
            ModAdvancements.award(player, ModAdvancements.TEAR_NIGHTMARE);
            awarded = true;
        }
        if (!awarded && wither.getKillCredit() instanceof ServerPlayer killer) {
            ModAdvancements.award(killer, ModAdvancements.TEAR_NIGHTMARE);
        }
    }

    /**
     * 发射warden风格的音波攻击（10~20跳，每跳100伤害）
     */
    private static void fireSonicBoomBarrage(ServerLevel serverLevel, Vec3 pos, WitherBoss wither) {
        // 随机决定音波跳数（10~20跳）
        int waveCount = 10 + serverLevel.getRandom().nextInt(11);

        // 播放蓄力音效
        serverLevel.playSound(null, pos.x, pos.y, pos.z,
                net.minecraft.sounds.SoundEvents.WARDEN_SONIC_CHARGE, net.minecraft.sounds.SoundSource.HOSTILE, 3.0F, 1.0F);

        // 获取附近所有玩家作为目标
        AABB attackRange = new AABB(pos.x - 32.0, pos.y - 32.0, pos.z - 32.0,
                pos.x + 32.0, pos.y + 32.0, pos.z + 32.0);
        List<net.minecraft.world.entity.player.Player> targets = serverLevel.getEntitiesOfClass(
                net.minecraft.world.entity.player.Player.class, attackRange,
                p -> !p.isCreative() && !p.isSpectator());

        if (targets.isEmpty()) {
            // 没有目标，随机方向发射
            for (int i = 0; i < waveCount; i++) {
                double angle = serverLevel.getRandom().nextDouble() * Math.PI * 2.0D;
                double pitch = (serverLevel.getRandom().nextDouble() - 0.5D) * Math.PI * 0.5D;
                Vec3 direction = new Vec3(
                        Math.cos(angle) * Math.cos(pitch),
                        Math.sin(pitch),
                        Math.sin(angle) * Math.cos(pitch));

                // 延迟发射每一跳
                final int delay = i * 3;
                serverLevel.getServer().execute(() -> {
                    serverLevel.getServer().tell(new net.minecraft.server.TickTask(
                            serverLevel.getServer().getTickCount() + delay,
                            () -> fireSingleSonicBoom(serverLevel, pos, direction, 100.0F, wither)));
                });
            }
        } else {
            // 对每个目标发射音波
            for (net.minecraft.world.entity.player.Player target : targets) {
                Vec3 targetPos = target.position().add(0, target.getBbHeight() * 0.5, 0);
                Vec3 direction = targetPos.subtract(pos).normalize();

                for (int i = 0; i < waveCount; i++) {
                    final int delay = i * 3;
                    final net.minecraft.world.entity.player.Player finalTarget = target;
                    serverLevel.getServer().execute(() -> {
                        serverLevel.getServer().tell(new net.minecraft.server.TickTask(
                                serverLevel.getServer().getTickCount() + delay,
                                () -> fireSingleSonicBoom(serverLevel, pos, direction, 100.0F, wither)));
                    });
                }
            }
        }
    }

    /**
     * 发射单次音波
     */
    private static void fireSingleSonicBoom(ServerLevel serverLevel, Vec3 origin, Vec3 direction,
                                            float damage, WitherBoss wither) {
        // 生成音波粒子
        for (int i = 1; i < 15; i++) {
            Vec3 point = origin.add(direction.scale(i));
            serverLevel.sendParticles(net.minecraft.core.particles.ParticleTypes.SONIC_BOOM,
                    point.x, point.y, point.z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        }

        // 播放音波音效
        serverLevel.playSound(null, origin.x, origin.y, origin.z,
                net.minecraft.sounds.SoundEvents.WARDEN_SONIC_BOOM, net.minecraft.sounds.SoundSource.HOSTILE, 3.0F, 1.0F);

        // 检测命中实体
        AABB hitBox = new AABB(origin, origin.add(direction.scale(15)));
        List<LivingEntity> entities = serverLevel.getEntitiesOfClass(LivingEntity.class, hitBox,
                e -> !(e instanceof WitherBoss));

        for (LivingEntity entity : entities) {
            // 检查实体是否在音波路径上
            Vec3 entityPos = entity.position().add(0, entity.getBbHeight() * 0.5, 0);
            Vec3 toEntity = entityPos.subtract(origin);
            double dot = toEntity.dot(direction);
            if (dot > 0 && dot < 15) {
                // 造成伤害
            if (wither != null && WitherTitleHelper.isUndefinedWither(wither)) {
                WitherTitleEventHandler.attackUndefinedHurt(wither, entity, damage, serverLevel.damageSources().sonicBoom(wither));
            } else {
                entity.hurt(serverLevel.damageSources().sonicBoom(null), damage);
            }
                // 击退
                double knockback = 2.5D * (1.0D - entity.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE));
                entity.push(direction.x() * knockback, direction.y() * 0.5, direction.z() * knockback);
            }
        }
    }

    /**
     * 尾杀第二波：5 跳灵魂音波（每跳 1000，damage_soul 类型，来源该未定义凋灵）。
     * 第一波（10~20跳×100）发射完毕后约 2 秒释放，随后触发真正死亡。
     */
    private static void fireSoulBoomWave(ServerLevel serverLevel, Vec3 pos, WitherBoss wither) {
        int waveCount = 5;
        float damage = 1000.0F;

        // 蓄力音效（音调更高区分第一波）
        serverLevel.playSound(null, pos.x, pos.y, pos.z,
                net.minecraft.sounds.SoundEvents.WARDEN_SONIC_CHARGE, net.minecraft.sounds.SoundSource.HOSTILE, 3.0F, 1.3F);

        AABB attackRange = new AABB(pos.x - 32.0, pos.y - 32.0, pos.z - 32.0,
                pos.x + 32.0, pos.y + 32.0, pos.z + 32.0);
        List<Player> targets = serverLevel.getEntitiesOfClass(Player.class, attackRange,
                p -> !p.isCreative() && !p.isSpectator());

        if (targets.isEmpty()) {
            for (int i = 0; i < waveCount; i++) {
                double angle = serverLevel.getRandom().nextDouble() * Math.PI * 2.0D;
                double pitch = (serverLevel.getRandom().nextDouble() - 0.5D) * Math.PI * 0.5D;
                Vec3 direction = new Vec3(
                        Math.cos(angle) * Math.cos(pitch),
                        Math.sin(pitch),
                        Math.sin(angle) * Math.cos(pitch));
                final int delay = i * 3;
                serverLevel.getServer().execute(() -> {
                    serverLevel.getServer().tell(new TickTask(
                            serverLevel.getServer().getTickCount() + delay,
                            () -> fireSingleSoulBoom(serverLevel, pos, direction, wither, damage)));
                });
            }
        } else {
            for (Player target : targets) {
                Vec3 direction = target.position().add(0, target.getBbHeight() * 0.5, 0).subtract(pos).normalize();
                for (int i = 0; i < waveCount; i++) {
                    final int delay = i * 3;
                    serverLevel.getServer().execute(() -> {
                        serverLevel.getServer().tell(new TickTask(
                                serverLevel.getServer().getTickCount() + delay,
                                () -> fireSingleSoulBoom(serverLevel, pos, direction, wither, damage)));
                    });
                }
            }
        }
    }

    /**
     * 发射单次灵魂音波：damage_soul 类型直写伤害（来源该未定义凋灵，无视限伤/免疫）+ 击退
     */
    private static void fireSingleSoulBoom(ServerLevel serverLevel, Vec3 origin, Vec3 direction, WitherBoss wither, float damage) {
        // 音波粒子（更长射程，视觉区分）
        for (int i = 1; i < 20; i++) {
            Vec3 point = origin.add(direction.scale(i));
            serverLevel.sendParticles(net.minecraft.core.particles.ParticleTypes.SONIC_BOOM,
                    point.x, point.y, point.z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        }

        serverLevel.playSound(null, origin.x, origin.y, origin.z,
                net.minecraft.sounds.SoundEvents.WARDEN_SONIC_BOOM, net.minecraft.sounds.SoundSource.HOSTILE, 3.0F, 0.8F);

        AABB hitBox = new AABB(origin, origin.add(direction.scale(20)));
        List<LivingEntity> entities = serverLevel.getEntitiesOfClass(LivingEntity.class, hitBox,
                e -> !e.is(wither));

        for (LivingEntity entity : entities) {
            Vec3 entityPos = entity.position().add(0, entity.getBbHeight() * 0.5, 0);
            Vec3 toEntity = entityPos.subtract(origin);
            double dot = toEntity.dot(direction);
            if (dot > 0 && dot < 20) {
                // damage_soul 直写伤害（来源该未定义凋灵，含受击红闪反馈）
                WitherTitleEventHandler.attackUndefinedSoul(wither, entity, damage);
                // 击退
                double knockback = 2.5D * (1.0D - entity.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE));
                entity.push(direction.x() * knockback, direction.y() * 0.5, direction.z() * knockback);
            }
        }
    }
}
