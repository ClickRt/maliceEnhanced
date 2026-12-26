package com.enchantmentSkill.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import wither_title.WitherTitleHelper;

/** 服务端停止追踪和正式移除一律放行。网络线程上不读世界。 */
@Mixin(ClientPacketListener.class)
public abstract class ClientRemovalPacketMixin {
    @Inject(method = "handleRemoveEntities", at = @At("HEAD"))
    private void malice$acceptServerRemoval(ClientboundRemoveEntitiesPacket packet, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread() || client.level == null || client.getConnection() != (Object) this) return;
        for (int id : packet.getEntityIds()) {
            if (client.level.getEntity(id) instanceof WitherBoss wither) {
                WitherTitleHelper.markServerRemovedOnClient(wither);
            }
        }
    }
}
