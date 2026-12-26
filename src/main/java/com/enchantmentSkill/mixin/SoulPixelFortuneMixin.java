package com.enchantmentSkill.mixin;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import weapon.SoulPixelPickaxeItem;
import weapon.WeaponItems;

/**
 * 灵魂像素镐在「时运模式」（未附精准采集）下，时运等级恒为 X。
 */
@Mixin(EnchantmentHelper.class)
public class SoulPixelFortuneMixin {

    @Inject(method = "getItemEnchantmentLevel", at = @At("HEAD"), cancellable = true)
    private static void malice$soulPixelFortuneX(Enchantment enchantment, ItemStack stack,
                                                 CallbackInfoReturnable<Integer> cir) {
        if (stack.isEmpty() || !stack.is(WeaponItems.SOUL_PIXEL_PICKAXE.get())) return;
        if (SoulPixelPickaxeItem.isSilkMode(stack)) return;
        if (enchantment == Enchantments.BLOCK_FORTUNE) {
            cir.setReturnValue(10);
        }
    }
}
