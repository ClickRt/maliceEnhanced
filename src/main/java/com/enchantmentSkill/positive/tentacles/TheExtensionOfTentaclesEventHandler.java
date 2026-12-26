package com.enchantmentSkill.positive.tentacles;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.event.ItemAttributeModifierEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.UUID;

/**
 * 触手的延伸：把触及范围加成挂到物品本身（而非每 tick 手动改玩家属性）。
 * 这样原版会自动在悬浮提示里渲染 "+X 实体触及范围 / 方块触及范围"，
 * 并在主手装备/卸下时自行增删修饰符，无需 tick 循环与登出清理。
 */
@Mod.EventBusSubscriber(bus = Mod.EventBusSubscriber.Bus.FORGE)
public class TheExtensionOfTentaclesEventHandler {
    // 注意：这两个 UUID 必须与任何武器（如灵魂剑 SoulSwordItem 的 a1b2c3d4-…）的修饰器 UUID 不同，
    // 否则 AttributeMap.addTransientAttributeModifiers 里按 UUID 的 removeModifier 会把武器自带的触及加成顶掉。
    private static final UUID ENTITY_REACH_UUID = UUID.fromString("d7e8f9a0-1b2c-3d4e-5f60-718293a4b5c6");
    private static final UUID BLOCK_REACH_UUID = UUID.fromString("e8f9a0b1-2c3d-4e5f-6071-8293a4b5c6d7");

    @SubscribeEvent
    public static void onItemAttributeModifiers(ItemAttributeModifierEvent event) {
        // 与附魔的 MAINHAND 槽位保持一致，仅主手生效
        if (event.getSlotType() != EquipmentSlot.MAINHAND) return;

        ItemStack stack = event.getItemStack();
        int level = stack.getEnchantmentLevel(TheExtensionOfTentaclesEnchantments.EXTENSION_OF_TENTACLES.get());
        if (level <= 0) return;

        // 每级 +0.5 格
        double bonus = level * 0.5;

        event.addModifier(ForgeMod.ENTITY_REACH.get(), new AttributeModifier(
                ENTITY_REACH_UUID, "tentacle_entity_reach", bonus,
                AttributeModifier.Operation.ADDITION));
        event.addModifier(ForgeMod.BLOCK_REACH.get(), new AttributeModifier(
                BLOCK_REACH_UUID, "tentacle_block_reach", bonus,
                AttributeModifier.Operation.ADDITION));
    }
}
