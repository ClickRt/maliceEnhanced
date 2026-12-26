package com.enchantmentSkill.health;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Writes real health on targets whose authoritative store is not plain
 * {@code DATA_HEALTH}.
 *
 * <p>Many bosses expose {@code DATA_HEALTH} only as a mirror: a second store
 * holds the real value and rewrites the mirror every tick. Writing the mirror
 * then reads back as "took a little damage, then locked" because the real
 * store wins on the next tick. Others keep the value in a different accessor
 * entirely.
 *
 * <p>This class does not name any of them. It works from one observation:
 * a store is authoritative exactly when writing it changes what
 * {@link LivingEntity#getHealth()} reports. So it writes every plausible
 * store, checks the report after each write, keeps the one that moved, and
 * restores the ones that did not.
 *
 * <p>Order matters only for speed, not correctness: plain {@code DATA_HEALTH}
 * first (correct for ordinary mobs), then accessors the class declares, then
 * any floating-point data item that currently equals the reported health.
 *
 * <p>When no store can be moved the delta channel is tried last, since it acts
 * on the reported value rather than on a store.
 */
public final class ShadowHealthChannel {

    private static final float EPSILON = 0.001F;

    private ShadowHealthChannel() {
    }

    /**
     * True when the target's reported health disagrees with its raw
     * {@code DATA_HEALTH}, which means some other store is authoritative.
     *
     * <p>Ordinary mobs report exactly their raw value and return false, so
     * callers can keep their existing fast path for them.
     */
    public static boolean requiresShadowWrite(LivingEntity entity) {
        if (!isCandidate(entity)) return false;
        float raw = rawDataHealth(entity);
        float reported = entity.getHealth();
        if (!Float.isFinite(raw) || !Float.isFinite(reported)) return false;
        return Math.abs(raw - reported) > 0.01F;
    }

    /**
     * Applies {@code amount} of damage through whichever store actually drives
     * the target's health, and reports whether the target lost health.
     *
     * @return true only when {@link LivingEntity#getHealth()} verifiably dropped
     */
    public static boolean apply(LivingEntity target, float amount) {
        if (!isCandidate(target)) return false;
        if (!(amount > 0.0F) || !Float.isFinite(amount)) return false;
        float before = target.getHealth();
        if (!Float.isFinite(before) || before <= 0.0F) return false;

        // Restores any invulnerability the target may be holding so the write
        // is not rejected by a guard that sits in front of the store. The
        // clear is best-effort: a target that hides its frame simply ignores it.
        clearInvulnerability(target);

        for (Object item : candidateItems(target, before)) {
            Field value = valueField(item);
            if (value == null) continue;
            Object previous = read(value, item);
            if (!(previous instanceof Number number)) continue;
            double old = number.doubleValue();
            if (!Double.isFinite(old)) continue;

            double next = Math.max(0.0D, old - amount);
            if (!writeValue(value, item, next, previous)) continue;
            publish(target, item);

            if (target.getHealth() < before - EPSILON) return true;

            // This item did not drive the report: put it back so unrelated
            // data never carries a phantom change into a later hit.
            writeValue(value, item, old, previous);
            publish(target, item);
        }

        if (HealthDeltaBridge.applyDamageVerified(target, amount)) return true;

        clearInvulnerability(target);
        return false;
    }

    /**
     * Drives every store that actually feeds the target's health down to zero.
     *
     * <p>Used when a single hit is meant to be lethal: zeroing only the mirror
     * leaves the real store alive, so the target "survives at zero health" and
     * its next tick restores the mirror. Unlike {@link #apply} this keeps the
     * zero on every store it can move rather than restoring the ones that did
     * not move, because there is no later hit to fall back to.
     *
     * @return true when the reported health reached zero
     */
    public static boolean zero(LivingEntity target) {
        if (!isCandidate(target)) return false;
        float before = target.getHealth();
        if (!Float.isFinite(before)) return false;
        clearInvulnerability(target);

        float probe = Math.max(before, target.getMaxHealth());
        for (Object item : candidateItems(target, probe)) {
            if (item == null) continue;
            Field value = valueField(item);
            if (value == null) continue;
            Object previous = read(value, item);
            if (!(previous instanceof Number number)) continue;
            if (!Double.isFinite(number.doubleValue())) continue;
            writeValue(value, item, 0.0D, previous);
            publish(target, item);
        }
        if (target.getHealth() <= 0.0F) return true;

        // The stores above did not carry the value: fall back to the delta
        // channel, which folds the reported health down to zero directly.
        return HealthDeltaBridge.applyDamageVerified(target, before);
    }

    /** Raw {@code DATA_HEALTH}, i.e. the value before any shadow fold. */
    public static float rawDataHealth(LivingEntity entity) {
        try {
            Object item = dataItem(entity.getEntityData(), dataHealthAccessor());
            Field value = item == null ? null : valueField(item);
            Object raw = value == null ? null : read(value, item);
            return raw instanceof Number number ? number.floatValue() : Float.NaN;
        } catch (Throwable ignored) {
            return Float.NaN;
        }
    }

    // ===== candidate stores =====

    private static List<Object> candidateItems(LivingEntity target, float reported) {
        List<Object> items = new ArrayList<>();
        SynchedEntityData data = target.getEntityData();

        Object plain = dataItem(data, dataHealthAccessor());
        if (plain != null) items.add(plain);

        // Accessors the class declares, e.g. a mod-owned health accessor.
        for (Class<?> type = target.getClass(); type != null && type != LivingEntity.class;
             type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) continue;
                if (!EntityDataAccessor.class.isAssignableFrom(field.getType())) continue;
                String name = normalized(field.getName());
                if (!name.contains("HEALTH") || name.contains("MAX")) continue;
                Object item = declaredItem(data, field);
                if (item != null && !items.contains(item)) items.add(item);
            }
        }

        // Any floating-point data item currently equal to the reported health.
        // A store that drives getHealth() holds that value by definition.
        for (Object item : allItems(data)) {
            if (items.contains(item)) continue;
            Field value = valueField(item);
            Object raw = value == null ? null : read(value, item);
            if (raw instanceof Float f) {
                if (Math.abs(f - reported) < 0.01F) items.add(item);
            } else if (raw instanceof Double d) {
                if (Math.abs(d - reported) < 0.01D) items.add(item);
            }
        }
        return items;
    }

    private static Object declaredItem(SynchedEntityData data, Field field) {
        try {
            field.setAccessible(true);
            Object accessor = field.get(null);
            return accessor instanceof EntityDataAccessor<?> typed ? dataItem(data, typed) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<Object> allItems(SynchedEntityData data) {
        List<Object> items = new ArrayList<>();
        try {
            Field field = findField(SynchedEntityData.class, "itemsById", "f_135345_");
            if (field == null) return items;
            Object map = field.get(data);
            if (map == null) return items;
            Object values = map.getClass().getMethod("values").invoke(map);
            if (values instanceof Iterable<?> iterable) {
                for (Object item : iterable) {
                    if (item != null) items.add(item);
                }
            }
        } catch (Throwable ignored) {
        }
        return items;
    }

    private static EntityDataAccessor<?> dataHealthAccessor() {
        try {
            Field field = findField(LivingEntity.class, "DATA_HEALTH_ID", "f_20961_");
            if (field == null) return null;
            return (EntityDataAccessor<?>) field.get(null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object dataItem(SynchedEntityData data, EntityDataAccessor<?> accessor) {
        if (data == null || accessor == null) return null;
        try {
            Field field = findField(SynchedEntityData.class, "itemsById", "f_135345_");
            if (field == null) return null;
            Object map = field.get(data);
            if (map == null) return null;
            if (map instanceof java.util.Map<?, ?> typed) return typed.get(accessor.getId());
            return map.getClass().getMethod("get", int.class).invoke(map, accessor.getId());
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ===== value plumbing =====

    private static Field valueField(Object dataItem) {
        return dataItem == null ? null : findField(dataItem.getClass(), "value", "f_135391_");
    }

    private static Object read(Field field, Object item) {
        try {
            return field.get(item);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean writeValue(Field field, Object item, double value, Object previous) {
        try {
            field.setAccessible(true);
            if (previous instanceof Float) field.set(item, Float.valueOf((float) value));
            else if (previous instanceof Double) field.set(item, Double.valueOf(value));
            else return false;
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Marks the item dirty and fires the sync callback so clients see the drop. */
    private static void publish(LivingEntity target, Object item) {
        try {
            Field dirtyItem = findField(item.getClass(), "dirty", "f_135392_");
            if (dirtyItem != null) dirtyItem.setBoolean(item, true);
            Field dirty = findField(SynchedEntityData.class, "isDirty", "f_135348_");
            if (dirty != null) dirty.setBoolean(target.getEntityData(), true);
            Field accessorField = findField(item.getClass(), "accessor", "f_135389_");
            Object accessor = accessorField == null ? null : accessorField.get(item);
            if (accessor instanceof EntityDataAccessor<?> typed) {
                Method callback = findMethod(Entity.class,
                        new String[]{"onSyncedDataUpdated", "m_7350_"}, EntityDataAccessor.class);
                if (callback != null) {
                    callback.setAccessible(true);
                    callback.invoke(target, typed);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Best-effort release of the invulnerability timers that sit in front of a
     * health store. Matched by shape (int fields whose name denotes a hurt
     * gate), never by class, so it works for any mod's boss.
     */
    private static void clearInvulnerability(LivingEntity target) {
        try {
            target.invulnerableTime = 0;
            target.hurtTime = 0;
        } catch (Throwable ignored) {
        }
        for (Class<?> type = target.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            if (type.getName().startsWith("net.minecraft.")) break;
            for (Field field : type.getDeclaredFields()) {
                if (field.getType() != int.class || Modifier.isStatic(field.getModifiers())) continue;
                String name = normalized(field.getName());
                if (!name.equals("IFRAMES") && !name.contains("IFRAME")
                        && !name.contains("INVULNERABLETIME") && !name.equals("HURTTIME")) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    field.setInt(target, 0);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // ===== guards =====

    private static boolean isCandidate(LivingEntity entity) {
        if (entity == null) return false;
        if (entity.level() == null || entity.level().isClientSide) return false;
        if (entity instanceof Player) return false;
        return !com.enchantmentSkill.compat.HealthStorageTraits.customDataWriter(entity);
    }

    // ===== reflection helpers =====

    private static String normalized(String name) {
        return name.replace("_", "").toUpperCase(Locale.ROOT);
    }

    private static Field findField(Class<?> type, String... names) {
        for (Class<?> current = type; current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (String name : names) {
                try {
                    Field field = current.getDeclaredField(name);
                    field.setAccessible(true);
                    return field;
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    /** Looks the method up by either the Mojang or the SRG name. */
    private static Method findMethod(Class<?> type, String[] names, Class<?>... params) {
        for (Class<?> current = type; current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (String name : names) {
                try {
                    Method method = current.getDeclaredMethod(name, params);
                    method.setAccessible(true);
                    return method;
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }
}
