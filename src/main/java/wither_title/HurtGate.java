package wither_title;

import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 受击计时器与临时限伤。嵌套攻击先保存全部原值，再写入，避免字段和访问器相互覆盖。 */
public final class HurtGate {
    private record Accessor(Method setter, Method getter) {}
    private record Plan(List<Field> timers, List<Field> caps, List<Accessor> accessors) {}
    private static final ClassValue<Plan> PLANS = new ClassValue<>() {
        @Override
        protected Plan computeValue(Class<?> type) {
            Plan plan = new Plan(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
            for (Class<?> c = type; c != null && !c.getName().startsWith("net.minecraft."); c = c.getSuperclass()) {
                try {
                    for (Field field : c.getDeclaredFields()) {
                        int mods = field.getModifiers();
                        if (Modifier.isStatic(mods) || Modifier.isFinal(mods) || field.isSynthetic()) continue;
                        String name = normalize(field.getName());
                        if (excluded(name)) continue;
                        if (field.getType() == int.class && (name.contains("invul") || name.contains("iframe")
                                || name.equals("hurttime") || name.endsWith("hitcooldown") || name.endsWith("hurtcooldown"))) {
                            if (field.trySetAccessible()) plan.timers.add(field);
                        } else if ((field.getType() == float.class || field.getType() == double.class)
                                && (name.endsWith("maxdamagetaken") || name.endsWith("damagecap")
                                || name.endsWith("damagelimit") || name.endsWith("hurtlimit")
                                || name.endsWith("maxdamagepertick")) && field.trySetAccessible()) {
                            plan.caps.add(field);
                        }
                    }
                    for (Method setter : c.getDeclaredMethods()) {
                        if (Modifier.isStatic(setter.getModifiers()) || setter.isSynthetic()
                                || setter.getParameterCount() != 1 || setter.getParameterTypes()[0] != int.class) continue;
                        String name = setter.getName();
                        int start = name.lastIndexOf('$') + 1;
                        String action = normalize(name.substring(start));
                        if (excluded(normalize(name)) || !(action.equals("sethitcooldown")
                                || action.equals("sethurtcooldown") || action.equals("setinvulnerabletime"))) continue;
                        if (!setter.trySetAccessible()) continue;
                        String getter = name.substring(0, start) + "get" + name.substring(start + 3);
                        plan.accessors.add(new Accessor(setter, findGetter(type, getter)));
                    }
                } catch (RuntimeException | LinkageError ignored) {
                    // 可选依赖不完整时跳过该层。
                }
            }
            return plan;
        }
    };

    private static String normalize(String name) {
        return name.replace("_", "").toLowerCase(Locale.ROOT);
    }

    private static boolean excluded(String name) {
        return name.contains("skill") || name.contains("charge") || name.contains("attack")
                || name.contains("cast") || name.contains("phase") || name.contains("cooldownmax");
    }

    private static Method findGetter(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                Method getter = c.getDeclaredMethod(name);
                if (!Modifier.isStatic(getter.getModifiers()) && getter.getReturnType() == int.class
                        && getter.trySetAccessible()) return getter;
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
    }

    private final List<Runnable> undo = new ArrayList<>();

    public HurtGate(LivingEntity target) {
        int invul = target.invulnerableTime, hurt = target.hurtTime, duration = target.hurtDuration;
        float last = target.lastHurt;
        undo.add(() -> {
            target.invulnerableTime = invul;
            target.hurtTime = hurt;
            target.hurtDuration = duration;
            target.lastHurt = last;
        });
        target.lastHurt = 0;
        release(target, undo);
    }

    static void release(LivingEntity target, List<Runnable> undo) {
        if (target == null) return;
        target.invulnerableTime = 0;
        target.hurtTime = 0;
        Plan plan = PLANS.get(target.getClass());
        for (Accessor a : plan.accessors) {
            try {
                if (undo != null && a.getter == null) continue;
                Integer old = a.getter == null ? null : (Integer) a.getter.invoke(target);
                if (undo != null) undo.add(() -> restoreSetter(target, a, old));
                if (old != null && old == 0) continue;
                try {
                    a.setter.invoke(target, 0);
                    if (old != null && (int) a.getter.invoke(target) != 0) restoreSetter(target, a, old);
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    if (old != null) restoreSetter(target, a, old);
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
            }
        }
        for (Field field : plan.timers) writeField(target, field, 0, undo);
        if (undo != null) {
            for (Field field : plan.caps) {
                if (field.getType() == float.class) writeField(target, field, Float.MAX_VALUE, undo);
                else writeField(target, field, Double.MAX_VALUE, undo);
            }
        }
    }

    private static void writeField(LivingEntity target, Field field, Object value, List<Runnable> undo) {
        try {
            Object old = field.get(target);
            if (undo != null) undo.add(() -> {
                try { field.set(target, old); } catch (IllegalAccessException | RuntimeException ignored) {}
            });
            field.set(target, value);
            if (!value.equals(field.get(target))) field.set(target, old);
        } catch (IllegalAccessException | RuntimeException ignored) {
        }
    }

    private static void restoreSetter(LivingEntity entity, Accessor a, int value) {
        try { a.setter.invoke(entity, value); } catch (ReflectiveOperationException | RuntimeException ignored) {}
    }

    public void restore() {
        for (int i = undo.size() - 1; i >= 0; i--) undo.get(i).run();
        undo.clear();
    }
}
