package weapon;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 破限杀手：只破「伤害上限」，<b>不破无敌帧</b>。
 *
 * <p>一次命中的处理顺序：
 * <ol>
 *   <li>回读 {@code getHealth()}，算出这一击被上限吃掉了多少；</li>
 *   <li>确认这一击<b>真的打进去过</b>（血量掉了）——没掉说明目标在无敌 / 阶段免疫，
 *       那不是限伤，直接放弃；</li>
 *   <li><b>当场</b>把差额写进目标的权威血量存储。</li>
 * </ol>
 *
 * <p>「当场」的落点就是<b>被命中的下一个 server tick 开头</b>：破限判定本来就挂在
 * {@code ServerTickEvent.START}（命中那一 tick 已结束、血量已定型），所以写完之后
 * 目标这一 tick 一动手就是补齐的血量，看不出任何延迟，也不会在后续 tick 里反复改血。
 * 穹外（武器侧灵魂伤害）更早：命中当场就补。
 *
 * <p>红线：
 * <ul>
 *   <li>这一击必须先真的打进去过（不破无敌）；</li>
 *   <li>只落地一次；写入没生效最多再试两 tick，之后放弃；</li>
 *   <li>同一目标不叠加：已有一笔待结账时不把新差额攒进去；</li>
 *   <li>不动目标的受击闸：不延长、不清除它自己的无敌帧与命中冷却。</li>
 * </ul>
 */
public final class LimitBreakPursuit {

    private static final org.slf4j.Logger LOGGER =
            org.slf4j.LoggerFactory.getLogger("LimitBreakPursuit");

    /** 判定的最小门槛：本应打出不足该值时不改血，避免小额伤害被误差误判。 */
    private static final float MIN_INTENDED = 2.0F;

    /** 残量小于该值就算补齐。 */
    private static final float REMAINING_EPSILON = 0.5F;

    /** 最多尝试几次写入（每次间隔 1 tick）。首次失败多半是目标这一 tick 自己写回了血。 */
    private static final int MAX_ATTEMPTS = 3;

    /** 同一目标挂起的记录；同一时刻只保留一笔，后续命中不累加。 */
    private static final Map<UUID, Claim> PENDING = new ConcurrentHashMap<>();

    /** 正在执行破限改血的标记（让顺带触发的处理器知道「这不是新的一刀」）。 */
    private static final ThreadLocal<Boolean> DELIVERING = ThreadLocal.withInitial(() -> false);

    /** 当前线程是否正在执行破限改血。 */
    public static boolean isDelivering() {
        return Boolean.TRUE.equals(DELIVERING.get());
    }

    /** 一次改血；返回是否确认目标血量真的下降了。 */
    @FunctionalInterface
    public interface Write {
        boolean write(LivingEntity target, float amount);
    }

    private static final class Claim {
        final LivingEntity target;
        final Write write;
        final float remaining;
        int attempts;

        Claim(LivingEntity target, Write write, float remaining) {
            this.target = target;
            this.write = write;
            this.remaining = remaining;
        }
    }

    private LimitBreakPursuit() {
    }

