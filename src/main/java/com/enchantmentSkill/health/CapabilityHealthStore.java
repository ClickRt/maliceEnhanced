package com.enchantmentSkill.health;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 泛化的「capability 血量存储」探针 / 写入通道。
 *
 * <p>有些模组把实体的真血放进 Forge capability（并把 {@code getHealth()} 重写到那张
 * {@code CapabilityEntityData} 上），原版 {@code DATA_HEALTH} 只是不同步的镜像。
 * 本类不认任何模组类名，完全按结构工作：
 * <ol>
 *   <li>从实体（继承自 Forge {@code CapabilityProvider}）的 capability 分发器里取出所有 provider；</li>
 *   <li>按结构找 provider 里的 {@code CapabilityEntityData} 字段与它的数据管理器
 *       （带 {@code getValue}/{@code setValue} 的对象）；</li>
 *   <li>候选筛出「当前值等于 {@code getHealth()}」的那些，再<b>微扰验证</b>：
 *       写高/写低 0.5，看 {@code getHealth()} 是否跟着变；变了才算真血，随后还原。</li>
 * </ol>
 *
 * <p>「是不是真血」只看行为（写入 → 回读），不看名字。写入走数据管理器的
 * {@code setValue}（它负责置 dirty 与同步），不经过模组自己的 {@code setData}：
 * 那条路可能带调用栈校验，反射调用会被打回。
 */
public final class CapabilityHealthStore {

    private static final org.slf4j.Logger LOGGER =
            org.slf4j.LoggerFactory.getLogger("CapabilityHealthStore");

    /** 已确认的读写结构，按实体类缓存。 */
    private static final Map<Class<?>, Store> STORES = new ConcurrentHashMap<>();

    /** 每个类上「结构上像血量」的候选（不涉及写入），按类缓存。 */
    private static final Map<Class<?>, List<Store>> CANDIDATES = new ConcurrentHashMap<>();

    /** 探测失败后暂缓重试的截止 tick（按类）。 */
    private static final Map<Class<?>, Long> MISS_UNTIL = new ConcurrentHashMap<>();

    /** 探测失败后多少 tick 再试：同一类在不同形态/维度下读的存储可能不同。 */
    private static final long MISS_TTL_TICKS = 100L;

    /** 写入后回读的容忍误差。 */
    private static final float EPSILON = 0.05F;

    /** 微扰幅度：足以分辨「这个值驱动 getHealth」而不触发目标的阶段切换。 */
    private static final float PROBE_DELTA = 0.5F;

    /** 候选值与 getHealth() 的初筛容差。 */
    private static final float MATCH_TOLERANCE = 0.5F;

    /** 一个 provider 上的候选数据项及其读写方法。 */
    private static final class Store {
        final Class<?> providerClass;
        final Field managerField;
        final Method managerGetter;
        final Field dataField;
        final Method getValue;
        final Method setValue;
        final Method setValueForced;

        Store(Class<?> providerClass, Field managerField, Method managerGetter, Field dataField,
              Method getValue, Method setValue, Method setValueForced) {
            this.providerClass = providerClass;
            this.managerField = managerField;
            this.managerGetter = managerGetter;
            this.dataField = dataField;
            this.getValue = getValue;
            this.setValue = setValue;
            this.setValueForced = setValueForced;
        }
    }

    private CapabilityHealthStore() {
    }

    /**
     * 结构上是否存在「像血量」的 capability（不写入、不验证）。
     *
     * <p>用于「这一击要不要留个心眼」这类只需要倾向性判断的场合
     * （例如避免按报告值强杀、提前登记待验证命中）。真正的写入必须走 {@link #apply}。
     */
    public static boolean hasStore(LivingEntity target) {
        if (!eligible(target)) return false;
        float current = target.getHealth();
        if (!Float.isFinite(current)) return false;
        for (Store store : candidateStores(target)) {
            if (valueMatches(store, target, current)) return true;
        }
        return false;
    }

