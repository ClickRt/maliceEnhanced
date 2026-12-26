package com.enchantmentSkill.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import wither_title.WitherTitleHelper;

/**
 * 区块实体表注销回调拦截。
 *
 * remove()/setRemoved() 被拦之后，未定义凋灵还剩最后一条"直接消失"的路：
 * 第三方模组绕过这两个方法，反射直写 Entity.removalReason，再手动调
 * levelCallback.onRemove()，把实体从区块实体表里摘掉。
 * 摘掉之后实体不再 tick、不再同步、客户端也收不到移除包，结果就是
 * "BOSS 血条没了、AI 没了、没有掉落物，但碰撞箱还在"的幽灵实体。
 *
 * 这里把这条注销掐掉，并清空被直写的 removalReason，让实体继续正常存活。
 * 本 mod 自己的尾杀收尾走 SELF_REMOVAL 线程白名单，不受影响。
 */
@Mixin(targets = "net.minecraft.world.level.entity.PersistentEntitySectionManager$Callback")
public abstract class EntityRemovalCallbackGuardMixin {

    private static final Logger LOGGER = LoggerFactory.getLogger("UndefinedWitherGuard");

    @Shadow(remap = false)
    @Final
    private Entity realEntity;

    @Inject(method = "onRemove", at = @At("HEAD"), cancellable = true)
    private void witherTitle$guardOnRemove(Entity.RemovalReason reason, CallbackInfo ci) {
        if (!(realEntity instanceof WitherBoss wither)) return;
        if (!WitherTitleHelper.isUndefinedWither(wither)) return;
        if (WitherTitleHelper.isSelfRemovalAllowed()) return;
        if (WitherTitleHelper.isCommandSource()) return;   // /kill 等指令放行
        if (!reason.shouldDestroy()) return;
        ci.cancel();
        WitherTitleHelper.clearRemovalReason(wither);
        LOGGER.warn("[wither-guard] onRemove blocked: reason={} raw={} hidden={}",
                reason, WitherTitleHelper.rawHealth(wither), WitherTitleHelper.getHiddenHp(wither));
    }

    /**
     * 位移回调拦截：外部用反射直写坐标字段 + 调 onMove() 把实体踢到 1e9。
     * 在区块系统处理之前把坐标写回最近的安全位置，实体根本不会真的离开当前区块，
     * 也就不会触发"区块卸载 → 实体消失 → 复活"的连锁。
     */
    @Inject(method = "onMove", at = @At("HEAD"))
    private void witherTitle$guardOnMove(CallbackInfo ci) {
        if (!(realEntity instanceof WitherBoss wither)) return;
        if (!WitherTitleHelper.isUndefinedWither(wither)) return;
        if (WitherTitleHelper.isSelfRemovalAllowed()) return;

        net.minecraft.world.phys.Vec3 pos = wither.position();
        if (!Double.isFinite(pos.x) || !Double.isFinite(pos.y) || !Double.isFinite(pos.z)) return;

        boolean client = wither.level().isClientSide;
        boolean absurd = Math.abs(pos.x) > 1.0E6D || Math.abs(pos.z) > 1.0E6D;

        if (!client && Math.abs(pos.x) <= 3.0E7D && Math.abs(pos.z) <= 3.0E7D
                && Math.abs(pos.y) <= 10_000.0D) {
            var previous = WitherTitleHelper.getSafePos(wither);
            if (previous != null && previous.equals(pos)) return;
            if ((absurd || previous == null || pos.distanceToSqr(previous) > 64.0D * 64.0D)
                    && WitherTitleHelper.isTeleportAllowed()) {
                WitherTitleHelper.acceptTeleport(wither, pos);
                return;
            }
        }
        if (absurd) {
            // 服务端用持久化的安全坐标；客户端没有同步 NBT，用客户端本地记录的最后一个正常坐标
            net.minecraft.world.phys.Vec3 last = client
                    ? WitherTitleHelper.getClientLastPos(wither)
                    : WitherTitleHelper.getSafePos(wither);
            if (last != null) {
                wither.setPosRaw(last.x, last.y, last.z);
                LOGGER.warn("[wither-guard] onMove reverted {} -> {} (client={})", pos, last, client);
            }
            return;
        }

        if (client) {
            WitherTitleHelper.setClientLastPos(wither, pos);
            return;
        }

        net.minecraft.world.phys.Vec3 safe = WitherTitleHelper.getSafePos(wither);
        if (safe == null) return;
        if (pos.distanceToSqr(safe) <= 64.0D * 64.0D) return;
        wither.setPosRaw(safe.x, safe.y, safe.z);
        LOGGER.warn("[wither-guard] onMove reverted to {}", safe);
    }
}
