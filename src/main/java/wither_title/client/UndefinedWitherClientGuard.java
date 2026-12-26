package wither_title.client;

import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import wither_title.WitherTitleHelper;

/**
 * 客户端坐标兜底 + 客户端实体存活诊断。
 *
 * <p>服务端维护实体表，客户端核对移除来源、坐标与渲染状态。
 *
 * <ul>
 *   <li>实体还在、坐标坏 —— 用本地记录的最后一个正常坐标写回去（{@code setPosRaw}，会重建 AABB/区块归属）；</li>
 *   <li>实体还在、但不可见 —— 打印 pose / invisible / deathTime，判断是不是渲染分支被关掉；</li>
 *   <li>实体整个不见了 —— {@code entitiesForRendering()} 扫不到，意味着它已经被
 *       {@code TransientEntitySectionManager$Callback#onRemove} 从 entityStorage 摘掉，
 *       客户端只能靠重连/重新跟踪恢复。</li>
 * </ul>
 *
 * <p>诊断契约（砍完后 3 秒内必出现其一）：
 * <pre>
 * [client-guard] withers=1 undefined=true id=.. pos=(x, y, z) removed=false invisible=false pose=STANDING deathTime=0
 * [client-guard] withers=0 (previously tracked ...) — 客户端实体已被摘掉
 * </pre>
 */
