package com.enchantmentSkill.positive.shatter;

import com.enchantmentSkill.positive.bloodDebt.BloodDebtEventHandler;
import com.enchantmentSkill.positive.luckHit.LuckyHitEventHandler;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import weapon.LimitBreakPursuit;
import weapon.SoulSwordEventHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 破限附魔（SHATTERER）核心事件处理器 —— 泛化路线。
 *
 * <p>不识别任何具体 mod / 实体类名，也不清任何第三方无敌帧字段。
 * 做法与 AttackAndDefend.md §1.3 / §9.3 的「行为比对 + 追击」一致：
 * <ol>
 *   <li>攻击时先算出这一击「本应打出多少」（intended，护甲前的面板理论值）；</li>
 *   <li>对「{@code hurt()} 直接拒绝、伤害事件链根本不触发」的目标，
 *       在 {@link AttackEntityEvent} 上预登记同一份 intended；</li>
 *   <li>在 {@link LivingDamageEvent} 阶段用含幸运一击 / 血债倍率的实测值覆盖预登记；</li>
 *   <li>下一 tick 开头回读 {@code getHealth()}，把「实际掉血 actual」与 intended 做行为比对；</li>
 *   <li>actual + 0.5 仍小于 intended —— 无论目标把上限藏在事件之后、{@code hurt()} 局部变量，
 *       还是自己的伤害闸门里 —— 都交给 {@link LimitBreakPursuit} 处理。</li>
 * </ol>
 *
 * <p>判定只依赖「打之前多少血、打完剩多少血」，不依赖任何目标反射字段，因此对任何实现
 * 限伤方式的模组 / Boss 都一视同仁。
 *
 * <p>边界（由 {@link LimitBreakPursuit} 保证）：这一击必须真的打进去过
 * （血量一点没掉 = 目标在无敌，直接放弃）；差额在<b>下一个 server tick 开头</b>落地一次；
 * 同一目标不叠加。
 */
@Mod.EventBusSubscriber(bus = Mod.EventBusSubscriber.Bus.FORGE)
public class CustomModEventHandler {

    /** 行为比对门槛：应打出的伤害不足此值时不追击，避免小额伤害被误差误判。 */
    private static final float MIN_INTENDED = 2.0F;

    /** 回读判定容差：与 LimitBreakPursuit 的 0.5F 保持一致。 */
    private static final float VERIFY_EPSILON = 0.5F;

    /** 破限追击的重入守卫（追击的直写若回落 hurt()，其事件不再二次进入本处理器）。 */
    private static final ThreadLocal<Boolean> PURSUIT_GUARD = ThreadLocal.withInitial(() -> false);

    /** 一次命中在「下一 tick 开头」做行为比对的挂起记录。 */
    private static final class PendingHit {
        final LivingEntity target;
        final LivingEntity attacker;
        final float healthBefore;
        float intended;
        /**
         * true 表示这份 intended 来自 {@code LivingDamageEvent}（已含幸运一击/血债等倍率）；
         * false 表示只是出手前的预登记（hurt() 可能根本没进，没有倍率）。
         */
        boolean measured;

        PendingHit(LivingEntity target, LivingEntity attacker,
                   float healthBefore, float intended, boolean measured) {
            this.target = target;
            this.attacker = attacker;
            this.healthBefore = healthBefore;
            this.intended = intended;
            this.measured = measured;
        }
    }

    private static final Map<UUID, PendingHit> PENDING_VERIFY = new ConcurrentHashMap<>();

    private static float calculateActualDamage(LivingEntity attacker, ItemStack weapon, Entity target) {
        float baseDamage = (float) attacker.getAttributeValue(Attributes.ATTACK_DAMAGE);

        int sharpnessLevel = weapon.getEnchantmentLevel(Enchantments.SHARPNESS);
        if (sharpnessLevel > 0) {
            baseDamage += sharpnessLevel * 0.5f + 0.5f;
        }

        if (target instanceof LivingEntity livingTarget) {
            int smiteLevel = weapon.getEnchantmentLevel(Enchantments.SMITE);
            if (smiteLevel > 0 && livingTarget.getMobType() == MobType.UNDEAD) {
                baseDamage += smiteLevel * 2.5f;
            }

            int baneLevel = weapon.getEnchantmentLevel(Enchantments.BANE_OF_ARTHROPODS);
            if (baneLevel > 0 && livingTarget.getMobType() == MobType.ARTHROPOD) {
                baseDamage += baneLevel * 2.5f;
            }
        }
        return baseDamage;
    }

