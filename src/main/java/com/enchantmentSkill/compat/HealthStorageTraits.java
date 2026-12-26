package com.enchantmentSkill.compat;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Modifier;

/** 识别覆盖了同步数据写入的存储，以便改用可回读验证的通道。 */
public final class HealthStorageTraits {
    private HealthStorageTraits() {}

    private static final ClassValue<Boolean> CUSTOM_SET = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            for (Class<?> c = type; c != null && c != SynchedEntityData.class; c = c.getSuperclass()) {
                for (String name : new String[]{"set", "m_276349_", "m_135381_"}) {
                    for (Class<?>[] params : new Class<?>[][]{
                            {EntityDataAccessor.class, Object.class, boolean.class},
                            {EntityDataAccessor.class, Object.class}}) {
                        try {
                            var method = c.getDeclaredMethod(name, params);
                            if (!Modifier.isStatic(method.getModifiers()) && method.getReturnType() == void.class) {
                                return true;
                            }
                        } catch (NoSuchMethodException | SecurityException | LinkageError ignored) {
                        }
                    }
                }
            }
            return false;
        }
    };

    public static boolean customDataWriter(LivingEntity target) {
        return target != null && target.getEntityData() != null && CUSTOM_SET.get(target.getEntityData().getClass());
    }
}
