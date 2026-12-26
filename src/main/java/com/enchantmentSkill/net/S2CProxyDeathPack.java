package com.enchantmentSkill.net;

import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 通用「代理实体死亡」同步包。
 *
 * <p>一类 Boss 代理的 {@code getHealth()} 恒为非有限值，客户端永远无法自行进入
 * {@code isDeadOrDying()}，原版死亡动画（红闪 + 倒地旋转 90°）不会播放。
 * 服务端在消亡其控制器后标记代理死亡，并用本包把 {@code dead}/{@code deathTime}
 * 同步到客户端，让原版 {@code LivingEntityRenderer} 自然播放死亡演出。
 *
 * <p>只按 entityId 定位，不认任何 mod 类名。
 */
public class S2CProxyDeathPack {
    private final int entityId;
    private final int deathTime;

    public S2CProxyDeathPack(int entityId, int deathTime) {
        this.entityId = entityId;
        this.deathTime = deathTime;
    }

    public S2CProxyDeathPack(FriendlyByteBuf buf) {
        this.entityId = buf.readVarInt();
        this.deathTime = buf.readVarInt();
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeVarInt(entityId);
        buf.writeVarInt(deathTime);
    }

    public void run(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) return;
            Entity e = mc.level.getEntity(entityId);
            if (!(e instanceof LivingEntity living)) return;
            // 代理 getHealth() 恒 Infinity，isDeadOrDying() 恒假，原版不会推进 deathTime；
            // 直接同步服务端驱动的 deathTime，渲染器读它播放倒地旋转 90°。
            try {
                ((com.enchantmentSkill.mixin.LivingEntityAccessor) living).shatter$setDeathTime(deathTime);
            } catch (Throwable ignored) {
                living.deathTime = deathTime;
            }
        }));
        ctx.get().setPacketHandled(true);
    }
}
