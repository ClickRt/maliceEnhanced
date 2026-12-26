package wither_title;

import com.enchantmentSkill.mixin.WitherBossAccessor;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * 未定义凋灵/头衔凋灵的"演出层"：所有纯表现（粒子、声音、闪电、视觉实体）统一从这里发。
 * <p>
 * 与伤害逻辑分开，方便单独调手感；每个方法都只做视觉/听觉，不改血量、不改 AI。
 */
public final class WitherTitleShow {
    /** 瞬移后的残影/闪白时长（tick）。 */
    public static final int BLINK_DURATION = 10;
    /** 半血护壳持续时间（tick）。 */
    public static final int PHASE_DURATION = 70;
    /** 落雷预警到真正劈下的间隔（tick）。 */
    public static final int ZAP_WARN_TICKS = 20;

    private WitherTitleShow() {
    }

    /** 瞬移落点：环形余烬 + 灵魂粒子 + 记录连闪倒计时（客户端据此画残影）。 */
    public static void markBlink(ServerLevel serverLevel, WitherBoss wither) {
        WitherTitleHelper.setBlinkTicks(wither, BLINK_DURATION);
        Vec3 dest = wither.position().add(0.0D, wither.getBbHeight() * 0.5D, 0.0D);
        spawnRing(serverLevel, dest, 2.4D, 26, ParticleTypes.END_ROD);
        serverLevel.sendParticles(ParticleTypes.PORTAL, dest.x, dest.y, dest.z, 24, 0.5D, 0.9D, 0.5D, 0.25D);
    }

    /** 凋零之首炸开时的火系爆燃（橙色，随威力放大）。 */
    public static void emberBurst(ServerLevel serverLevel, Vec3 pos, float power) {
        float radius = 3.0F + power * 0.9F;
        WitherShowEffectEntity.spawn(serverLevel, pos, WitherShowEffectEntity.KIND_EMBER_RING, radius, 30);
        RandomSource random = serverLevel.getRandom();
        for (int i = 0; i < 22; i++) {
            double angle = random.nextDouble() * (Math.PI * 2.0D);
            double r = radius * (0.55D + random.nextDouble() * 0.45D);
            serverLevel.sendParticles(ParticleTypes.FLAME,
                    pos.x + Mth.cos((float) angle) * r,
                    pos.y + 0.06D + random.nextDouble() * 0.4D,
                    pos.z + Mth.sin((float) angle) * r,
                    1, 0.02D, 0.05D, 0.02D, 0.02D);
        }
        serverLevel.playSound(null, pos.x, pos.y, pos.z, SoundEvents.GENERIC_EXPLODE, SoundSource.HOSTILE, 0.7F, 0.75F);
    }

    /** 凋零之首炸开时的冰系绽放（蓝色霜环）。 */
    public static void frostBurst(ServerLevel serverLevel, Vec3 pos) {
        WitherShowEffectEntity.spawn(serverLevel, pos, WitherShowEffectEntity.KIND_FROST_RING, 3.4F, 26);
        RandomSource random = serverLevel.getRandom();
        for (int i = 0; i < 14; i++) {
            double angle = random.nextDouble() * (Math.PI * 2.0D);
            double r = 0.6D + random.nextDouble() * 2.4D;
            serverLevel.sendParticles(ParticleTypes.SNOWFLAKE,
                    pos.x + Mth.cos((float) angle) * r,
                    pos.y + 0.1D + random.nextDouble() * 0.6D,
                    pos.z + Mth.sin((float) angle) * r,
                    1, 0.02D, 0.02D, 0.02D, 0.0D);
        }
        serverLevel.playSound(null, pos.x, pos.y, pos.z,
                SoundEvents.NOTE_BLOCK_CHIME.get(), SoundSource.HOSTILE, 0.9F, 1.7F);
    }

