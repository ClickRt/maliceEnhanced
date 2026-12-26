package com.enchantmentSkill.positive.healSuppression;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentCategory;

/**
 * 治疗压制（Heal Suppression）：
 * 正向武器/远程附魔，最高 III 级。攻击命中实体后压制其治疗效果：
 * I 级：治疗 -30%，持续 3 秒
 * II 级：治疗 -50%，持续 4 秒
 * III 级：治疗 -70%，持续 5 秒
 */
public class HealSuppressionEnchantment extends Enchantment {

    private static final TextColor NAME_COLOR = TextColor.fromRgb(0xD94E6F);

    public HealSuppressionEnchantment() {
        super(Rarity.RARE, EnchantmentCategory.WEAPON, new EquipmentSlot[]{EquipmentSlot.MAINHAND});
    }

    @Override
    public int getMaxLevel() {
        return 3;
    }

    @Override
    public int getMinCost(int level) {
        return 10 + (level - 1) * 12;
    }

    @Override
    public int getMaxCost(int level) {
        return getMinCost(level) + 40;
    }

    @Override
    public boolean canEnchant(ItemStack stack) {
        return super.canEnchant(stack)
                || stack.getItem() instanceof BowItem
                || stack.getItem() instanceof CrossbowItem;
    }

    @Override
    public Component getFullname(int level) {
        MutableComponent name = Component.translatable(this.getDescriptionId())
                .withStyle(Style.EMPTY.withColor(NAME_COLOR));
        if (level != 1 || this.getMaxLevel() != 1) {
            name.append(" ").append(Component.translatable("enchantment.level." + level));
        }
        return name;
    }

    public static float getFactorForLevel(int level) {
        return Math.max(0.1F, 1.0F - (0.1F + 0.2F * level));
    }

    public static long getDurationTicksForLevel(int level) {
        return 40L + 20L * level;
    }
}
