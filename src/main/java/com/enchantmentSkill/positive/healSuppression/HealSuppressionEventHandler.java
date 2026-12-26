package com.enchantmentSkill.positive.healSuppression;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import weapon.SoulHealSuppression;

/**
 * 治疗压制附魔事件处理器：
 * 近战或手持附魔武器发射弹射物命中实体时，施加独立于药水效果的治疗压制窗口
 * （走 LivingEntity.heal() Mixin，对免疫药水的 Boss 同样生效）。
 */
@Mod.EventBusSubscriber(modid = "malice_enhanced", bus = Mod.EventBusSubscriber.Bus.FORGE)
public class HealSuppressionEventHandler {

    @SubscribeEvent
    public static void onLivingHurt(LivingHurtEvent event) {
        if (event.isCanceled()) return;
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) return;

        LivingEntity attacker = null;
        ItemStack weapon = ItemStack.EMPTY;

        if (event.getSource().getDirectEntity() instanceof LivingEntity direct) {
            attacker = direct;
            weapon = attacker.getMainHandItem();
        } else if (event.getSource().getDirectEntity() instanceof Projectile projectile
                && projectile.getOwner() instanceof LivingEntity owner) {
            attacker = owner;
            weapon = attacker.getMainHandItem();
        }

        if (attacker == null || weapon.isEmpty() || attacker == target) return;

        int level = weapon.getEnchantmentLevel(HealSuppressionEnchantments.HEAL_SUPPRESSION.get());
        if (level <= 0) return;

        float factor = HealSuppressionEnchantment.getFactorForLevel(level);
        long durationTicks = HealSuppressionEnchantment.getDurationTicksForLevel(level);
        SoulHealSuppression.mark(target, factor, durationTicks);
    }
}
