package com.enchantmentSkill.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import weapon.WeaponItems;

import java.util.ArrayList;
import java.util.List;

/**
 * 灵魂像素镐挖「硬度 -1」方块时的掉落兜底：
 * <ol>
 *   <li>原版 {@code destroyBlock} 对这些方块既不掉落也不判定可采集，我们在 HEAD 处先算一遍
 *       标准战利品表；能采集就直接用，掉落为空则退化成方块本体；</li>
 *   <li>TAIL 处等方块真的被破坏后，再把这份「强制掉落」补发出去。</li>
 * </ol>
 */
@Mixin(ServerPlayerGameMode.class)
public class SoulPixelUnbreakableDropMixin {

    @Shadow
    protected ServerLevel level;

    @Shadow
    protected ServerPlayer player;

    @Unique
    private List<ItemStack> malice$forcedDrops;

    @Shadow
    public boolean isCreative() {
        throw new RuntimeException("Mixin shadow not applied");
    }

    @Inject(method = "destroyBlock", at = @At("HEAD"))
    private void malice$captureUnbreakableDrops(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        this.malice$forcedDrops = null;
        if (this.isCreative()) return;

        ItemStack held = this.player.getMainHandItem();
        if (held.isEmpty() || !held.is(WeaponItems.SOUL_PIXEL_PICKAXE.get())) return;

        BlockState state = this.level.getBlockState(pos);
        if (state.getDestroySpeed(this.level, pos) > -1.0F) return;

        boolean canHarvest = state.canHarvestBlock(this.level, pos, this.player);
        BlockEntity blockEntity = state.hasBlockEntity() ? this.level.getBlockEntity(pos) : null;
        List<ItemStack> loot = Block.getDrops(state, this.level, pos, blockEntity, this.player, held);
        boolean lootEmpty = loot.isEmpty();
        if (canHarvest && !lootEmpty) return;

        List<ItemStack> forced = new ArrayList<>();
        if (canHarvest) {
            ItemStack self = new ItemStack(state.getBlock().asItem());
            if (!self.isEmpty()) forced.add(self);
        } else if (!lootEmpty) {
            forced.addAll(loot);
        } else {
            ItemStack self = new ItemStack(state.getBlock().asItem());
            if (!self.isEmpty()) forced.add(self);
        }
        if (!forced.isEmpty()) {
            this.malice$forcedDrops = forced;
        }
    }

    @Inject(method = "destroyBlock", at = @At("TAIL"))
    private void malice$spawnForcedDrops(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        List<ItemStack> forced = this.malice$forcedDrops;
        this.malice$forcedDrops = null;
        if (forced == null || !cir.getReturnValueZ()) return;
        for (ItemStack stack : forced) {
            if (stack.isEmpty()) continue;
            Block.popResource(this.level, pos, stack);
        }
    }
}