    /**
     * 落雷预警：先在地上画一个金圈 + 充能音效，{@link #ZAP_WARN_TICKS} 后如果目标还在圈里就真的劈下来
     * （并把 {@code onStrike} 交给调用方结算伤害），否则劈在原地。
     */
    public static void zapWarn(ServerLevel serverLevel, WitherBoss wither, LivingEntity target, Runnable onStrike) {
        Vec3 mark = target.position();
        boolean undefined = WitherTitleHelper.isUndefinedWither(wither);
        UUID targetId = target.getUUID();
        WitherShowEffectEntity.spawn(serverLevel, mark, WitherShowEffectEntity.KIND_ZAP_MARK, 1.6F, ZAP_WARN_TICKS);
        UUID witherId = wither.getUUID();
        serverLevel.getServer().tell(new TickTask(serverLevel.getServer().getTickCount() + ZAP_WARN_TICKS, () -> {
            if (!(serverLevel.getEntity(witherId) instanceof WitherBoss owner) || owner.isRemoved()) return;
            Vec3 strike = mark;
            if (serverLevel.getEntity(targetId) instanceof LivingEntity living
                    && living.isAlive() && nearPos(living.position(), mark, 2.0D)) {
                strike = living.position();
                if (onStrike != null) onStrike.run();
            }
            spawnStrikeBolt(serverLevel, strike, undefined);
        }));
        serverLevel.playSound(null, mark.x, mark.y, mark.z,
                SoundEvents.WARDEN_SONIC_CHARGE, SoundSource.HOSTILE, 0.6F, 1.7F);
    }

    private static void spawnStrikeBolt(ServerLevel serverLevel, Vec3 pos, boolean undefined) {
        LightningBolt lightning = EntityType.LIGHTNING_BOLT.create(serverLevel);
        if (lightning != null) {
            lightning.moveTo(pos.x, pos.y, pos.z);
            lightning.setVisualOnly(true);
            if (undefined) WitherTitleHelper.setLightningColor(lightning, WitherTitleHelper.UNDEFINED_LIGHTNING_COLOR);
            serverLevel.addFreshEntity(lightning);
        }
        spawnRing(serverLevel, pos, 2.0D, 20, ParticleTypes.ELECTRIC_SPARK);
        serverLevel.playSound(null, pos.x, pos.y, pos.z,
                SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.HOSTILE, 0.5F, 1.4F);
    }

    /** 半血阶段：护壳实体 + 三波扩散环 + 低频轰鸣，期间压制凋灵头部的发射冷却。 */
    public static void startPhaseSurge(ServerLevel serverLevel, WitherBoss wither) {
        WitherTitleHelper.setPhaseTicks(wither, PHASE_DURATION);
        Vec3 center = wither.position().add(0.0D, wither.getBbHeight() * 0.5D, 0.0D);
        WitherShowEffectEntity.attach(serverLevel, center, WitherShowEffectEntity.KIND_PHASE_SHELL,
                4.2F, PHASE_DURATION, wither.getUUID());
        serverLevel.playSound(null, center.x, center.y, center.z,
                SoundEvents.WITHER_AMBIENT, SoundSource.HOSTILE, 2.4F, 0.45F);
        serverLevel.playSound(null, center.x, center.y, center.z,
                SoundEvents.WITHER_SPAWN, SoundSource.HOSTILE, 1.4F, 0.7F);

        int tick = serverLevel.getServer().getTickCount();
        int[] waves = new int[]{8, 24, 40};
        double[] radii = new double[]{3.2D, 5.0D, 7.2D};
        UUID id = wither.getUUID();
        for (int i = 0; i < waves.length; i++) {
            double radius = radii[i];
            serverLevel.getServer().tell(new TickTask(tick + waves[i], () -> {
                if (serverLevel.getEntity(id) instanceof WitherBoss boss && boss.isAlive()) {
                    Vec3 c = boss.position().add(0.0D, boss.getBbHeight() * 0.5D, 0.0D);
                    spawnRing(serverLevel, c, radius, 34, ParticleTypes.END_ROD);
                    spawnRing(serverLevel, c, radius * 0.6D, 18, ParticleTypes.SOUL);
                }
            }));
        }
    }

    /** 护壳期间压住三个头的发射冷却，避免"演出时还在乱吐骷髅"。 */
    public static void holdHeadCooldown(WitherBoss wither) {
        int[] next = ((WitherBossAccessor) wither).getNextHeadUpdate();
        for (int i = 0; i < next.length; i++) {
            int earliest = wither.tickCount + 8 + i * 6;
            if (next[i] < earliest) next[i] = earliest;
        }
    }

    /** 在水平面上撒一圈粒子。 */
    public static void spawnRing(ServerLevel level, Vec3 center, double radius, int count, ParticleOptions option) {
        for (int i = 0; i < count; i++) {
            double angle = (double) i / (double) count * (Math.PI * 2.0D);
            level.sendParticles(option,
                    center.x + Mth.cos((float) angle) * radius,
                    center.y + (option == ParticleTypes.SOUL ? 0.3D : 0.08D),
                    center.z + Mth.sin((float) angle) * radius,
                    1, 0.01D, 0.01D, 0.01D, 0.0D);
        }
    }

    public static boolean nearPos(Vec3 a, Vec3 b, double range) {
        return a.distanceToSqr(b) <= range * range;
    }
}
