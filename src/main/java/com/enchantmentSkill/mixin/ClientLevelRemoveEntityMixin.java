package com.enchantmentSkill.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import wither_title.WitherTitleHelper;

/** 同 id 替换时旧实例应当随正常生成流程退出。普通的 removeEntity 调用不代表服务端指令。 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelRemoveEntityMixin {
    @Inject(method = "addEntity(ILnet/minecraft/world/entity/Entity;)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;removeEntity(ILnet/minecraft/world/entity/Entity$RemovalReason;)V"))
    private void malice$replace(int id, Entity replacement, CallbackInfo ci) {
        Entity old = ((ClientLevel) (Object) this).getEntity(id);
        if (old instanceof WitherBoss wither && old != replacement && WitherTitleHelper.isUndefinedWither(wither)) {
            WitherTitleHelper.markServerRemovedOnClient(wither);
        }
    }

    @Inject(method = "removeEntity(ILnet/minecraft/world/entity/Entity$RemovalReason;)V", at = @At("HEAD"), cancellable = true)
    private void malice$guardRemoval(int id, Entity.RemovalReason reason, CallbackInfo ci) {
        if (!reason.shouldDestroy()) return;
        Entity entity = ((ClientLevel) (Object) this).getEntity(id);
        if (!(entity instanceof WitherBoss wither) || !WitherTitleHelper.isUndefinedWither(wither)) return;
        if (!com.enchantmentSkill.compat.CompatConfig.genericGuardsEnabled()) {
            WitherTitleHelper.markServerRemovedOnClient(wither);
        } else if (!WitherTitleHelper.isServerRemovedOnClient(wither) && !WitherTitleHelper.isSelfRemovalAllowed()) {
            ci.cancel();
        }
    }
}
