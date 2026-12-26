package com.enchantmentSkill.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(SynchedEntityData.class)
public interface SynchedEntityDataAccessor {

    @Accessor("entity")
    Entity shatter$getEntity();

    @Invoker("getItem")
    <T> SynchedEntityData.DataItem<T> shatter$getItem(EntityDataAccessor<T> accessor);
}
