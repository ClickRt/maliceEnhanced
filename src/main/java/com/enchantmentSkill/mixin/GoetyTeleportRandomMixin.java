package com.enchantmentSkill.mixin;

import net.minecraft.util.RandomSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.concurrent.ThreadLocalRandom;

/** 延迟传送的后台任务不能复用主线程随机源。 */
@Mixin(targets = "com.Polarice3.Goety.common.entities.boss.Apostle")
public abstract class GoetyTeleportRandomMixin {

    @Redirect(
            method = "lambda$teleportTowards$6",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/RandomSource;nextDouble()D"),
            require = 0
    )
    private static double soulSword$safeNextDouble(RandomSource random) {
        return ThreadLocalRandom.current().nextDouble();
    }

    @Redirect(
            method = "lambda$teleportTowards$6",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/RandomSource;nextInt(I)I"),
            require = 0
    )
    private static int soulSword$safeNextInt(RandomSource random, int bound) {
        return ThreadLocalRandom.current().nextInt(bound);
    }
}
