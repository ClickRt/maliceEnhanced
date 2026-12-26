package wither_title;

import com.enchantmentSkill.compat.CompatConfig;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.entity.EntityLookup;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 从原版边界检查坐标、实体表和客户端的一致性。
 *
 * <ol>
 *   <li><b>极端坐标跃迁围栏</b>（服务端）：未定义凋灵被写到世界外的非法坐标（|x|/|z| 超过
 *       3e7 或非有限值）且不是本模组自己的传送/卸载时，拉回上一 tick 的合法位置。</li>
 *   <li><b>实体表存在性巡检</b>（服务端）：不仅看 {@code getRemovalReason()}，还检查实体
 *       是否还能 {@code level.getEntity(uuid)} 找到；非自身尾杀/卸载导致的缺失，立刻把
 *       实体重新挂回世界并还原位置。</li>
 *   <li><b>客户端一致性守卫</b>（客户端）：凋灵的「血条在 / 实体消失」或「被瞬移到极端坐标」
 *       与客户端同步包标记配合恢复误写，正常服务端移除放行。</li>
 * </ol>
 *
 * 开关：{@link CompatConfig#genericGuardsEnabled()}。被 {@link WitherTitleEventHandler}
 * 的 {@code @SubscribeEvent} 调用（不新增任何事件订阅）。
 */
public final class WitherGuardGeneric {
    private static final Logger LOGGER = LoggerFactory.getLogger("UndefinedWitherGuard");

    /** 原版世界边界约为 ±29,999,984；留一点余量。 */
    private static final double MAX_WORLD_COORD = 30_000_000.0D;
    /** 极端坐标跃迁的判定：单 tick 位移超过该值且不是本模组自己的传送/尾杀。 */
    private static final double EXTREME_JUMP = 4_000_000.0D;

    private static final Map<UUID, Vec3> LAST_LEGAL_POS = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_LOG_TICK = new ConcurrentHashMap<>();

    private WitherGuardGeneric() {
    }

    static boolean enabled() {
        try {
            return CompatConfig.genericGuardsEnabled();
        } catch (Throwable ignored) {
            return true;
        }
    }

    // =====================================================================================
    // 1) 极端坐标跃迁围栏（服务端 tick START / 任意位置检查点）
    // =====================================================================================

    static void fenceExtremePosition(WitherBoss wither) {
        if (!enabled() || wither == null || wither.level().isClientSide) return;
        if (WitherTitleHelper.isSelfRemovalAllowed() || wither.getRemovalReason() != null
                && !wither.getRemovalReason().shouldDestroy()) return;
        Vec3 pos = wither.position();
        Vec3 last = LAST_LEGAL_POS.get(wither.getUUID());

        boolean illegal = !isFinite(pos)
                || Math.abs(pos.x) > MAX_WORLD_COORD || Math.abs(pos.z) > MAX_WORLD_COORD
                || Math.abs(pos.y) > 10_000.0D;
        boolean jump = last != null && last.distanceTo(pos) > EXTREME_JUMP;

        if (illegal || jump) {
            Vec3 safe = last != null && isLegal(last) ? last : WitherTitleHelper.getSafePos(wither);
            if (safe != null && isLegal(safe)) {
                wither.setPos(safe.x, safe.y, safe.z);
                wither.setDeltaMovement(Vec3.ZERO);
                logThrottled(wither, "extreme position fence: {} -> {} (illegal={} jump={})",
                        pos, safe, illegal, jump);
            } else {
                logThrottled(wither, "extreme position fence: {} (no safe pos)", pos);
            }
            return;
        }
        if (isLegal(pos)) {
            LAST_LEGAL_POS.put(wither.getUUID(), pos);
        }
    }

    // =====================================================================================
    // 2) 实体表存在性巡检（服务端）
    // =====================================================================================

    /** 在可 tick 区块检查两个索引与当前 section。彻底离表才走 addFreshEntity。 */
    static void checkEntityPresence(WitherBoss wither, ServerLevel level) {
        Entity.RemovalReason reason = wither.getRemovalReason();
        if (WitherTitleHelper.isSelfRemovalAllowed() || (reason != null && !reason.shouldDestroy())) return;
        if (!enabled() && reason == null) return;
        if (!isLegal(wither.position())) return;
        if (reason == null && !level.isPositionEntityTicking(wither.blockPosition())) return;
        Entity byUuid = level.getEntity(wither.getUUID());
        Entity byId = level.getEntity(wither.getId());
        if ((byUuid != null && byUuid != wither) || (byId != null && byId != wither)) return;
        if (reason != null) {
            WitherTitleHelper.clearRemovalReason(wither);
            WitherTitleHelper.restoreDisplayHealth(wither, WitherTitleHelper.getHiddenHp(wither));
        }
        if (byUuid == wither && byId == wither) {
            if (!enabled() || !level.getEntities((Entity) null, wither.getBoundingBox(), e -> e == wither).isEmpty()) return;
        }
        try {
            PersistentEntitySectionManager<Entity> manager = ObfuscationReflectionHelper.getPrivateValue(
                    ServerLevel.class, level, "f_143244_");
            if (manager == null) return;
            if (!manager.isLoaded(wither.getUUID()) && byUuid == null && byId == null) {
                if (WitherTitleHelper.isFinalSkill(wither) || WitherTitleHelper.isResurrecting(wither)
                        || !level.isPositionEntityTicking(wither.blockPosition())) return;
                WitherTitleHelper.beginResurrect(wither);
                try {
                    if (!level.addFreshEntity(wither)) {
                        logThrottled(wither, "rejoin rejected uuid={}", wither.getUUID());
                        return;
                    }
                } finally {
                    WitherTitleHelper.endResurrect(wither);
                }
                WitherTitleHelper.restoreDisplayHealth(wither, WitherTitleHelper.getHiddenHp(wither));
                WitherTitleHelper.setDiveGhost(wither, false);
                wither.setInvisible(false);
                wither.noPhysics = false;
                wither.setDeltaMovement(Vec3.ZERO);
            } else {
                // 已知 UUID 不能重复加入世界，局部补回丢失的可见索引或空间索引。
                if (!manager.isLoaded(wither.getUUID())) return;
                EntitySectionStorage<Entity> storage = ObfuscationReflectionHelper.getPrivateValue(
                        PersistentEntitySectionManager.class, manager, "f_157495_");
                if (storage == null) return;
                long key = SectionPos.asLong(wither.blockPosition());
                EntitySection<Entity> section = storage.getOrCreateSection(key);
                if (!section.getStatus().isAccessible()) return;
                if (section.getEntities().noneMatch(e -> e == wither)) {
                    Object callback = ObfuscationReflectionHelper.getPrivateValue(Entity.class, wither, "f_146801_");
                    if (callback == null) return;
                    var sectionKey = ObfuscationReflectionHelper.findField(callback.getClass(), "f_157610_");
                    if (sectionKey.getLong(callback) != key) return;
                    var current = ObfuscationReflectionHelper.findField(callback.getClass(), "f_157611_");
                    current.set(callback, section);
                    section.add(wither);
                }
                if (byUuid == null || byId == null) {
                    EntityLookup<Entity> visible = ObfuscationReflectionHelper.getPrivateValue(
                            PersistentEntitySectionManager.class, manager, "f_157494_");
                    if (visible == null) return;
                    visible.remove(wither);
                    visible.add(wither);
                }
            }
            logThrottled(wither, "entity presence repaired uuid={} reason={}", wither.getUUID(), reason);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            logThrottled(wither, "entity presence check failed uuid={} error={}", wither.getUUID(), ex.toString());
        }
    }

    // =====================================================================================
    // 3) 客户端一致性守卫（服务端移除包优先）
    // =====================================================================================

    public static void clientConsistencyCheck(WitherBoss wither) {
        if (!enabled() || wither == null || !wither.level().isClientSide) return;
        if (WitherTitleHelper.isServerRemovedOnClient(wither)) return;
        Entity.RemovalReason reason = wither.getRemovalReason();
        if (reason != null && reason.shouldDestroy() && !WitherTitleHelper.isSelfRemovalAllowed()) {
            WitherTitleHelper.clearRemovalReason(wither);
            logThrottled(wither, "client removal flag restored uuid={} reason={}", wither.getUUID(), reason);
        }
        Vec3 pos = wither.position();
        if (!isFinite(pos) || Math.abs(pos.x) > MAX_WORLD_COORD || Math.abs(pos.z) > MAX_WORLD_COORD) {
            logThrottled(wither, "client: undefined wither at illegal position {} uuid={}", pos, wither.getUUID());
        }
    }

    // =====================================================================================
    // 清理
    // =====================================================================================

    static void forget(UUID id) {
        LAST_LEGAL_POS.remove(id);
        LAST_LOG_TICK.remove(id);
    }

    static void clearAll() {
        LAST_LEGAL_POS.clear();
        LAST_LOG_TICK.clear();
    }

    // =====================================================================================
    // 工具
    // =====================================================================================

    private static boolean isFinite(Vec3 v) {
        return v != null && Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }

    private static boolean isLegal(Vec3 v) {
        return isFinite(v) && Math.abs(v.x) <= MAX_WORLD_COORD && Math.abs(v.z) <= MAX_WORLD_COORD
                && Math.abs(v.y) <= 10_000.0D;
    }

    private static void logThrottled(WitherBoss wither, String fmt, Object... args) {
        try {
            long now = wither.level().getGameTime();
            Long last = LAST_LOG_TICK.get(wither.getUUID());
            if (last != null && now - last < 40L) return;
            LAST_LOG_TICK.put(wither.getUUID(), now);
        } catch (Throwable ignored) {
        }
        LOGGER.warn("[wither-guard-generic] " + fmt, args);
    }
}
