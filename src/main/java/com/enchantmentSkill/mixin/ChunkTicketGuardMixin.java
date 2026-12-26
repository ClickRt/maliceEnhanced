package com.enchantmentSkill.mixin;

import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.Ticket;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 区块票据总闸：世界边界（±3000 万格）以外的区块一律不下票据。
 *
 * <p>原版在 x=1e9 这种坐标做地形生成会直接崩服（Aquifer 数组越界：
 * Index -62914258 out of bounds for length 315）。只要有任何代码把实体扔到那里、
 * 或者给那里的区块下票据，服务器就会在异步生成时炸掉。
 *
 * <p>这里拦的是 DistanceManager 唯一的下票入口，因此不管票据来自
 * 我们自己的"保活区块"、Forge 的 setPosRaw 强制加载、还是别的模组的传送，
 * 都不会再触发超远坐标的世界生成。
 */
@Mixin(DistanceManager.class)
public abstract class ChunkTicketGuardMixin {

    @Inject(method = "addTicket(JLnet/minecraft/server/level/Ticket;)V",
            at = @At("HEAD"), cancellable = true)
    private void malice$blockExtremeTicket(long chunkPos, Ticket<?> ticket, CallbackInfo ci) {
        int x = ChunkPos.getX(chunkPos);
        int z = ChunkPos.getZ(chunkPos);
        if (Math.abs(x) > 1_875_000 || Math.abs(z) > 1_875_000) {
            ci.cancel();
        }
    }
}