    /**
     * 判定并登记破限。
     *
     * @param guard        重入守卫
     * @param target       被打的目标
     * @param healthBefore 出手前 {@code getHealth()} 快照
     * @param intended     这一击「本应」打出多少
     * @param bonus        已经额外打出的量（算进「已打出」）
     * @param write        改血函数
     * @return 是否登记了破限
     */
    public static boolean resolve(ThreadLocal<Boolean> guard, LivingEntity target, LivingEntity attacker,
                                  float healthBefore, float intended, float bonus, Write write) {
        if (target == null || write == null) return false;
        if (isGuarding(guard)) return false;
        if (!target.isAlive()) return false;
        if (target instanceof Player) return false;           // 玩家侧走灵魂之心自己的限伤链
        if (target instanceof WitherBoss wither
                && wither_title.WitherTitleHelper.isUndefinedWither(wither)) return false;  // 自家 Boss 有专用通道

        float landed = Math.max(0.0F, healthBefore - target.getHealth());
        float actual = landed + Math.max(0.0F, bonus);
        if (!Float.isFinite(intended) || intended <= MIN_INTENDED) return false;

        // ★ 只破「上限」，不破「无敌」：这一击要是压根没打进去（目标在无敌帧、
        //   阶段免疫、或自己的 hurt() 直接拒绝），那就是无敌而不是限伤，一律不碰。
        //   判据纯行为：血量一点没掉 = 没打进去。
        if (landed <= REMAINING_EPSILON) return false;

        // 唯一的「打穿」判据：这一击有没有打出全额。
        float deficit = intended - actual;
        // 改到「能打死它」为止就够：面板值可能是 1e33，多写没有意义。
        float health = Math.max(0.0F, target.getHealth());
        if (Float.isFinite(health) && health > 0.0F) deficit = Math.min(deficit, health);
        if (deficit <= REMAINING_EPSILON) return false;

        // ★ 当场写，不等下一 tick。调用点本身已经在「命中之后、目标行动之前」，
        //   这一刀掉多少血由目标决定，剩下的差额在这里直接补齐 —— 玩家看到的就是
        //   「这一刀打满了」，没有任何延迟感。
        boolean previous = DELIVERING.get();
        DELIVERING.set(true);
        try {
            float before = target.getHealth();
            write.write(target, deficit);
            if (target.getHealth() < before - 0.001F) {
                if (attacker != null) target.setLastHurtByMob(attacker);
                return true;
            }
        } catch (Throwable t) {
            LOGGER.warn("[limit-break] write failed on {}", target.getClass().getName(), t);
        } finally {
            DELIVERING.set(previous);
        }

        // 没写进去：目标多半在这一 tick 后面又把自己的血写回来了。
        // 下一 tick 开头再试，最多再试 {@link #MAX_ATTEMPTS} 次。
        final float amount = deficit;
        PENDING.compute(target.getUUID(), (key, existing) -> {
            // 已经有账挂着就不再叠：叠起来等于把多刀的差额攒成一发。
            if (existing != null && existing.target == target) return existing;
            return new Claim(target, write, amount);
        });
        return true;
    }

    /**
     * 兜底补写：只有在 {@link #resolve} 当场写失败（目标随后又把血写回去）时才用得上。
     *
     * <p>{@code ServerTickEvent.START} 在所有实体 tick 之前，所以这里补完目标立刻
     * 带着补齐的血量行动。最多再试 {@link #MAX_ATTEMPTS} 次，之后放弃。
     */
    public static void tick() {
        if (PENDING.isEmpty()) return;
        for (Iterator<Map.Entry<UUID, Claim>> it = PENDING.entrySet().iterator(); it.hasNext(); ) {
            Claim claim = it.next().getValue();
            LivingEntity target = claim.target;
            if (target == null || target.isRemoved() || !target.isAlive()) {
                it.remove();
                continue;
            }
            if (target.level().isClientSide) {
                it.remove();
                continue;
            }

            boolean previous = DELIVERING.get();
            DELIVERING.set(true);
            try {
                float before = target.getHealth();
                claim.write.write(target, claim.remaining);
                if (target.getHealth() < before - 0.001F) {
                    it.remove();          // 写进去了，立刻结账
                    continue;
                }
            } catch (Throwable t) {
                LOGGER.warn("[limit-break] write failed on {}", target.getClass().getName(), t);
                it.remove();
                continue;
            } finally {
                DELIVERING.set(previous);
            }

            // 没写进去：多半是目标这一 tick 自己把血写回来了，下一 tick 再试一次。
            if (++claim.attempts >= MAX_ATTEMPTS) it.remove();
        }
    }

    private static boolean isGuarding(ThreadLocal<Boolean> guard) {
        return guard != null && Boolean.TRUE.equals(guard.get());
    }

    /** 实体真正消失时由 {@code EntityLeaveLevelEvent} 回调清理，避免静态表按 UUID 泄漏。 */
    public static void forget(UUID id) {
        if (id != null) PENDING.remove(id);
    }

    /** 供调试用：当前挂起的待改血量。 */
    public static float pendingAmount(UUID id) {
        Claim claim = id == null ? null : PENDING.get(id);
        return claim == null ? 0.0F : claim.remaining;
    }
}
