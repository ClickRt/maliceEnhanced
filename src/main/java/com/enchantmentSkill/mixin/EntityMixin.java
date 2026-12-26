package com.enchantmentSkill.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.projectile.WitherSkull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import wither_title.WitherTitleEventHandler;
import wither_title.WitherTitleHelper;

/**
 * Entity.remove 拦截：无条件阻止未定义凋灵被 remove（含尾杀阶段二次攻击清除）
 * 尾杀结束的真正移除走 setRemoved()，不经过这里
 */
@Mixin(Entity.class)
public abstract class EntityMixin {

    @Inject(method = "remove", at = @At("HEAD"), cancellable = true)
    private void witherTitle$remove(Entity.RemovalReason reason, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (reason == Entity.RemovalReason.DISCARDED && self instanceof WitherSkull skull) {
            WitherTitleEventHandler.onWitherSkullDiscarded(skull);
        }
        if (!(self instanceof WitherBoss wither)) return;
        if (!WitherTitleHelper.isUndefinedWither(wither)) return;
        if (WitherTitleHelper.isSelfRemovalAllowed() || !reason.shouldDestroy()) return;
        if (self.level().isClientSide && WitherTitleHelper.isServerRemovedOnClient(self)) return;
        if (WitherTitleHelper.isCommandSource()) return;
        ci.cancel();
    }

    /**
     * 传送兜底：Forge 的 setPosRaw 末尾会 level.getChunk(新坐标)，把实体扔到 1e9 就会
     * 强制生成那个区块 —— 1e9 处的 worldgen 会直接崩服（Aquifer 数组越界）。
     * 这里在源头拒绝这种超界坐标。
     */
    @Inject(method = "setPosRaw", at = @At("HEAD"), cancellable = true)
    private void witherTitle$blockAbsurdPos(double x, double y, double z, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (self.level().isClientSide) return;
        if (!(self instanceof WitherBoss wither)) return;
        if (!WitherTitleHelper.isUndefinedWither(wither)) return;
        if (WitherTitleHelper.isSelfRemovalAllowed()) return;

        // 禁止写入非法坐标，但允许从损坏的位置恢复到合法位置。
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || Math.abs(x) > 3.0E7D || Math.abs(z) > 3.0E7D || Math.abs(y) > 10_000.0D) {
            ci.cancel();
            return;
        }
        if (!self.isAddedToWorld() || !Double.isFinite(self.getX()) || !Double.isFinite(self.getY())
                || !Double.isFinite(self.getZ())) return;

        // 小位移（走路/击退/俯冲）直接放行，只有"瞬移"才需要判断来源
        double dx = x - self.getX();
        double dy = y - self.getY();
        double dz = z - self.getZ();
        if (dx * dx + dy * dy + dz * dz <= 64.0D * 64.0D) return;

        // 大跨度传送：玩家 / 命令方块 / 本 mod 放行，其它模组一律拦下
        if (WitherTitleHelper.isTeleportAllowed()) return;
        ci.cancel();
    }

    /**
     * 客户端 isRemoved 兜底：外部模组用自定义包把凋灵标记成 DISCARDED（服务端照样活着），
     * 客户端这边立刻还原，否则 BOSS 会在客户端凭空消失。
     * 服务端已确认移除的实体，正常消失不受影响。
     */
    @Inject(method = "isRemoved", at = @At("HEAD"), cancellable = true)
    private void witherTitle$isRemoved(CallbackInfoReturnable<Boolean> cir) {
        Entity self = (Entity) (Object) this;
        if (!self.level().isClientSide) return;
        if (!(self instanceof WitherBoss wither)) return;
        Entity.RemovalReason reason = self.getRemovalReason();
        if (reason == null || !reason.shouldDestroy() || WitherTitleHelper.isSelfRemovalAllowed()) return;
        if (reason != Entity.RemovalReason.DISCARDED
                && !com.enchantmentSkill.compat.CompatConfig.genericGuardsEnabled()) return;
        if (!WitherTitleHelper.isUndefinedWither(wither)) return;
        // 服务端原版移除包点名删除的：如实报告已移除
        if (WitherTitleHelper.isServerRemovedOnClient(self)) return;
        WitherTitleHelper.clearRemovalReason(self);
        cir.setReturnValue(false);
    }

    /**
     * setRemoved 拦截：remove() 被取消后，这是第二个"直接消失"的入口——
     * 第三方模组常绕过 remove() 直接调 setRemoved(KILLED/DISCARDED) 清 BOSS。
     * 只放行区块卸载/维度切换这类生命周期原因，以及本 mod 尾杀收尾的线程白名单。
     */
    @Inject(method = "setRemoved", at = @At("HEAD"), cancellable = true)
    private void witherTitle$setRemoved(Entity.RemovalReason reason, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (!(self instanceof WitherBoss wither)) return;
        if (!WitherTitleHelper.isUndefinedWither(wither)) return;
        if (WitherTitleHelper.isSelfRemovalAllowed()) return;
        if (WitherTitleHelper.isCommandSource()) return;   // /kill 等指令放行
        // 客户端：服务端已移除（原版 ClientboundRemoveEntitiesPacket），必须跟着删
        if (self.level().isClientSide && WitherTitleHelper.isServerRemovedOnClient(self)) return;
        if (reason == Entity.RemovalReason.UNLOADED_TO_CHUNK
                || reason == Entity.RemovalReason.UNLOADED_WITH_PLAYER
                || reason == Entity.RemovalReason.CHANGED_DIMENSION) return;
        ci.cancel();
    }
}
