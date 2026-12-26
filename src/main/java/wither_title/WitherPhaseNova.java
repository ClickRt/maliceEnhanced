package wither_title;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 未定义凋灵的下半场「灵魂新星」：
 * <ol>
 *   <li>升空到头顶 14 格并锁定位置（无重力、无碰撞），蓄力中；</li>
 *   <li>10 波、每波 20 颗环绕凋零骷髅：先绕圈 0.5 秒，再朝外斜下甩出去；</li>
 *   <li>高举召唤：灵魂巨剑从天而降，落地前的警示圈读条；</li>
 *   <li>落点冲击：30 格半径扩散，按距离延迟结算 10~20 段固定伤害；</li>
 *   <li>落地收招，恢复物理。</li>
 * </ol>
 * 整个过程由 {@code wither_title.WitherTitleEventHandler#handleUndefinedWitherTick} 每 tick 驱动，
 * 期间会压制冲撞与脱困逻辑，避免两套动作打架。
 */
public final class WitherPhaseNova {
    public static final String FIRED_KEY = "PhaseNovaFired";
    public static final String SKULL_MODE_KEY = "PhaseSkullMode";
    public static final String SKULL_T0_KEY = "PhaseSkullT0";
    public static final String SKULL_R_KEY = "PhaseSkullR";
    public static final String SKULL_A0_KEY = "PhaseSkullA0";
    public static final String SKULL_SPIN_KEY = "PhaseSkullSpin";
    public static final String SKULL_BOB_KEY = "PhaseSkullBob";
    public static final String SKULL_REL_KEY = "PhaseSkullRel";
    public static final String SKULL_LAND_KEY = "PhaseSkullLandR";
    public static final String SKULL_VX_KEY = "PhaseSkullVX";
    public static final String SKULL_VY_KEY = "PhaseSkullVY";
    public static final String SKULL_VZ_KEY = "PhaseSkullVZ";

    public static final int SKULLS_PER_WAVE = 20;
    private static final int WAVE_SPAWN_TICKS = 10;
    private static final int WAVE_RELEASE_TICK = 25;
    private static final int WAVE_TOTAL_TICKS = 30;
    private static final int WAVE_COUNT = 10;
    private static final double WAVE_RADIUS0 = 1.6D;
    private static final double WAVE_RADIUS_STEP = 2.0D;
    private static final double LAND_RADIUS0 = 0.9D;
    private static final double LAND_RADIUS_STEP = 2.0D;
    private static final double SKULL_BOB_AMP = 0.35D;
    private static final double SKULL_BOB_FREQ = 0.16D;
    private static final double SKULL_RELEASE_SPEED = 2.4D;
    private static final double SKULL_RELEASE_POWER = 0.1D;
    private static final int RISE_TICKS = 36;
    private static final double HOVER_ABOVE_GROUND = 14.0D;
    private static final int SWORD_CALL_TICKS = 24;
    private static final int SWORD_FALL_TICKS = 133;
    private static final int SWORD_LIFE_TICKS = 260;
    public static final int SWORD_SIZE = 30;
    private static final double SWORD_START_ABOVE = 85.0D;
    private static final double SWORD_START_SIDE = 18.0D;
    public static final double NOVA_RADIUS = 48.0D;
    private static final int SHOCK_SPREAD_TICKS = 18;
    private static final int SHOCK_TICKS = 40;
    private static final float SHOCK_FLAT = 1000.0F;
    private static final float SHOCK_HP_RATIO = 0.66F;
    private static final int SHOCK_HITS_MIN = 10;
    private static final int SHOCK_HITS_MAX = 20;
    private static final int SHOCK_VICTIM_CAP = 64;
    public static final int SKULL_WAVE_LIFETIME = 140;

    private static final int S_WAIT = 0;
    private static final int S_RISE = 1;
    private static final int S_WAVES = 2;
    private static final int S_CALL = 3;
    private static final int S_FALL = 4;
    private static final int S_SHOCK = 5;

    private static final Map<UUID, State> STATES = new ConcurrentHashMap<>();

    private WitherPhaseNova() {
    }

    public static boolean isActive(WitherBoss wither) {
        return wither != null && STATES.containsKey(wither.getUUID());
    }

    public static void forget(UUID uuid) {
        STATES.remove(uuid);
    }

    /** 被打断（例如进入尾杀）：立刻恢复物理并清掉巨剑，状态表移除。 */
    public static void abort(WitherBoss wither) {
        State s = STATES.remove(wither.getUUID());
        if (s != null && !wither.level().isClientSide && wither.level() instanceof ServerLevel serverLevel) {
            restorePhysics(wither);
            discardSword(serverLevel, s);
        }
    }

    private static void restorePhysics(WitherBoss wither) {
        wither.noPhysics = false;
        wither.setNoGravity(false);
    }

    public static void tick(WitherBoss wither, ServerLevel serverLevel) {
        if (!STATES.containsKey(wither.getUUID())) {
            // 兜底：上一轮打出过标记但没走完（崩过/读档），这里把物理还回去
            if (wither.getPersistentData().getBoolean(FIRED_KEY) && (wither.noPhysics || wither.isNoGravity())) {
                restorePhysics(wither);
            }
            if (!wither.getPersistentData().getBoolean(FIRED_KEY)
                    && WitherTitleHelper.isAtOrBelowHalfHealth(wither)) {
                wither.getPersistentData().putBoolean(FIRED_KEY, true);
                STATES.put(wither.getUUID(), new State());
                // 护壳等待期间还没起飞，先记下当前位置，避免后续钉坐标读到默认 0,0,0
                State started = STATES.get(wither.getUUID());
                started.anchorX = wither.getX();
                started.anchorZ = wither.getZ();
                started.hoverY = wither.getY();
                started.startY = wither.getY();
                WitherTitleEventHandler.forceEndDive(wither);
                lockHealthAtHalf(wither);
            }
            return;
        }
        State s = STATES.get(wither.getUUID());
        if (s == null) return;
        s.stageTicks++;
        switch (s.stage) {
            case S_WAIT -> {
                // 等护壳演出（startPhaseSurge）播完再起飞，两段不叠
                if (WitherTitleHelper.getPhaseTicks(wither) <= 0) {
                    beginAscend(wither, serverLevel, s);
                }
            }
            case S_RISE -> {
                Vec3 c = center(wither);
                if (s.stageTicks % 2 == 0) {
                    WitherTitleShow.spawnRing(serverLevel, c.add(0.0D, -0.6D, 0.0D),
                            2.6D + s.stageTicks * 0.04D, 14, ParticleTypes.SOUL_FIRE_FLAME);
                }
                if (s.stageTicks >= RISE_TICKS) {
                    s.stage = S_WAVES;
                    s.stageTicks = 0;
                    s.wave = 0;
                    s.waveTicks = 0;
                    startWave(wither, serverLevel, s);
                }
            }
            case S_WAVES -> tickWaves(wither, serverLevel, s);
            case S_CALL -> {
                warnGround(wither, serverLevel, s);
                if (s.stageTicks >= SWORD_CALL_TICKS) {
                    s.stage = S_FALL;
                    s.stageTicks = 0;
                }
            }
            case S_FALL -> tickSwordFall(wither, serverLevel, s);
            case S_SHOCK -> {
                double p = Math.min(1.0D, s.stageTicks / (double) SHOCK_SPREAD_TICKS);
                double r = NOVA_RADIUS * p;
                Vec3 ground = new Vec3(s.anchorX, s.groundY + 0.1D, s.anchorZ);
                WitherTitleShow.spawnRing(serverLevel, ground, r,
                        Math.max(34, (int) (r * 1.15D)), ParticleTypes.SOUL_FIRE_FLAME);
                if (r > 3.0D) {
                    WitherTitleShow.spawnRing(serverLevel, ground, r * 0.82D,
                            Math.max(22, (int) (r * 0.75D)), ParticleTypes.SOUL);
                }
                if (s.stageTicks >= SHOCK_TICKS) {
                    finish(wither, serverLevel, s);
                }
            }
            default -> {
            }
        }
    }

    /**
     * 诺瓦爆发开场把血量锁到一半：后续所有伤害结算都只能在「半血以下」推进，
     * 避免刚触发就被外部伤害打死，演出直接断掉。
     */
    private static void lockHealthAtHalf(WitherBoss wither) {
        float half = wither.getMaxHealth() * 0.5F;
        WitherTitleHelper.beginLegitWrite();
        try {
            WitherTitleHelper.setHiddenHp(wither, half);
        } finally {
            WitherTitleHelper.endLegitWrite();
        }
        WitherTitleHelper.restoreDisplayHealth(wither, WitherTitleHelper.getHiddenHp(wither));
    }

    private static void beginAscend(WitherBoss wither, ServerLevel serverLevel, State s) {
        WitherTitleEventHandler.forceEndDive(wither);
        s.anchorX = wither.getX();
        s.anchorZ = wither.getZ();
        s.groundY = groundY(serverLevel, s.anchorX, s.anchorZ, wither.getBlockY());
        int ceiling = serverLevel.getMaxBuildHeight() - 6;
        s.hoverY = Math.max(wither.getY(), Math.min(s.groundY + HOVER_ABOVE_GROUND, ceiling));
        s.startY = wither.getY();
        s.stage = S_RISE;
        s.stageTicks = 0;
        wither.noPhysics = true;
        wither.setNoGravity(true);
        Vec3 c = center(wither);
        serverLevel.playSound(null, c.x, c.y, c.z, SoundEvents.WITHER_AMBIENT, SoundSource.HOSTILE, 3.0F, 0.5F);
        serverLevel.playSound(null, c.x, c.y, c.z, SoundEvents.ENDER_DRAGON_FLAP, SoundSource.HOSTILE, 2.0F, 0.6F);
        WitherTitleShow.spawnRing(serverLevel, c.add(0.0D, -1.0D, 0.0D), 3.0D, 36, ParticleTypes.SOUL);
        WitherTitleShow.spawnRing(serverLevel, c, 4.2D, 28, ParticleTypes.END_ROD);
    }

    private static void tickWaves(WitherBoss wither, ServerLevel serverLevel, State s) {
        double radius = WAVE_RADIUS0 + WAVE_RADIUS_STEP * s.wave;
        if (s.waveTicks < WAVE_SPAWN_TICKS) {
            // 每 tick 两颗，10 tick 内把 20 颗铺满一圈
            for (int i = 0; i < 2; i++) {
                spawnOrbitSkull(wither, serverLevel, s, radius, s.waveTicks * 2 + i);
            }
        }
        if (s.waveTicks == WAVE_RELEASE_TICK) {
            releaseWaveFx(wither, serverLevel, s, radius);
        }
        s.waveTicks++;
        if (s.waveTicks >= WAVE_TOTAL_TICKS) {
            s.wave++;
            s.waveTicks = 0;
            if (s.wave >= WAVE_COUNT) {
                s.stage = S_CALL;
                s.stageTicks = 0;
                summonSword(wither, serverLevel, s);
            } else {
                startWave(wither, serverLevel, s);
            }
        }
    }

    private static void startWave(WitherBoss wither, ServerLevel serverLevel, State s) {
        double radius = WAVE_RADIUS0 + WAVE_RADIUS_STEP * s.wave;
        // 每一波整体转一个随机角度，避免十波叠出十条完全重合的轨迹
        s.waveTwist = serverLevel.getRandom().nextDouble() * Math.PI * 2.0D;
        serverLevel.playSound(null, wither.getX(), wither.getY(), wither.getZ(),
                SoundEvents.WITHER_SHOOT, SoundSource.HOSTILE, 1.4F, 0.85F + 0.05F * s.wave);
        WitherTitleShow.spawnRing(serverLevel, center(wither), radius,
                Math.min(64, (int) (radius * 4.0D)), ParticleTypes.SOUL_FIRE_FLAME);
    }

    private static void spawnOrbitSkull(WitherBoss wither, ServerLevel serverLevel, State s, double radius, int idx) {
        Vec3 c = center(wither);
        double slot = Math.PI * 2.0D / (double) SKULLS_PER_WAVE;
        double angle = idx * slot
                + slot * 0.9D * (serverLevel.getRandom().nextDouble() - 0.5D)
                + s.waveTwist;
        double spin = 0.22D - 0.014D * s.wave;
        long now = serverLevel.getGameTime();
        WitherSkull skull = new WitherSkull(EntityType.WITHER_SKULL, serverLevel);
        skull.setOwner(wither);
        skull.moveTo(c.x + Math.cos(angle) * radius,
                c.y + Math.sin(angle * 3.0D + s.wave * 1.7D) * SKULL_BOB_AMP,
                c.z + Math.sin(angle) * radius,
                wither.getYRot(), 0.0F);
        skull.setDangerous(true);
        skull.noPhysics = true;
        skull.setDeltaMovement(0.0D, 0.0D, 0.0D);
        skull.xPower = 0.0D;
        skull.yPower = 0.0D;
        skull.zPower = 0.0D;
        CompoundTag data = skull.getPersistentData();
        data.putBoolean("NaturalHit", true);
        data.putByte(SKULL_MODE_KEY, (byte) 1);
        data.putLong(SKULL_T0_KEY, now);
        data.putDouble(SKULL_R_KEY, radius);
        data.putDouble(SKULL_LAND_KEY, LAND_RADIUS0 + LAND_RADIUS_STEP * s.wave);
        data.putDouble(SKULL_A0_KEY, angle);
        data.putDouble(SKULL_SPIN_KEY, spin);
        data.putDouble(SKULL_BOB_KEY, angle * 3.0D + s.wave * 1.7D);
        data.putLong(SKULL_REL_KEY, now + (WAVE_RELEASE_TICK - s.waveTicks));
        serverLevel.addFreshEntity(skull);
        serverLevel.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, skull.getX(), skull.getY(), skull.getZ(),
                4, 0.12D, 0.12D, 0.12D, 0.01D);
    }

    private static void releaseWaveFx(WitherBoss wither, ServerLevel serverLevel, State s, double radius) {
        Vec3 c = center(wither);
        WitherTitleShow.spawnRing(serverLevel, c, radius,
                Math.min(64, (int) (radius * 4.0D)), ParticleTypes.END_ROD);
        serverLevel.playSound(null, c.x, c.y, c.z, SoundEvents.GENERIC_EXPLODE, SoundSource.HOSTILE,
                0.9F, 1.5F + 0.04F * s.wave);
    }

    private static void summonSword(WitherBoss wither, ServerLevel serverLevel, State s) {
        Vec3 c = center(wither);
        serverLevel.playSound(null, c.x, c.y, c.z, SoundEvents.ENDER_DRAGON_GROWL, SoundSource.HOSTILE, 3.0F, 0.75F);
        serverLevel.playSound(null, c.x, c.y, c.z, SoundEvents.WARDEN_SONIC_CHARGE, SoundSource.HOSTILE, 2.2F, 0.85F);
        int ceiling = serverLevel.getMaxBuildHeight() - 4;
        double startY = Math.min(s.groundY + SWORD_START_ABOVE, ceiling);
        s.swordStart = new Vec3(s.anchorX + SWORD_START_SIDE, startY, s.anchorZ + SWORD_START_SIDE);
        s.swordEnd = new Vec3(s.anchorX, s.groundY + 15.0D, s.anchorZ);
        WitherShowEffectEntity sword = WitherShowEffectEntity.spawn(
                serverLevel, s.swordStart, WitherShowEffectEntity.KIND_SOUL_SWORD, SWORD_SIZE, SWORD_LIFE_TICKS);
        if (sword != null) s.swordId = sword.getId();
    }

    private static void warnGround(WitherBoss wither, ServerLevel serverLevel, State s) {
        Vec3 ground = new Vec3(s.anchorX, s.groundY + 0.08D, s.anchorZ);
        WitherTitleShow.spawnRing(serverLevel, ground, 6.0D, 24, ParticleTypes.SOUL_FIRE_FLAME);
        if (s.stageTicks % 4 == 0) {
            WitherTitleShow.spawnRing(serverLevel, ground, 8.4D, 30, ParticleTypes.SOUL);
        }
        if (s.stageTicks == 1) {
            serverLevel.playSound(null, ground.x, ground.y, ground.z,
                    SoundEvents.NOTE_BLOCK_CHIME.get(), SoundSource.HOSTILE, 1.6F, 0.6F);
        }
    }

    private static void tickSwordFall(WitherBoss wither, ServerLevel serverLevel, State s) {
        double p = Math.min(1.0D, s.stageTicks / (double) SWORD_FALL_TICKS);
        // 缓慢起步、越落越快
        double eased = 0.18D * p + 0.82D * p * p;
        Vec3 pos = s.swordStart.lerp(s.swordEnd, eased);
        Entity sword = serverLevel.getEntity(s.swordId);
        if (sword != null) {
            // 写 deltaMovement 是为了让渲染端能按速度方向算剑尖朝向
            Vec3 prev = sword.position();
            sword.moveTo(pos.x, pos.y, pos.z);
            sword.setDeltaMovement(pos.x - prev.x, pos.y - prev.y, pos.z - prev.z);
            sword.hasImpulse = true;
        }
        serverLevel.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, pos.x, pos.y, pos.z, 2, 0.6D, 0.6D, 0.6D, 0.01D);
        if (s.stageTicks % 3 == 0) {
            serverLevel.sendParticles(ParticleTypes.END_ROD, pos.x, pos.y, pos.z, 2, 0.8D, 0.8D, 0.8D, 0.02D);
        }
        if (s.stageTicks >= SWORD_FALL_TICKS) {
            s.stage = S_SHOCK;
            s.stageTicks = 0;
            impact(wither, serverLevel, s);
        }
    }

    private static void impact(WitherBoss wither, ServerLevel serverLevel, State s) {
        discardSword(serverLevel, s);
        Vec3 ground = new Vec3(s.anchorX, s.groundY + 0.06D, s.anchorZ);
        WitherShowEffectEntity.spawn(serverLevel, ground, WitherShowEffectEntity.KIND_SOUL_NOVA, (float) NOVA_RADIUS, SHOCK_TICKS);
        serverLevel.sendParticles(ParticleTypes.EXPLOSION_EMITTER, s.anchorX, s.groundY + 1.0D, s.anchorZ, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        serverLevel.sendParticles(ParticleTypes.SOUL, s.anchorX, s.groundY + 0.8D, s.anchorZ,
                40, 2.0D, 1.2D, 2.0D, 0.05D);
        serverLevel.playSound(null, s.anchorX, s.groundY, s.anchorZ,
                SoundEvents.WARDEN_SONIC_BOOM, SoundSource.HOSTILE, 4.0F, 0.6F);
        serverLevel.playSound(null, s.anchorX, s.groundY, s.anchorZ,
                SoundEvents.GENERIC_EXPLODE, SoundSource.HOSTILE, 4.0F, 0.5F);
        serverLevel.playSound(null, s.anchorX, s.groundY + 4.0D, s.anchorZ,
                SoundEvents.WITHER_DEATH, SoundSource.HOSTILE, 2.5F, 0.55F);

        s.shockHits = SHOCK_HITS_MIN + serverLevel.getRandom().nextInt(SHOCK_HITS_MAX - SHOCK_HITS_MIN + 1);
        AABB box = new AABB(s.anchorX - NOVA_RADIUS, s.groundY - 6.0D, s.anchorZ - NOVA_RADIUS,
                s.anchorX + NOVA_RADIUS, s.groundY + 48.0D, s.anchorZ + NOVA_RADIUS);
        UUID witherId = wither.getUUID();
        List<LivingEntity> found = serverLevel.getEntitiesOfClass(LivingEntity.class, box, v ->
                v != wither && v.isAlive() && !(v instanceof WitherBoss)
                        && !WitherTitleHelper.isWitherServant(v, witherId)
                        && (!(v instanceof Player p) || (!p.isCreative() && !p.isSpectator())));
        List<LivingEntity> victims = found.size() > SHOCK_VICTIM_CAP ? found.subList(0, SHOCK_VICTIM_CAP) : found;

        MinecraftServer server = serverLevel.getServer();
        int tick = server.getTickCount();
        for (LivingEntity victim : victims) {
            // 冲击波由中心向外推开：越远结算越晚
            double dx = victim.getX() - s.anchorX;
            double dz = victim.getZ() - s.anchorZ;
            double dist = Math.sqrt(dx * dx + dz * dz);
            int delay = (int) Math.round(Math.min(1.0D, dist / NOVA_RADIUS) * SHOCK_SPREAD_TICKS);
            UUID victimId = victim.getUUID();
            int hits = s.shockHits;
            server.tell(new TickTask(tick + delay, () -> {
                if (!(serverLevel.getEntity(witherId) instanceof WitherBoss owner) || owner.isRemoved()) return;
                if (!(serverLevel.getEntity(victimId) instanceof LivingEntity target) || !target.isAlive()) return;
                float per = (SHOCK_FLAT + target.getMaxHealth() * SHOCK_HP_RATIO)
                        * WitherTitleConfig.phaseNovaDamageMultiplier();
                if (per <= 0.0F) return;
                for (int h = 0; h < hits && target.isAlive(); h++) {
                    WitherTitleEventHandler.attackUndefinedSoul(owner, target, per);
                }
            }));
        }
    }

    private static void discardSword(ServerLevel serverLevel, State s) {
        if (s.swordId >= 0 && serverLevel.getEntity(s.swordId) instanceof WitherShowEffectEntity sword) {
            sword.discard();
        }
        s.swordId = -1;
    }

    private static void finish(WitherBoss wither, ServerLevel serverLevel, State s) {
        restorePhysics(wither);
        STATES.remove(wither.getUUID());
        Vec3 c = center(wither);
        WitherTitleShow.spawnRing(serverLevel, c.add(0.0D, -1.0D, 0.0D), 3.4D, 30, ParticleTypes.PORTAL);
        serverLevel.playSound(null, c.x, c.y, c.z, SoundEvents.WITHER_SHOOT, SoundSource.HOSTILE, 1.6F, 0.6F);
    }

    /** 接在 AI 之后：每 tick 把本体钉在悬停点（含升降缓动与呼吸浮动）。 */
    public static void tickPostAi(WitherBoss wither) {
        State s = STATES.get(wither.getUUID());
        if (s == null || wither.level().isClientSide) return;
        // 半血护壳还在播时不要接管坐标。此时 anchor/hover 若仍是默认 0，
        // moveTo(0,0,0) 会把凋灵拽到世界原点，看起来就像突然被移除。
        if (s.stage == S_WAIT) return;
        wither.noPhysics = true;
        wither.setNoGravity(true);
        double y;
        if (s.stage == S_RISE) {
            double p = Math.min(1.0D, s.stageTicks / (double) RISE_TICKS);
            p = p * p * 0.5D + 0.5D * p;
            y = s.startY + (s.hoverY - s.startY) * p;
        } else if (s.stage == S_SHOCK) {
            double p = Math.min(1.0D, s.stageTicks / (SHOCK_TICKS * 0.81D));
            p = p * p * 0.4D + 0.6D * p;
            y = s.hoverY - (s.hoverY - (s.groundY + 1.5D)) * p;
        } else {
            y = s.hoverY + Math.sin(wither.level().getGameTime() * 0.06D) * 0.25D;
        }
        wither.moveTo(s.anchorX, y, s.anchorZ);
        wither.setDeltaMovement(Vec3.ZERO);
        wither.hasImpulse = true;
    }

    /** 环绕/甩出的凋灵骷髅的每 tick 运动（由 AbstractHurtingProjectileMixin 在 tick 末尾调用）。 */
    public static void tickSkull(WitherSkull skull, ServerLevel serverLevel) {
        CompoundTag data = skull.getPersistentData();
        byte mode = data.getByte(SKULL_MODE_KEY);
        if (mode == 0) return;
        // hasImpulse 保证 moveTo 写进去的位移不会被客户端插值抹掉，
        // 否则头颅在观战者眼里会「原地闪、不飞」。
        skull.hasImpulse = true;
        if (mode == 2) {
            // 已甩出：交给原版飞行，只做寿命兜底
            if (skull.tickCount >= SKULL_WAVE_LIFETIME) skull.discard();
            return;
        }
        if (!(skull.getOwner() instanceof WitherBoss wither) || wither.isRemoved()) {
            skull.discard();
            return;
        }
        long now = serverLevel.getGameTime();
        long t0 = data.getLong(SKULL_T0_KEY);
        double r = data.getDouble(SKULL_R_KEY);
        double spin = data.getDouble(SKULL_SPIN_KEY);
        double angle = data.getDouble(SKULL_A0_KEY) + (now - t0) * spin;
        Vec3 c = center(wither);
        Vec3 prev = skull.position();
        double nx = c.x + Mth.cos((float) angle) * r;
        double ny = c.y + Math.sin(data.getDouble(SKULL_BOB_KEY) + (now - t0) * SKULL_BOB_FREQ) * SKULL_BOB_AMP;
        double nz = c.z + Mth.sin((float) angle) * r;
        skull.moveTo(nx, ny, nz);
        // 用实际位移当速度：环绕越平滑，甩出瞬间的朝向也越准
        skull.setDeltaMovement(nx - prev.x, ny - prev.y, nz - prev.z);
        if (now >= data.getLong(SKULL_REL_KEY)) {
            data.putByte(SKULL_MODE_KEY, (byte) 2);
            // 不再从 34° 俯冲，而是直冲地面落点，形成一圈「砸地」的扩散
            double landR = data.getDouble(SKULL_LAND_KEY);
            State ps = STATES.get(wither.getUUID());
            double targetY = ps != null ? ps.groundY + 0.4D : skull.getY() - 12.0D;
            Vec3 from = skull.position();
            Vec3 target = new Vec3(c.x + Mth.cos((float) angle) * landR, targetY,
                    c.z + Mth.sin((float) angle) * landR);
            Vec3 dir = target.subtract(from).normalize();
            skull.noPhysics = false;
            skull.setDeltaMovement(dir.x * SKULL_RELEASE_SPEED, dir.y * SKULL_RELEASE_SPEED,
                    dir.z * SKULL_RELEASE_SPEED);
            skull.xPower = dir.x * SKULL_RELEASE_POWER;
            skull.yPower = dir.y * SKULL_RELEASE_POWER;
            skull.zPower = dir.z * SKULL_RELEASE_POWER;
        }
    }

    private static Vec3 center(WitherBoss wither) {
        return wither.position().add(0.0D, wither.getBbHeight() * 0.5D, 0.0D);
    }

    private static double groundY(ServerLevel level, double x, double z, int fromY) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos(Mth.floor(x), fromY, Mth.floor(z));
        int minY = level.getMinBuildHeight();
        for (int y = fromY; y >= minY; y--) {
            cursor.setY(y);
            if (!level.getBlockState(cursor).getCollisionShape(level, cursor).isEmpty()) {
                return y + 1.0D;
            }
        }
        return minY + 1.0D;
    }

    private static final class State {
        int stage = S_WAIT;
        int stageTicks;
        int wave;
        int waveTicks;
        double waveTwist;
        double anchorX;
        double anchorZ;
        double groundY;
        double hoverY;
        double startY;
        int swordId = -1;
        Vec3 swordStart;
        Vec3 swordEnd;
        int shockHits;
    }
}
