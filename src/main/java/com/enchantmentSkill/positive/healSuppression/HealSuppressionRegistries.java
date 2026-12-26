package com.enchantmentSkill.positive.healSuppression;

import net.minecraftforge.eventbus.api.IEventBus;

public class HealSuppressionRegistries {
    public static void init(IEventBus eventBus) {
        HealSuppressionEnchantments.ENCHANTMENTS.register(eventBus);
    }
}