@Mod.EventBusSubscriber(modid = "malice_enhanced", bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class UndefinedWitherClientGuard {

    private static final Logger LOGGER = LoggerFactory.getLogger("UndefinedWitherGuard");

    /** 心跳间隔：5 秒一条，只在视野里有未定义凋灵时打，平时完全不刷屏 */
    private static final int HEARTBEAT_TICKS = 100;

    /** 追踪到的最后一只未定义凋灵，用于"客户端实体整个消失"的判定 */
    private static java.lang.ref.WeakReference<WitherBoss> tracked = new java.lang.ref.WeakReference<>(null);
    private static UUID trackedUuid;
    private static int trackedId = -1;
    private static Vec3 trackedPos;
    private static boolean vanishReported;

    private static long ticks;

    private UndefinedWitherClientGuard() {
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            resetTracking();
            return;
        }

        ticks++;
        int withers = 0;
        int undefined = 0;
        WitherBoss found = null;

        for (Entity entity : level.entitiesForRendering()) {
            if (!(entity instanceof WitherBoss wither)) continue;
            withers++;

            boolean isUndefined = WitherTitleHelper.isUndefinedWither(wither);
            if (!isUndefined) continue;
            undefined++;
            if (found == null) found = wither;

            // 服务端正式移除包优先，其余异常移除标记可恢复
            try {
                wither_title.WitherGuardGeneric.clientConsistencyCheck(wither);
            } catch (Throwable ignored) {
            }

            repairClientHealthState(wither);

            Vec3 pos = wither.position();
            Vec3 previous = WitherTitleHelper.getClientLastPos(wither);
            boolean extremeJump = previous != null && previous.distanceToSqr(pos) > 4.0E6D * 4.0E6D;
            if (!isBadPos(pos) && !extremeJump) {
                WitherTitleHelper.setClientLastPos(wither, pos);
                continue;
            }

            Vec3 last = WitherTitleHelper.getClientLastPos(wither);
            if (last != null) {
                wither.setPos(last.x, last.y, last.z);
                wither.setDeltaMovement(Vec3.ZERO);
                LOGGER.warn("[wither-guard] client position restored {} -> {} (id={})", pos, last, wither.getId());
            } else {
                LOGGER.warn("[wither-guard] client position is {} but no last good position (id={})",
                        pos, wither.getId());
            }
        }

        if (found != null) {
            boolean newlyTracked = trackedUuid == null || !trackedUuid.equals(found.getUUID());
            tracked = new java.lang.ref.WeakReference<>(found);
            trackedUuid = found.getUUID();
            trackedId = found.getId();
            trackedPos = found.position();
            vanishReported = false;

            boolean heartbeat = ticks % HEARTBEAT_TICKS == 0;
            if (newlyTracked || heartbeat) {
                LOGGER.info("[client-guard] withers={} undefined={} id={} pos=({}, {}, {}) removed={} "
                                + "invisible={} pose={} deathTime={}",
                        withers, undefined, found.getId(),
                        trim(found.getX()), trim(found.getY()), trim(found.getZ()),
                        found.isRemoved(), found.isInvisible(), poseName(found), found.deathTime);
            }
            return;
        }

        WitherBoss previous = tracked.get();
        if (previous != null && (previous.level() != level || WitherTitleHelper.isServerRemovedOnClient(previous))) {
            resetTracking();
            return;
        }
        if (trackedUuid != null && !vanishReported) {
            vanishReported = true;
            LOGGER.warn("[client-guard] withers={} undefined={} (previously tracked id={} uuid={} lastPos={}) "
                            + "— client entity evicted while server may still be ticking it",
                    withers, undefined, trackedId, trackedUuid,
                    trackedPos == null ? "?" : "(" + trim(trackedPos.x) + ", " + trim(trackedPos.y)
                            + ", " + trim(trackedPos.z) + ")");
        }
    }

    /** 客户端最后见到的正常血量（含 delta 修正前的数据槽值） */
    private static final java.util.Map<UUID, Float> CLIENT_LAST_HEALTH = new java.util.HashMap<>();
    private static final java.util.Map<UUID, Long> CLIENT_HEAL_LOG = new java.util.HashMap<>();

    /**
     * 客户端血量/姿态修复。
     *
     * <p>外部模组给 {@code getHealth()} 注入了 delta 通道（显示值 = DATA_HEALTH + delta），
     * delta 一旦被刷成很负的数（日志里见过 raw=-1035），客户端就会认为凋灵已经死亡：
     * 血条显示负数、死亡动画一直播放（倒地发红）、实体变成"棍木"打不动 —— 但服务端真血其实还很高。
     *
     * <p>这里每 tick 用"客户端见过的最小合理值"把数据槽拉回正数，并把死亡/倒地状态复位。
     */
    private static void repairClientHealthState(WitherBoss wither) {

        float stored = readClientHealth(wither);
        Float last = CLIENT_LAST_HEALTH.get(wither.getUUID());
        boolean sane = Float.isFinite(stored) && stored >= 0.5F;

        if (sane) {
            CLIENT_LAST_HEALTH.put(wither.getUUID(), stored);
        } else {
            float fallback = last != null ? last : wither.getMaxHealth();
            writeClientHealth(wither, fallback);
            long now = wither.level().getGameTime();
            Long logged = CLIENT_HEAL_LOG.get(wither.getUUID());
            if (logged == null || now - logged > 40L) {
                CLIENT_HEAL_LOG.put(wither.getUUID(), now);
                LOGGER.warn("[wither-guard] client health repaired {} -> {} (id={})", stored, fallback, wither.getId());
            }
        }

        // 死亡姿态复位：任何"血量正常却还在倒地"的情况都拉回来
        if (wither.deathTime != 0) {
            wither.deathTime = 0;
        }
        if (wither.getPose() == Pose.DYING || wither.getPose() == Pose.SLEEPING) {
            wither.setPose(Pose.STANDING);
        }
        if (wither.isInvisible()) {
            wither.setInvisible(false);
        }
    }

    private static float readClientHealth(WitherBoss wither) {
        try {
            return wither.getEntityData().get(
                    com.enchantmentSkill.mixin.LivingEntityAccessor.shatter$getDataHealthId());
        } catch (Throwable ignored) {
            return wither.getHealth();
        }
    }

    private static void writeClientHealth(WitherBoss wither, float value) {
        try {
            wither.getEntityData().set(
                    com.enchantmentSkill.mixin.LivingEntityAccessor.shatter$getDataHealthId(), value);
        } catch (Throwable ignored) {
        }
    }

    private static boolean isBadPos(Vec3 pos) {
        return !Double.isFinite(pos.x) || !Double.isFinite(pos.y) || !Double.isFinite(pos.z)
                || Math.abs(pos.x) > 30_000_000D || Math.abs(pos.z) > 30_000_000D || Math.abs(pos.y) > 10_000D;
    }

    private static String poseName(WitherBoss wither) {
        Pose pose = wither.getPose();
        return pose == null ? "null" : pose.name();
    }

    private static String trim(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }

    private static void resetTracking() {
        tracked.clear();
        trackedUuid = null;
        trackedId = -1;
        trackedPos = null;
        vanishReported = false;
        ticks = 0;
    }
}
