package wither_title;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class WitherDiveController {
    private WitherDiveController() {
    }

    // ==================== 俯冲冲撞（弹射物被持续清除时的应对） ====================

    /** 清除判定窗口：100 tick（5 秒）内被吞掉的弹射物计数 */
    private static final int DIVE_CLEAR_WINDOW_TICKS = 100;
    /** 触发俯冲所需的最少被吞弹射物数 */
    private static final int DIVE_TRIGGER_CLEARS = 3;
    /** 一整套 5 次冲撞结束后的冷却：40 秒 */
    private static final int DIVE_COOLDOWN_TICKS = 800;
    private static final int DIVE_CHARGES = 5;
    private static final double DIVE_BLINK_RADIUS = 6.0D;
    /** 仇恨目标远于这个距离也会开冲 */
    private static final double DIVE_FAR_TRIGGER = 16.0D;
    /** 蓄力：面向目标、烟尘、近了就后撤 */
    private static final int DIVE_PREP_TICKS = 20;
    /** 冲刺：减速冲向目标，总位移约 21 格 */
    private static final int DIVE_CHARGE_TICKS = 20;
    /** 飞到目标上方后停留 5 秒 */
    private static final int DIVE_HOVER_TICKS = 100;
    private static final double DIVE_HOVER_HEIGHT = 4.0D;
    private static final double DIVE_PIERCE_BLOCKS = 3.0D;
    private static final int DIVE_LINGER_TICKS = 10;
    // ---- 回敬瞬移：目标一次传送，就直线冲它一次 ----
    /** 单 tick 水平位移超过这个格数，判定为目标瞬移/冲刺 */
    private static final double TELEPORT_DETECT_DISTANCE = 6.0D;
    /** 单发冲撞结束后的短冷却：8 秒，不等整套 40 秒 */
    private static final int TELEPORT_DIVE_COOLDOWN_TICKS = 160;
    /** 单发冲撞的蓄力：比整套俯冲短，反应要快 */
    private static final int TELEPORT_DIVE_PREP_TICKS = 6;

    private static final double OUT_OF_COMBAT_RANGE = 100.0D;
    private static final double OUT_OF_COMBAT_MAX_ALTITUDE = 10.0D;

    private static final class WitherDiveState {
        final java.util.ArrayList<Long> skullClearTimes = new java.util.ArrayList<>();
        boolean diving;
        /** -1 虚化悬停，0 蓄力，1 冲刺，2 穿出，3 停顿 */
        int phase;
        boolean hoverLocked;
        int phaseTicks;
        int chargesDone;
        double circleOffset;
        long cooldownUntil;
        double pierceX;
        double pierceZ;
        double pierceLeft;
        /** 本次是“回敬瞬移”的单发冲撞：不进虚化悬停，只冲一次，冷却也短 */
        boolean singleCharge;
        int prepTicks = DIVE_PREP_TICKS;
        /** 上一 tick 看到的仇恨目标位置，用来发现瞬移 */
        Vec3 lastTargetPos;
    }

    private static final Map<UUID, WitherDiveState> WITHER_DIVE = new HashMap<>();

    private static WitherDiveState diveState(WitherBoss wither) {
        return WITHER_DIVE.computeIfAbsent(wither.getUUID(), k -> new WitherDiveState());
    }

    static boolean isUndefinedDiving(WitherBoss wither) {
        WitherDiveState state = WITHER_DIVE.get(wither.getUUID());
        return state != null && state.diving;
    }

    static boolean isSkullFireSuppressed(WitherBoss wither) {
        WitherDiveState state = WITHER_DIVE.get(wither.getUUID());
        if (state != null && state.diving && state.phase < 0) return true;
        // 半血「灵魂新星」演出期间也不许自行吐骷髅（环绕的骷髅由演出自己生成）
        return WitherPhaseNova.isActive(wither);
    }

    static boolean isUndefinedCharging(WitherBoss wither) {
        WitherDiveState state = WITHER_DIVE.get(wither.getUUID());
        return state != null && state.diving && state.phase >= 0;
    }

    static boolean isUndefinedOutOfCombat(WitherBoss wither) {
        if (!WitherTitleHelper.isUndefinedWither(wither) || wither.level().isClientSide) return false;
        if (isUndefinedDiving(wither)) return false;
        LivingEntity target = wither.getTarget();
        return !isValidDiveTarget(target) || wither.distanceTo(target) > OUT_OF_COMBAT_RANGE;
    }

    static void tickUndefinedPostAi(WitherBoss wither) {
        if (WitherPhaseNova.isActive(wither)) {
            // 演出期间位置由 WitherPhaseNova 完全接管
            WitherPhaseNova.tickPostAi(wither);
            return;
        }
        tickDiveIfTargetTeleported(wither);
        tickUndefinedDive(wither);
        if (wither.level() instanceof ServerLevel serverLevel) {
            handleOutOfCombat(wither, serverLevel);
        }
    }

    private static void handleOutOfCombat(WitherBoss wither, ServerLevel serverLevel) {
        if (isUndefinedDiving(wither) || !isUndefinedOutOfCombat(wither)) return;
        int minY = serverLevel.getMinBuildHeight();
        int groundY = minY;
        net.minecraft.core.BlockPos.MutableBlockPos cursor = new net.minecraft.core.BlockPos.MutableBlockPos(
                wither.getBlockX(), wither.getBlockY(), wither.getBlockZ());
        for (int y = wither.getBlockY(); y >= minY; y--) {
            cursor.setY(y);
            if (!serverLevel.getBlockState(cursor).getCollisionShape(serverLevel, cursor).isEmpty()) {
                groundY = y + 1;
                break;
            }
        }
        double height = wither.getY() - groundY;
        if (height <= OUT_OF_COMBAT_MAX_ALTITUDE) return;
        double drop = Math.min(height - OUT_OF_COMBAT_MAX_ALTITUDE, 2.5D);
        wither.noPhysics = false;
        wither.setDeltaMovement(wither.getDeltaMovement().x * 0.15D, -2.5D, wither.getDeltaMovement().z * 0.15D);
        wither.setPos(wither.getX(), Math.max(groundY, wither.getY() - drop), wither.getZ());
        wither.hasImpulse = true;
        wither.hurtMarked = true;
    }

    private static void endDive(WitherDiveState state, WitherBoss wither, boolean applyCooldown) {
        boolean single = state.singleCharge;
        state.diving = false;
        state.phase = 0;
        state.hoverLocked = false;
        state.phaseTicks = 0;
        state.chargesDone = 0;
        state.pierceLeft = 0.0D;
        state.singleCharge = false;
        state.prepTicks = DIVE_PREP_TICKS;
        wither.noPhysics = false;
        WitherTitleHelper.setDiveGhost(wither, false);
        if (applyCooldown) {
            state.cooldownUntil = wither.level().getGameTime()
                    + (single ? TELEPORT_DIVE_COOLDOWN_TICKS : DIVE_COOLDOWN_TICKS);
        }
    }

    /** 强制结束当前冲撞（打断用，例如进入新星演出前）。 */
    static void forceEndDive(WitherBoss wither) {
        WitherDiveState dive = WITHER_DIVE.get(wither.getUUID());
        if (dive != null && dive.diving) {
            endDive(dive, wither, false);
        }
    }

    private static boolean isValidDiveTarget(LivingEntity target) {
        if (target == null || !target.isAlive() || target.isSpectator()) return false;
        if (target instanceof Player player && (player.isCreative() || player.isSpectator())) return false;
        return true;
    }

    private static LivingEntity findDiveTarget(WitherBoss wither) {
        LivingEntity current = wither.getTarget();
        if (isValidDiveTarget(current)) return current;
        if (!(wither.level() instanceof ServerLevel serverLevel)) return null;
        AABB box = wither.getBoundingBox().inflate(128.0D);
        LivingEntity nearest = null;
        double nearestDist = 128.0D;
        for (Player player : serverLevel.getEntitiesOfClass(Player.class, box,
                WitherDiveController::isValidDiveTarget)) {
            double dist = wither.distanceTo(player);
            if (dist < nearestDist) {
                nearestDist = dist;
                nearest = player;
            }
        }
        if (nearest != null) return nearest;
        for (LivingEntity living : serverLevel.getEntitiesOfClass(LivingEntity.class, box,
                e -> isValidDiveTarget(e)
                        && !(e instanceof WitherBoss)
                        && !WitherTitleHelper.isWitherServant(e, wither.getUUID()))) {
            double dist = wither.distanceTo(living);
            if (dist < nearestDist) {
                nearestDist = dist;
                nearest = living;
            }
        }
        return nearest;
    }

    /**
     * 头颅被外部 discard 时计入俯冲。外部技能会在 32 格内同 tick 清弹，
     * 头颅 tickCount 经常是 0/1，不能用存活时长过滤。
     */
    static void onWitherSkullDiscarded(WitherSkull skull) {
        if (skull.level().isClientSide) return;
        if (skull.getPersistentData().getBoolean(WitherTitleHelper.SKULL_NATURAL_HIT_KEY)) return;
        if (skull.getPersistentData().getBoolean(WitherTitleHelper.SKULL_DIVE_COUNTED_KEY)) return;
        if (skull.tickCount >= 400) return;
        if (!(skull.getOwner() instanceof WitherBoss wither)) return;
        if (!WitherTitleHelper.isUndefinedWither(wither) || wither.isRemoved()) return;
        skull.getPersistentData().putBoolean(WitherTitleHelper.SKULL_DIVE_COUNTED_KEY, true);
        recordSkullCleared(wither);
    }

    private static void recordSkullCleared(WitherBoss wither) {
        if (wither.level().isClientSide) return;
        WitherDiveState state = diveState(wither);
        if (state.diving) return;
        long now = wither.level().getGameTime();
        if (now < state.cooldownUntil) return;
        state.skullClearTimes.removeIf(t -> now - t > DIVE_CLEAR_WINDOW_TICKS);
        state.skullClearTimes.add(now);
        if (state.skullClearTimes.size() >= DIVE_TRIGGER_CLEARS) {
            tryStartDive(wither, state);
        }
    }

    private static void tryStartDive(WitherBoss wither, WitherDiveState state) {
        if (state.diving) return;
        if (wither.level().getGameTime() < state.cooldownUntil) return;
        LivingEntity target = findDiveTarget(wither);
        if (target == null) return;
        wither.setTarget(target);
        state.diving = true;
        state.singleCharge = false;
        state.prepTicks = DIVE_PREP_TICKS;
        state.phase = -1;
        state.hoverLocked = false;
        state.phaseTicks = 0;
        state.chargesDone = 0;
        state.circleOffset = wither.level().getRandom().nextDouble() * Math.PI * 2.0D;
        state.skullClearTimes.clear();
        wither.noPhysics = true;
        WitherTitleHelper.setDiveGhost(wither, true);
        if (wither.level() instanceof ServerLevel serverLevel) {
            teleportAboveTarget(wither, target, serverLevel);
            state.hoverLocked = true;
        }
        wither.level().playSound(null, wither.getX(), wither.getY(), wither.getZ(),
                SoundEvents.WITHER_AMBIENT, wither.getSoundSource(), 2.0F, 0.25F);
    }

    private static Vec3 hoverPos(LivingEntity target) {
        return new Vec3(target.getX(), target.getY() + target.getBbHeight() + DIVE_HOVER_HEIGHT, target.getZ());
    }

    private static void teleportAboveTarget(WitherBoss wither, LivingEntity target, ServerLevel serverLevel) {
        Vec3 dest = hoverPos(target);
        Vec3 from = wither.position();
        wither.teleportTo(dest.x, dest.y, dest.z);
        wither.xo = dest.x;
        wither.yo = dest.y;
        wither.zo = dest.z;
        wither.xOld = dest.x;
        wither.yOld = dest.y;
        wither.zOld = dest.z;
        wither.setDeltaMovement(Vec3.ZERO);
        for (int p = 0; p <= 8; p++) {
            double t = p / 8.0D;
            serverLevel.sendParticles(ParticleTypes.PORTAL,
                    Mth.lerp(t, from.x, dest.x), Mth.lerp(t, from.y + 1.0D, dest.y + 1.0D), Mth.lerp(t, from.z, dest.z),
                    3, 0.15D, 0.3D, 0.15D, 0.0D);
        }
        serverLevel.sendParticles(ParticleTypes.PORTAL, dest.x, dest.y + 1.0D, dest.z, 24, 0.4D, 0.8D, 0.4D, 0.2D);
        wither.level().playSound(null, dest.x, dest.y, dest.z,
                SoundEvents.ENDERMAN_TELEPORT, wither.getSoundSource(), 1.2F, 0.8F);
    }

    /** 单发冲撞的起跑点：目标外侧一圈里挑第一个不卡墙的位置。 */
    private static Vec3 blinkStartPos(WitherBoss wither, LivingEntity target, WitherDiveState state) {
        double radius = 12.0D;
        for (int i = 0; i < 8; i++) {
            double angle = state.circleOffset + i * (Math.PI / 4.0D);
            double x = target.getX() + Math.cos(angle) * radius;
            double z = target.getZ() + Math.sin(angle) * radius;
            double y = target.getY();
            AABB box = wither.getBoundingBox().move(x - wither.getX(), y - wither.getY(), z - wither.getZ());
            if (wither.level().noCollision(wither, box)) return new Vec3(x, y, z);
        }
        return wither.position();
    }

    /**
     * 每 tick 记一次仇恨目标的位置。位移超过阈值说明它在瞬移/冲刺，
     * 就回敬一次直线冲撞。
     */
    private static void tickDiveIfTargetTeleported(WitherBoss wither) {
        if (wither.level().isClientSide) return;
        if (!WitherTitleConfig.teleportCounterDiveEnabled()) return;
        if (!WitherTitleHelper.isUndefinedWither(wither) || wither.isRemoved()) return;
        WitherDiveState state = diveState(wither);
        LivingEntity target = wither.getTarget();
        if (!isValidDiveTarget(target)) {
            state.lastTargetPos = null;
            return;
        }
        Vec3 now = target.position();
        Vec3 last = state.lastTargetPos;
        state.lastTargetPos = now;
        if (last == null || state.diving) return;
        if (target.level() != wither.level()) return;
        if (now.distanceTo(last) < TELEPORT_DETECT_DISTANCE) return;
        tryTeleportDive(wither, target, state);
    }

    /**
     * 回敬瞬移：目标在两次判定之间位移超过阈值（闪毛那类靠 setPos 到处跳的），
     * 就立刻直线冲它一次。不走虚化悬停，也不吃掉整套俯冲的冷却。
     */
    private static void tryTeleportDive(WitherBoss wither, LivingEntity target, WitherDiveState state) {
        if (state.diving) return;
        long now = wither.level().getGameTime();
        // 已经冲过（含整套俯冲冷却）就不再叠
        if (now < state.cooldownUntil) return;
        if (!(wither.level() instanceof ServerLevel serverLevel)) return;
        state.diving = true;
        state.singleCharge = true;
        state.phase = 0;
        state.hoverLocked = false;
        state.phaseTicks = 0;
        state.chargesDone = 0;
        state.prepTicks = TELEPORT_DIVE_PREP_TICKS;
        state.circleOffset = wither.level().getRandom().nextDouble() * Math.PI * 2.0D;
        state.skullClearTimes.clear();
        wither.setTarget(target);
        wither.noPhysics = false;
        Vec3 from = wither.position();
        Vec3 dest = blinkStartPos(wither, target, state);
        wither.teleportTo(dest.x, dest.y, dest.z);
        wither.xo = dest.x;
        wither.yo = dest.y;
        wither.zo = dest.z;
        wither.xOld = dest.x;
        wither.yOld = dest.y;
        wither.zOld = dest.z;
        wither.setDeltaMovement(Vec3.ZERO);
        snapToTargetY(wither, target);
        faceHorizontal(wither, target);
        for (int p = 0; p <= 6; p++) {
            double t = p / 6.0D;
            serverLevel.sendParticles(ParticleTypes.PORTAL,
                    Mth.lerp(t, from.x, dest.x),
                    Mth.lerp(t, from.y + 1.0D, dest.y + 1.0D),
                    Mth.lerp(t, from.z, dest.z),
                    3, 0.15D, 0.3D, 0.15D, 0.0D);
        }
        wither.level().playSound(null, dest.x, dest.y, dest.z,
                SoundEvents.ENDERMAN_TELEPORT, wither.getSoundSource(), 1.2F, 0.7F);
    }

    /** 仇恨目标 >= 16 格时也开冲，一整套 5 次后进入 40 秒冷却。 */
    static void tryFarDive(WitherBoss wither) {
        if (wither.level().isClientSide || !WitherTitleHelper.isUndefinedWither(wither)) return;
        WitherDiveState state = diveState(wither);
        if (state.diving || wither.level().getGameTime() < state.cooldownUntil) return;
        LivingEntity target = wither.getTarget();
        if (!isValidDiveTarget(target) || wither.distanceTo(target) < DIVE_FAR_TRIGGER) return;
        tryStartDive(wither, state);
    }

    private static void tickDiveHover(WitherBoss wither, LivingEntity target,
                                      ServerLevel serverLevel, WitherDiveState state) {
        Vec3 dest = hoverPos(target);
        Vec3 delta = dest.subtract(wither.position());
        double dist = delta.length();
        if (dist > 0.35D) {
            Vec3 step = delta.scale(Math.min(0.85D, dist) / dist);
            wither.noPhysics = true;
            wither.setDeltaMovement(step);
            wither.hasImpulse = true;
            wither.setPos(wither.getX() + step.x, wither.getY() + step.y, wither.getZ() + step.z);
        } else {
            wither.setDeltaMovement(Vec3.ZERO);
            wither.setPos(dest.x, dest.y, dest.z);
            state.hoverLocked = true;
        }
        if (state.hoverLocked) {
            state.phaseTicks++;
        }
        if (wither.tickCount % 4 == 0) {
            serverLevel.sendParticles(ParticleTypes.SOUL,
                    wither.getX(), wither.getY() + 1.2D, wither.getZ(),
                    6, 0.4D, 0.6D, 0.4D, 0.01D);
        }
        if (state.phaseTicks >= DIVE_HOVER_TICKS) {
            state.phase = 0;
            state.phaseTicks = 0;
            state.hoverLocked = false;
            wither.noPhysics = false;
            WitherTitleHelper.setDiveGhost(wither, false);
            blinkAroundTarget(wither, target, serverLevel, state);
            snapToTargetY(wither, target);
            wither.level().playSound(null, wither.getX(), wither.getY(), wither.getZ(),
                    SoundEvents.WITHER_SHOOT, wither.getSoundSource(), 1.6F, 0.5F);
        }
    }

    private static void faceHorizontal(WitherBoss wither, LivingEntity target) {
        double dx = target.getX() - wither.getX();
        double dz = target.getZ() - wither.getZ();
        float yRot = (float) (Mth.atan2(-dx, dz) * (180.0D / Math.PI));
        wither.setYRot(yRot);
        wither.setYBodyRot(yRot);
        wither.setYHeadRot(yRot);
        wither.setXRot(0.0F);
    }

    private static void chargeSmoke(ServerLevel level, WitherBoss wither) {
        Vec3 look = Vec3.directionFromRotation(0.0F, wither.getYRot());
        Vec3 front = wither.position().add(0, 2.0D, 0).add(look.scale(2.0D));
        level.sendParticles(ParticleTypes.LARGE_SMOKE, front.x, front.y, front.z, 2, 0.15D, 0.05D, 0.15D, 0.01D);
        level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, front.x, front.y, front.z, 4, 0.3D, 0.1D, 0.3D, 0.02D);
    }

    private static void impactUndefinedDive(WitherBoss wither, LivingEntity target,
                                            ServerLevel serverLevel, WitherDiveState state) {
        float damage = target.getMaxHealth() * 0.1F + 10.0F;
        WitherTitleEventHandler.attackUndefinedSoul(wither, target, damage);
        Vec3 kb = target.position().subtract(wither.position());
        if (kb.horizontalDistanceSqr() < 1.0E-4D) kb = wither.getLookAngle();
        kb = new Vec3(kb.x, 0.2D, kb.z).normalize();
        target.setDeltaMovement(target.getDeltaMovement().add(kb.x * 1.4D, 0.35D, kb.z * 1.4D));
        target.fallDistance = 0.0F;
        if (target instanceof ServerPlayer player) {
            player.connection.send(new ClientboundSetEntityMotionPacket(player));
        }
        AABB splash = wither.getBoundingBox().inflate(4.0D);
        for (LivingEntity other : serverLevel.getEntitiesOfClass(LivingEntity.class, splash,
                e -> e != target && e != wither && isValidDiveTarget(e)
                        && !WitherTitleHelper.isWitherServant(e, wither.getUUID()))) {
            WitherTitleEventHandler.attackUndefinedSoul(wither, other, other.getMaxHealth() * 0.1F + 10.0F);
            other.setDeltaMovement(other.getDeltaMovement().add(kb.x * 0.8D, 0.25D, kb.z * 0.8D));
        }
        serverLevel.playSound(null, target.getX(), target.getY(), target.getZ(),
                SoundEvents.GENERIC_EXPLODE, wither.getSoundSource(), 2.0F, 0.8F);
        serverLevel.playSound(null, target.getX(), target.getY(), target.getZ(),
                SoundEvents.ZOMBIE_ATTACK_WOODEN_DOOR, wither.getSoundSource(), 1.0F, 0.5F);
        serverLevel.sendParticles(ParticleTypes.EXPLOSION_EMITTER,
                wither.getX(), wither.getY() + 1.5D, wither.getZ(),
                1, 0.0D, 0.0D, 0.0D, 0.0D);
        startPierce(wither, target, state);
    }

    private static void startPierce(WitherBoss wither, LivingEntity target, WitherDiveState state) {
        Vec3 dir = new Vec3(target.getX() - wither.getX(), 0.0D, target.getZ() - wither.getZ());
        if (dir.lengthSqr() < 1.0E-4D) {
            dir = new Vec3(wither.getLookAngle().x, 0.0D, wither.getLookAngle().z);
        }
        if (dir.lengthSqr() < 1.0E-4D) {
            dir = new Vec3(1.0D, 0.0D, 0.0D);
        }
        dir = dir.normalize();
        state.phase = 2;
        state.phaseTicks = 0;
        state.pierceX = dir.x;
        state.pierceZ = dir.z;
        state.pierceLeft = DIVE_PIERCE_BLOCKS;
        wither.noPhysics = true;
    }

    private static void finishCharge(WitherBoss wither, LivingEntity target,
                                     ServerLevel serverLevel, WitherDiveState state) {
        state.chargesDone++;
        wither.noPhysics = false;
        if (state.singleCharge || state.chargesDone >= DIVE_CHARGES || !isValidDiveTarget(target)) {
            endDive(state, wither, true);
            return;
        }
        blinkAroundTarget(wither, target, serverLevel, state);
        snapToTargetY(wither, target);
        state.phase = 0;
        state.phaseTicks = 0;
    }

    private static void snapToTargetY(WitherBoss wither, LivingEntity target) {
        double y = target.getY();
        wither.setPos(wither.getX(), y, wither.getZ());
        wither.yo = y;
        wither.yOld = y;
    }

    private static void blinkAroundTarget(WitherBoss wither, LivingEntity target,
                                          ServerLevel serverLevel, WitherDiveState state) {
        RandomSource random = wither.level().getRandom();
        double base = state.circleOffset + state.chargesDone * (Math.PI * 2.0D / DIVE_CHARGES);
        Vec3 from = wither.position();
        for (int i = 0; i < 8; i++) {
            double angle = base + i * (Math.PI * 2.0D / 8.0D);
            double x = target.getX() + Math.cos(angle) * DIVE_BLINK_RADIUS;
            double z = target.getZ() + Math.sin(angle) * DIVE_BLINK_RADIUS;
            double y = target.getY();
            AABB box = wither.getBoundingBox().move(x - wither.getX(), y - wither.getY(), z - wither.getZ());
            if (!wither.level().noCollision(wither, box)) continue;
            wither.teleportTo(x, y, z);
            wither.xo = x;
            wither.yo = y;
            wither.zo = z;
            wither.xOld = x;
            wither.yOld = y;
            wither.zOld = z;
            wither.setDeltaMovement(Vec3.ZERO);
            snapToTargetY(wither, target);
            faceHorizontal(wither, target);
            for (int p = 0; p <= 8; p++) {
                double t = p / 8.0D;
                serverLevel.sendParticles(ParticleTypes.PORTAL,
                        Mth.lerp(t, from.x, x), Mth.lerp(t, from.y + 1.0D, y + 1.0D), Mth.lerp(t, from.z, z),
                        3, 0.15D, 0.3D, 0.15D, 0.0D);
            }
            serverLevel.sendParticles(ParticleTypes.PORTAL, x, y + 1.0D, z, 24, 0.4D, 0.8D, 0.4D, 0.2D);
            wither.level().playSound(null, x, y, z, SoundEvents.ENDERMAN_TELEPORT, wither.getSoundSource(), 1.2F, 0.8F);
            return;
        }
    }

    /**
     * 由 WitherBossMixin.aiStep TAIL 调用：蓄力后水平冲，原版 AI 跑完再覆盖位移。
     */
    static void tickUndefinedDive(WitherBoss wither) {
        if (wither.level().isClientSide) return;
        WitherDiveState state = WITHER_DIVE.get(wither.getUUID());
        if (state == null || !state.diving) return;
        if (!(wither.level() instanceof ServerLevel serverLevel)) return;

        try {
            if (wither.getEntityData().get(WitherTitleHelper.UNDEFINED_FINAL_SKILL)) {
                endDive(state, wither, false);
                return;
            }
        } catch (Exception ignored) {
        }

        LivingEntity target = wither.getTarget();
        if (!isValidDiveTarget(target)) {
            endDive(state, wither, true);
            return;
        }
        faceHorizontal(wither, target);
        if (state.phase == -1) {
            tickDiveHover(wither, target, serverLevel, state);
            return;
        }
        if (state.phase == 0) {
            state.phaseTicks++;
            snapToTargetY(wither, target);
            chargeSmoke(serverLevel, wither);
            if (wither.distanceTo(target) <= 20.0D && state.phaseTicks >= 10) {
                Vec3 back = wither.position().subtract(target.position());
                back = new Vec3(back.x, 0.0D, back.z);
                if (back.lengthSqr() > 1.0E-4D) {
                    Vec3 step = back.normalize().scale(0.15D);
                    AABB dest = wither.getBoundingBox().move(step.x, target.getY() - wither.getY(), step.z);
                    if (wither.level().noCollision(wither, dest)) {
                        wither.setPos(wither.getX() + step.x, target.getY(), wither.getZ() + step.z);
                    }
                }
            }
            if (state.phaseTicks >= state.prepTicks) {
                state.phase = 1;
                state.phaseTicks = 0;
                wither.noPhysics = true;
                wither.level().playSound(null, wither.getX(), wither.getY(), wither.getZ(),
                        SoundEvents.ENDER_DRAGON_FLAP, wither.getSoundSource(), 2.0F, 0.5F);
            }
            return;
        }

        if (state.phase == 2) {
            tickDivePierce(wither, target, serverLevel, state);
            return;
        }
        if (state.phase == 3) {
            snapToTargetY(wither, target);
            wither.setDeltaMovement(Vec3.ZERO);
            state.phaseTicks++;
            if (state.phaseTicks >= DIVE_LINGER_TICKS) {
                finishCharge(wither, target, serverLevel, state);
            }
            return;
        }

        state.phaseTicks++;
        if (state.phaseTicks > DIVE_CHARGE_TICKS) {
            finishCharge(wither, target, serverLevel, state);
            return;
        }
        int remaining = DIVE_CHARGE_TICKS - state.phaseTicks + 1;
        double stepLen = remaining * 0.1D;
        Vec3 delta = new Vec3(target.getX() - wither.getX(), 0.0D, target.getZ() - wither.getZ());
        double dist = delta.length();
        snapToTargetY(wither, target);
        if (dist <= 2.0D || wither.getBoundingBox().inflate(1.5D).intersects(target.getBoundingBox())) {
            impactUndefinedDive(wither, target, serverLevel, state);
            return;
        }
        Vec3 step = delta.scale(Math.min(stepLen, dist) / dist);
        wither.noPhysics = true;
        wither.setDeltaMovement(step);
        wither.hasImpulse = true;
        wither.hurtMarked = true;
        wither.setPos(wither.getX() + step.x, target.getY(), wither.getZ() + step.z);
        chargeSmoke(serverLevel, wither);
    }

    private static void tickDivePierce(WitherBoss wither, LivingEntity target,
                                       ServerLevel serverLevel, WitherDiveState state) {
        snapToTargetY(wither, target);
        double stepLen = Math.min(0.75D, state.pierceLeft);
        wither.noPhysics = true;
        wither.setDeltaMovement(new Vec3(state.pierceX * stepLen, 0.0D, state.pierceZ * stepLen));
        wither.hasImpulse = true;
        wither.hurtMarked = true;
        wither.setPos(wither.getX() + state.pierceX * stepLen, target.getY(), wither.getZ() + state.pierceZ * stepLen);
        chargeSmoke(serverLevel, wither);
        state.pierceLeft -= stepLen;
        if (state.pierceLeft <= 1.0E-4D) {
            state.phase = 3;
            state.phaseTicks = 0;
            wither.setDeltaMovement(Vec3.ZERO);
        }
    }

    static void clear(UUID id) {
        WITHER_DIVE.remove(id);
    }

    static void cleanupServerTick(MinecraftServer server, long gameTime) {
        if (gameTime % 200 == 0 && !WITHER_DIVE.isEmpty()) {
            WITHER_DIVE.entrySet().removeIf(entry -> {
                for (ServerLevel level : server.getAllLevels()) {
                    Entity e = level.getEntity(entry.getKey());
                    if (e != null && !e.isRemoved()) return false;
                }
                return true;
            });
        }
    }
}
