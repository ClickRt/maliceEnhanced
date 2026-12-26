package com.enchantmentSkill.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import wither_title.WitherTitleHelper;

/**
 * 客户端可重入实体表的注销回调（TransientEntitySectionManager$Callback#onRemove）。
 *
 * <p>这是客户端实体真正"消失"的那一步：从 EntitySection / EntityLookup 里移除，
 * 并把 levelCallback 置 NULL，之后 getEntity(id) 与 entitiesForRendering() 都拿不到它。
 * 服务端同名回调由 {@link EntityRemovalCallbackGuardMixin} 守住，客户端这边以前是空的。
 *
 * <p>只拦破坏性移除（外部强制移除），区块卸载 / 维度切换 / 自家尾杀走别的 reason，不拦。
 * 原版移除包同样是 DISCARDED，由 {@link ClientRemovalPacketMixin} 打标放行。
 */
@Mixin(targets = "net.minecraft.world.level.entity.TransientEntitySectionManager$Callback")
public abstract class ClientSectionEvictGuardMixin {

    private static final Logger LOGGER = LoggerFactory.getLogger("UndefinedWitherGuard");

    @Shadow(remap = false)
    @Final
    private Entity realEntity;

    @Inject(method = "onRemove", at = @At("HEAD"), cancellable = true)
    private void malice$guardClientOnRemove(Entity.RemovalReason reason, CallbackInfo ci) {
        if (!reason.shouldDestroy()) return;
        if (reason != Entity.RemovalReason.DISCARDED
                && !com.enchantmentSkill.compat.CompatConfig.genericGuardsEnabled()) return;
        if (!(realEntity instanceof WitherBoss wither)) return;
        if (!WitherTitleHelper.isUndefinedWither(wither)) return;
        if (WitherTitleHelper.isSelfRemovalAllowed()) return;
        // 原版移除包（服务端已移除 / 离开追踪范围）：放行，否则留下残影
        if (WitherTitleHelper.isServerRemovedOnClient(wither)) return;

        ci.cancel();
        WitherTitleHelper.clearRemovalReason(wither);
        LOGGER.warn("[wither-guard] client onRemove blocked: reason={} id={} pos=({}, {}, {})",
                reason, wither.getId(), wither.getX(), wither.getY(), wither.getZ());
    }
}
