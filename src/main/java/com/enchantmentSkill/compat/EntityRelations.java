package com.enchantmentSkill.compat;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.entity.PartEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** 仆从的主人和分段实体的主体是两种关系。不能把仇恨目标、坐骑或主人当作受击主体。 */
public final class EntityRelations {
    private EntityRelations() {}

    private record ParentLink(Method getter, Field field) {
        Entity read(Entity entity) {
            try {
                if (getter != null) return (Entity) getter.invoke(entity);
                return field == null ? null : (Entity) field.get(entity);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                return null;
            }
        }
    }

    private static final ClassValue<ParentLink> PARENT = new ClassValue<>() {
        @Override
        protected ParentLink computeValue(Class<?> type) {
            for (String name : new String[]{"resolveHead", "getParentEntity", "getMultipartParent"}) {
                Method getter = entityGetter(type, name);
                if (getter != null) return new ParentLink(getter, null);
            }
            for (Class<?> c = type; customClass(c); c = c.getSuperclass()) {
                for (String name : new String[]{"parentEntity", "multipartParent", "headEntity", "parent", "head"}) {
                    try {
                        Field field = c.getDeclaredField(name);
                        if (!Modifier.isStatic(field.getModifiers()) && Entity.class.isAssignableFrom(field.getType())
                                && field.trySetAccessible()) return new ParentLink(null, field);
                    } catch (NoSuchFieldException | RuntimeException | LinkageError ignored) {
                    }
                }
            }
            return new ParentLink(null, null);
        }
    };

    private static boolean customClass(Class<?> type) {
        return type != null && type != Entity.class && !type.getName().startsWith("net.minecraft.");
    }

    private static Method entityGetter(Class<?> type, String name) {
        for (Class<?> c = type; customClass(c); c = c.getSuperclass()) {
            try {
                Method method = c.getDeclaredMethod(name);
                if (!Modifier.isStatic(method.getModifiers()) && Entity.class.isAssignableFrom(method.getReturnType())
                        && method.trySetAccessible()) return method;
            } catch (NoSuchMethodException | RuntimeException | LinkageError ignored) {
            }
        }
        return null;
    }

    public static Entity hitTarget(Entity part) {
        if (part == null) return null;
        Entity current = part;
        for (int hop = 0; hop < 2; hop++) {
            Entity parent = current instanceof PartEntity<?> forgePart
                    ? forgePart.getParent() : PARENT.get(current.getClass()).read(current);
            if (parent == null || parent == current || parent == part || parent.isRemoved()
                    || parent.level() != part.level() || parent instanceof Player) break;
            if (parent instanceof LivingEntity) {
                if (current instanceof PartEntity<?> || parent.getClass().getPackageName()
                        .equals(current.getClass().getPackageName())) return parent;
                // 跨包回溯必须由主体公开的部件列表确认。
                Entity[] parts = parent.getParts();
                if (parts != null) for (Entity candidate : parts) if (candidate == current) return parent;
                break;
            }
            current = parent;
        }
        return part;
    }
}
