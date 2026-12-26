package com.enchantmentSkill.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import weapon.armor.SoulArmorEvents;

/**
 * 灵魂护盾 · 写入闸门（第一道，HEAD + cancel）。
 *
 * <p><b>核心原则：伤害必须先落到护盾上，血量根本不该变化。</b>
 * 这是「优先落到护盾」，不是事后补偿。
 *
 * <p>为什么必须 HEAD + cancel（而不是 TAIL 补血）：
 * 血量一旦真的写成 0，原版死亡流程（{@code deathTime} 推进、
 * {@code LivingDeathEvent}）就已启动；事后再把血补回来只会留下
 * 「倒地发红抽搐却还能移动」的状态污染。所以必须在写入<b>之前</b>拦下。
 *
 * <p>为什么 cancel 不会招来凋灵的无限追击：
 * {@code WitherTitleHelper.getTargetDamageLimit} 现在会把护盾值作为该玩家的
 * 限伤上限（与「灵魂之心 20 点」同一处扩展点）。护盾够用时 cancel 掉这一击，
 * 凋灵回读 {@code actual} 会达到它自己认定的上限，不再追加追击。
 *
 * <p>护盾不足时只吸收能吸收的部分，其余<b>放行真实掉血</b>，
 * 这样「护盾破防 → 正常受伤」的过渡是干净的，不需要任何复活逻辑。
 */
@Mixin(value = SynchedEntityData.class, priority = 1100)
public abstract class SoulShieldHealthCapMixin {

    @Inject(
            method = "set(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;Z)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private <T> void soulShield$absorbBeforeWrite(EntityDataAccessor<T> accessor, T value,
                                                 boolean force, CallbackInfo ci) {
        // ── 热路径过滤：最便宜的判断放最前 ──
        if (SoulArmorEvents.isShieldRewriting()) return;
        if (!accessor.equals(LivingEntityAccessor.shatter$getDataHealthId())) return;
        if (!(value instanceof Float newValue)) return;

        Entity entity = ((SynchedEntityDataAccessor) this).shatter$getEntity();
        if (entity == null) return;
        if (entity.level() == null || entity.level().isClientSide) return;
        if (!(entity instanceof Player player)) return;
        if (!SoulArmorEvents.shieldGateActive(player)) return;

        SynchedEntityData self = (SynchedEntityData) (Object) this;
        EntityDataAccessor<Float> healthId = LivingEntityAccessor.shatter$getDataHealthId();
        float current = self.get(healthId);

        if (Float.isNaN(newValue) || newValue == Float.NEGATIVE_INFINITY) {
            if (current > 0.0F && SoulArmorEvents.absorbInvalidHealthWrite(player)) ci.cancel();
            return;
        }
        if (!(newValue < current)) return;

        boolean soul = SoulArmorEvents.isSoulWriteInProgress();
        float raw = current - newValue;
        if (!Float.isFinite(raw) || raw <= 0.0F) return;

        // 统一管道：抗性 + 改血适应 → 限伤 → 吃盾。
        // 不依赖 LivingHurtEvent —— OP 级改血攻击基本都不走它。
        float damage = Math.min(raw, SoulArmorEvents.capForWrite(soul));
        float remainAfterAll = SoulArmorEvents.absorbIncoming(player, raw, soul);
        float absorbed = damage - Math.min(damage, remainAfterAll);

        SoulArmorEvents.debugGate("Gate1", player, current, newValue,
                raw, damage, absorbed, damage - absorbed);
        if (raw > 1.0F) {
            SoulArmorEvents.logCaller("Gate1-big");
        }

        // 护盾全额吃下：取消写入，血量纹丝不动。
        if (absorbed >= damage) {
            ci.cancel();
            return;
        }

        // 护盾不够：只让「超出部分」真实落地，其余仍由护盾承担。
        float remaining = Math.min(damage, remainAfterAll);
        if (remaining <= 0.0F) {
            ci.cancel();
            return;
        }
        if (remaining < raw) {
            SoulArmorEvents.beginShieldRewrite();
            try {
                self.set(healthId, current - remaining, force);
                SoulArmorEvents.acceptBaseHealthWrite(player, self.get(healthId));
            } finally {
                SoulArmorEvents.endShieldRewrite();
            }
            ci.cancel();
            return;
        }
        SoulArmorEvents.acceptBaseHealthWrite(player, newValue);
    }
}