    /**
     * 出手前的预登记：对付「{@code hurt()} 直接 return false，整条伤害事件链根本不触发」的目标。
     *
     * <p>有些目标的 {@code hurt()} 会直接返回 false（例如被自己的阶段/状态门禁拒绝）——
     * 这个 override 位于 {@code LivingEntity.hurt} 之前，连 {@code LivingAttackEvent}
     * （{@code ForgeHooks.onLivingAttack}）都不会被触发。所以预登记必须挂在比
     * {@code hurt()} 更外面的一层：
     * {@link AttackEntityEvent}，它由 {@code ForgeHooks.onPlayerAttackTarget} 在
     * {@code Player.attack()} 开头抛出，早于任何目标侧逻辑。
     *
     * <p>不预登记普通目标（避免把「被别的模组合法免疫掉的一击」误判成被夹），
     * 只登记「有独立血量存储、{@code hurt()} 可能整段拒绝」的目标——
     * 判据是行为结构（{@code CapabilityHealthStore.hasStore}），不是任何类名。
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onAttackEntity(AttackEntityEvent event) {
        if (PURSUIT_GUARD.get()) return;
        if (LimitBreakPursuit.isDelivering()) return;
        if (SoulSwordEventHandler.isInternalDamageFeedback()) return;
        Player attacker = event.getEntity();
        if (attacker == null || attacker.level().isClientSide) return;
        if (!(event.getTarget() instanceof LivingEntity target)) return;
        if (!com.enchantmentSkill.health.CapabilityHealthStore.hasStore(target)) return;

        LivingEntity directAttacker = attacker;
        ItemStack weapon = directAttacker.getMainHandItem();
        if (weapon.getEnchantmentLevel(CustomModEnchantments.SHATTERER.get()) <= 0) return;

        // 这里拿不到幸运一击/血债的实测倍率（它们按次消费，必须在事件层结算），
        // 因此只登记面板值；若这一击后来真的进了 LivingDamageEvent，
        // 会被那里的实测值整条覆盖（见 PendingHit#measured）。
        float intended = calculateActualDamage(directAttacker, weapon, target);
        if (!Float.isFinite(intended) || intended <= MIN_INTENDED) return;

        float healthBefore = target.getHealth();
        if (!Float.isFinite(healthBefore) || healthBefore <= 0.0F) return;

        PENDING_VERIFY.compute(target.getUUID(), (id, existing) -> {
            if (existing != null && existing.measured) return existing;
            if (existing != null && existing.healthBefore == healthBefore) {
                return existing;      // 同一击的重复登记
            }
            return new PendingHit(target, directAttacker, healthBefore, intended, false);
        });
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingDamage(LivingDamageEvent event) {
        if (PURSUIT_GUARD.get()) return;
        // 本模组自己发出的反馈/直写伤害不是新攻击，不能再次进入破限逻辑
        if (SoulSwordEventHandler.isInternalDamageFeedback()) return;
        // 补打自己那一击也不是新攻击：它已经算进原始那一刀的差额里了
        if (LimitBreakPursuit.isDelivering()) return;
        DamageSource source = event.getSource();
        LivingEntity target = event.getEntity();
        if (target == null) return;

        if (!(source.getDirectEntity() instanceof LivingEntity attacker)) return;
        ItemStack weapon = attacker.getMainHandItem();
        if (weapon.getEnchantmentLevel(CustomModEnchantments.SHATTERER.get()) <= 0) return;

        float intended = calculateActualDamage(attacker, weapon, target)
                * LuckyHitEventHandler.consumeMultiplier(target)
                * BloodDebtEventHandler.consumeMultiplier(target);
        if (!Float.isFinite(intended) || intended <= 0.0F) return;
        final float intendedAmount = intended;

        float healthBefore = target.getHealth();

        // 受击结果落地后由统一的追击逻辑核对差额。
        // 目标已死或没有可用攻击者时不挂起验证；玩家 / 本 mod 的未定义凋灵会由
        // LimitBreakPursuit 自己跳过，不在这里单独判。
        //
        // 判定只看「打之前多少血、打完剩多少血」，与目标把真血存在哪里无关：
        // 补打仍然是一次正常 hurt()，只是把被上限吃掉的那部分重新递进去。
        if (target.isAlive() && attacker != null) {
            PENDING_VERIFY.compute(target.getUUID(), (id, existing) -> {
                if (existing == null || !existing.measured) {
                    // 预登记（出手前测的）被事件层的实测值覆盖：后者含倍率，且血量基线相同
                    return new PendingHit(target, attacker, healthBefore, intendedAmount, true);
                }
                // 同一 tick 内多次命中：沿用第一次命中前的血量基线，累加「本应打出」的量
                existing.intended += intendedAmount;
                return existing;
            });
        }
    }

    /**
     * 泛化行为比对 / 追击（见 AttackAndDefend.md §1.3、§9.3 与 weapon.LimitBreakPursuit）。
     * 在命中后的下一个 server tick 开头执行：此时 health 写入已落地，回读 getHealth() 得到真实掉血。
     */
    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
        // 破限改血：把上一 tick 登记、还没落地的差额在这里写掉。
        // ServerTickEvent.START 早于所有实体 tick，所以目标这一 tick 一动手就是补完的血量。
        // 必须先于下面的 resolve 执行，否则刚登记的那一笔要等到再下一个 tick。
        LimitBreakPursuit.tick();
        if (PENDING_VERIFY.isEmpty()) return;

        List<PendingHit> hits = new ArrayList<>(PENDING_VERIFY.values());
        PENDING_VERIFY.clear();

        for (PendingHit hit : hits) {
            LivingEntity target = hit.target;
            if (target == null || target.isRemoved() || !target.isAlive()) continue;
            if (target.level().isClientSide) continue;
            if (!(hit.intended > MIN_INTENDED)) continue;

            float actual = Math.max(0.0F, hit.healthBefore - target.getHealth());
            if (actual + VERIFY_EPSILON >= hit.intended) continue;   // 已打满 → 没被夹

            LimitBreakPursuit.resolve(PURSUIT_GUARD, target, hit.attacker, hit.healthBefore, hit.intended, 0.0F,
                    (victim, chunk) -> SoulSwordEventHandler.applyLimitBreakDamage(
                            victim, hit.attacker, chunk));
        }
    }
}
