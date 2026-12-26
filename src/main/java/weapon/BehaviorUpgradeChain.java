package weapon;

import com.enchantmentSkill.health.HealthDeltaBridge;
import com.enchantmentSkill.nativeguard.NativeObjectProbe;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import wither_title.OpaqueHealthStore;
import wither_title.StaticHealthStoreProbe;
import wither_title.WitherTitleHelper;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 常规结算后的差额处理。首次零伤可能是无敌帧，同 tick 多次回调也只算一次。 */
public final class BehaviorUpgradeChain {
    public static final float CLAMP_RATIO = 0.5F;
    public static final float MIN_INTENDED = 2.0F;
    private record Miss(UUID attacker, long tick) {}
    private static final Map<UUID, Miss> MISSES = new HashMap<>();

    private BehaviorUpgradeChain() {}

    public static void forget(UUID id) {
        MISSES.remove(id);
    }

    public static boolean pursueIfClamped(LivingEntity target, LivingEntity attacker,
                                          float intended, float before) {
        if (target == null || attacker == null || target.level().isClientSide || !target.isAlive()
                || target instanceof Player || target instanceof WitherBoss boss && WitherTitleHelper.isUndefinedWither(boss)
                || !Float.isFinite(intended) || intended < MIN_INTENDED || !Float.isFinite(before)
                || before <= 0 || LimitBreakPursuit.isDelivering()) return false;
        float actual = before - target.getHealth();
        if (!Float.isFinite(actual)) return false;
        UUID id = target.getUUID();
        if (actual <= 0.0F) {
            long now = target.level().getGameTime();
            Miss last = MISSES.put(id, new Miss(attacker.getUUID(), now));
            if (last == null || !last.attacker.equals(attacker.getUUID())
                    || now <= last.tick || now - last.tick > 40L) return false;
        } else {
            forget(id);
            if (actual >= intended * CLAMP_RATIO || explainedByArmor(target, intended, actual)) return false;
        }
        float deficit = intended - Math.max(0.0F, actual);
        if (tryStores(target, deficit)) return true;
        // resolve 自行回读 before - current。已损失的血量不能再次作为额外伤害传入。
        return LimitBreakPursuit.resolve(SoulSwordEventHandler.limitBreakGuard(), target, attacker,
                before, intended, 0.0F, (victim, chunk) ->
                        SoulSwordEventHandler.applyLimitBreakDamage(victim, attacker, chunk));
    }

    /** 普通护甲已经足以解释掉血量时，不额外穿透。零伤由连续命中的判据处理。 */
    private static boolean explainedByArmor(LivingEntity target, float intended, float actual) {
        int armor = target.getArmorValue();
        if (armor <= 0 || !target.getAttributes().hasAttribute(Attributes.ARMOR_TOUGHNESS)) return false;
        float toughness = (float) target.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
        float expected = CombatRules.getDamageAfterAbsorb(intended, armor, toughness);
        return Float.isFinite(expected) && actual + 0.001F >= expected;
    }

    private static boolean tryStores(LivingEntity target, float deficit) {
        if (target instanceof Player || !target.isAlive() || !(deficit > 0) || !Float.isFinite(deficit)
                || target instanceof WitherBoss boss && WitherTitleHelper.isUndefinedWither(boss)) return false;
        float health = target.getHealth();
        if (!Float.isFinite(health) || health <= 0) return false;
        if (StaticHealthStoreProbe.write(target, Math.max(0.0F, health - deficit))) return true;
        if (OpaqueHealthStore.matches(target) && OpaqueHealthStore.apply(target, deficit) > 0.0F) return true;
        if (HealthDeltaBridge.applyDamageVerified(target, deficit)) return true;
        return NativeObjectProbe.probeAndWrite(target, deficit);
    }
}
