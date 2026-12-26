package com.enchantmentSkill.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import weapon.SoulPixelPickaxeItem;
import weapon.WeaponItems;

/**
 * 灵魂像素镐让「原本挖不动的方块」（硬度 -1）也能被挖：破坏进度直接钉成
 * {@link SoulPixelPickaxeItem#UNBREAKABLE_PROGRESS_PER_TICK}。
 */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class SoulPixelUnbreakableMineMixin {

    @Inject(method = "getDestroyProgress", at = @At("HEAD"), cancellable = true)
    private void malice$soulPixelMineUnbreakable(Player player, BlockGetter level, BlockPos pos,
                                                 CallbackInfoReturnable<Float> cir) {
        if (player == null) return;
        ItemStack held = player.getMainHandItem();
        if (held.isEmpty() || !held.is(WeaponItems.SOUL_PIXEL_PICKAXE.get())) return;

        BlockBehaviour.BlockStateBase self = (BlockBehaviour.BlockStateBase) (Object) this;
        if (self.getDestroySpeed(level, pos) > -1.0F) return;
        cir.setReturnValue(SoulPixelPickaxeItem.UNBREAKABLE_PROGRESS_PER_TICK);
    }
}