    /** 已确认「这张 capability 确实驱动 getHealth()」。 */
    public static boolean matches(LivingEntity target) {
        return eligible(target) && hasStore(target) && store(target) != null;
    }

    /** 扣血；返回是否确认 {@code getHealth()} 按量下降了。 */
    public static boolean apply(LivingEntity target, float amount) {
        if (!eligible(target)) return false;
        if (!(amount > 0.0F) || !Float.isFinite(amount)) return false;
        float before = target.getHealth();
        if (!Float.isFinite(before) || before <= 0.0F) return false;
        float next = Math.max(0.0F, before - amount);
        float max = target.getMaxHealth();
        if (Float.isFinite(max) && max > 0.0F) next = Math.min(next, max);
        if (!write(target, next)) return false;
        float after = target.getHealth();
        return !Float.isFinite(after) || after < before - 0.001F || (before > 0.0F && after <= 0.0F);
    }

    /**
     * 把真血写成 {@code health}。
     *
     * <p>第一次遇到某个实体类时会做一次微扰验证（写 → 回读 → 还原），确认这张存储确实驱动
     * {@code getHealth()}；之后直接用缓存的结构写入。写不进去一律还原并返回 false。
     */
    public static boolean write(LivingEntity target, float health) {
        if (!eligible(target)) return false;
        if (!Float.isFinite(health)) return false;

        Store store = store(target);
        if (store == null) return false;

        float clamped = Math.max(0.0F, health);
        float max = target.getMaxHealth();
        if (Float.isFinite(max) && max > 0.0F) clamped = Math.min(clamped, max);

        Object provider = providerOf(target, store);
        if (provider == null) return false;
        Object manager = managerOf(provider, store);
        if (manager == null) return false;

        try {
            Object data = store.dataField.get(provider);
            if (data == null) return false;
            Object previous = store.getValue.invoke(manager, data);
            if (numeric(previous) == null) return false;
            Object next = withValue(previous, clamped);
            if (next == null) return false;

            writeValue(store, manager, data, next);
            float after = target.getHealth();
            if (Float.isFinite(after) && Math.abs(after - clamped) <= EPSILON) return true;

            // 没有反映到 getHealth()：这张表不是权威血量存储，还原后交给其它通道。
            writeValue(store, manager, data, previous);
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ===== 探测 =====

    private static Store store(LivingEntity target) {
        Store cached = STORES.get(target.getClass());
        if (cached != null) return cached;

        long now = target.level() == null ? 0L : target.level().getGameTime();
        Long missUntil = MISS_UNTIL.get(target.getClass());
        if (missUntil != null && now < missUntil) return null;

        Store found = null;
        try {
            found = probe(target);
        } catch (Throwable ignored) {
        }
        if (found != null) {
            STORES.put(target.getClass(), found);
            MISS_UNTIL.remove(target.getClass());
        } else {
            MISS_UNTIL.put(target.getClass(), now + MISS_TTL_TICKS);
        }
        return found;
    }

    private static Store probe(LivingEntity target) {
        List<Store> candidates = candidateStores(target);
        if (candidates.isEmpty()) return null;
        float current = target.getHealth();
        if (!Float.isFinite(current)) return null;

        for (Store store : candidates) {
            if (valueMatches(store, target, current) && confirm(target, store, current)) return store;
        }
        return null;
    }

    /** 候选当前值是否等于 getHealth()：先按值初筛，避免动到无关的 capability 数据。 */
    private static boolean valueMatches(Store store, LivingEntity target, float current) {
        Object provider = providerOf(target, store);
        if (provider == null) return false;
        Object manager = managerOf(provider, store);
        if (manager == null) return false;
        try {
            Object data = store.dataField.get(provider);
            if (data == null) return false;
            Double value = numeric(store.getValue.invoke(manager, data));
            return value != null && Float.isFinite(value.floatValue())
                    && Math.abs(value - current) <= MATCH_TOLERANCE;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 行为确认：把候选写偏一点，看 getHealth() 是否跟着动；随后还原。 */
    private static boolean confirm(LivingEntity target, Store store, float current) {
        Object provider = providerOf(target, store);
        if (provider == null) return false;
        Object manager = managerOf(provider, store);
        if (manager == null) return false;
        try {
            Object data = store.dataField.get(provider);
            if (data == null) return false;
            Object original = store.getValue.invoke(manager, data);
            if (numeric(original) == null) return false;

            float max = target.getMaxHealth();
            float test = current >= max - PROBE_DELTA
                    ? Math.max(0.0F, current - PROBE_DELTA)
                    : current + PROBE_DELTA;
            if (Math.abs(test - current) < EPSILON) return false;

            Object probe = withValue(original, test);
            if (probe == null) return false;

            writeValue(store, manager, data, probe);
            float after = target.getHealth();
            writeValue(store, manager, data, original);
            return Float.isFinite(after) && Math.abs(after - test) <= EPSILON;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 收集所有「结构上像血量存储」的候选（不写任何数据），按类缓存。 */
    private static List<Store> candidateStores(LivingEntity target) {
        return CANDIDATES.computeIfAbsent(target.getClass(), key -> {
            List<Store> out = new ArrayList<>();
            Object[] providers = providers(target);
            if (providers == null) return out;
            for (Object provider : providers) {
                if (provider == null) continue;
                out.addAll(structureOf(provider));
            }
            return out;
        });
    }

    private static List<Store> structureOf(Object provider) {
        List<Store> out = new ArrayList<>();
        Class<?> type = provider.getClass();

        Method managerGetter = null;
        try {
            Method candidate = type.getMethod("getDataManager");
            if (candidate.getParameterCount() == 0) managerGetter = candidate;
        } catch (Throwable ignored) {
        }
        Class<?> managerType = managerGetter != null ? managerGetter.getReturnType() : null;

        Field managerField = null;
        if (managerGetter == null) {
            for (Class<?> c = type; c != null && c != Object.class && managerField == null; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers())) continue;
                    if (!looksLikeManager(field.getType())) continue;
                    try {
                        field.setAccessible(true);
                        managerField = field;
                        managerType = field.getType();
                        break;
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        if (managerType == null) return out;

        Method getValue = null;
        Method setValue = null;
        Method setValueForced = null;
        for (Method method : managerType.getMethods()) {
            Class<?>[] params = method.getParameterTypes();
            if (params.length == 0) continue;
            if (method.getName().equals("getValue") && params.length == 1) {
                if (getValue == null) getValue = method;
            } else if (method.getName().equals("setValue")) {
                if (params.length == 3) setValueForced = method;
                else if (params.length == 2 && setValue == null) setValue = method;
            }
        }
        if (getValue == null || (setValue == null && setValueForced == null)) return out;

        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                if (!looksLikeCapabilityData(field.getType())) continue;
                if (!getValue.getParameterTypes()[0].isAssignableFrom(field.getType())) continue;
                boolean normalAccepts = setValue != null
                        && setValue.getParameterTypes()[0].isAssignableFrom(field.getType());
                boolean forcedAccepts = setValueForced != null
                        && setValueForced.getParameterTypes()[0].isAssignableFrom(field.getType());
                if (!normalAccepts && !forcedAccepts) continue;
                try {
                    field.setAccessible(true);
                    out.add(new Store(type, managerField, managerGetter, field,
                            getValue, setValue, setValueForced));
                } catch (Throwable ignored) {
                }
            }
        }
        return out;
    }

    private static boolean looksLikeCapabilityData(Class<?> type) {
        try {
            Method getId = type.getMethod("getId");
            type.getMethod("setDirty", boolean.class);
            return getId.getParameterCount() == 0 && getId.getReturnType() == int.class;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean looksLikeManager(Class<?> type) {
        boolean get = false;
        boolean set = false;
        for (Method method : type.getMethods()) {
            if (method.getName().equals("getValue") && method.getParameterCount() == 1) get = true;
            if (method.getName().equals("setValue") && method.getParameterCount() >= 2) set = true;
        }
        return get && set;
    }

    // ===== 存取 =====

    private static Object[] providers(LivingEntity target) {
        try {
            Field capabilitiesField = findField(target.getClass(), "capabilities");
            if (capabilitiesField == null) return null;
            Object dispatcher = capabilitiesField.get(target);
            if (dispatcher == null) return null;
            Field capsField = findField(dispatcher.getClass(), "caps");
            if (capsField == null) return null;
            Object caps = capsField.get(dispatcher);
            return caps instanceof Object[] array ? array : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object providerOf(LivingEntity target, Store store) {
        Object[] providers = providers(target);
        if (providers == null) return null;
        for (Object provider : providers) {
            if (provider != null && provider.getClass() == store.providerClass) return provider;
        }
        return null;
    }

    private static Object managerOf(Object provider, Store store) {
        try {
            if (store.managerGetter != null) return store.managerGetter.invoke(provider);
            return store.managerField == null ? null : store.managerField.get(provider);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void writeValue(Store store, Object manager, Object data, Object value) throws Throwable {
        if (store.setValueForced != null) {
            store.setValueForced.invoke(manager, data, value, Boolean.TRUE);
        } else {
            store.setValue.invoke(manager, data, value);
        }
    }

    private static Double numeric(Object value) {
        if (value instanceof Number number) return number.doubleValue();
        if (value == null) return null;
        for (String name : new String[]{"getValue", "floatValue", "doubleValue"}) {
            try {
                Method getter = value.getClass().getMethod(name);
                if (getter.getParameterCount() != 0) continue;
                Object result = getter.invoke(value);
                if (result instanceof Number number) return number.doubleValue();
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /**
     * 造一个与 {@code original} 同类型、数值为 {@code value} 的对象。
     * 优先单参构造器；没有就找实例 {@code setValue} 就地改（部分实现把值存成字符串，只能这样）。
     */
    private static Object withValue(Object original, float value) {
        if (original instanceof Float) return Float.valueOf(value);
        if (original instanceof Double) return Double.valueOf(value);
        if (original == null) return null;

        Class<?> type = original.getClass();
        try {
            for (Constructor<?> constructor : type.getConstructors()) {
                if (constructor.getParameterCount() != 1) continue;
                Class<?> param = constructor.getParameterTypes()[0];
                if (param == float.class || param == Float.class) return constructor.newInstance(value);
                if (param == double.class || param == Double.class) return constructor.newInstance((double) value);
            }
        } catch (Throwable ignored) {
        }
        try {
            for (Method method : type.getMethods()) {
                if (!method.getName().equals("setValue") || method.getParameterCount() != 1) continue;
                Class<?> param = method.getParameterTypes()[0];
                if (param == float.class || param == Float.class) {
                    method.invoke(original, value);
                    return original;
                }
                if (param == double.class || param == Double.class) {
                    method.invoke(original, (double) value);
                    return original;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Field field = c.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /**
     * 只有重写过 getHealth 的实体才可能读 capability；玩家有自己的血量链，不碰。
     *
     * <p>方法名两种都要认：开发环境下是 {@code getHealth}，生产环境（SRG）是 {@code m_21223_}。
     */
    private static boolean eligible(LivingEntity target) {
        if (target == null) return false;
        if (target.level() == null || target.level().isClientSide) return false;
        if (target instanceof Player) return false;
        for (String name : new String[]{"getHealth", "m_21223_"}) {
            try {
                return target.getClass().getMethod(name).getDeclaringClass() != LivingEntity.class;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }
}
