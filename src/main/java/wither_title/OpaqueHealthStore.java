package wither_title;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

import java.io.File;
import java.lang.invoke.MethodHandle;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * 泛化的「不透明血量条目」直写通道。
 *
 * <h2>要解决的一类目标</h2>
 * 有些 BOSS 的真血既不在 {@code SynchedEntityData}，也不是
 * {@code static Map<实体, Float>}，而是 {@code static Map<实体, Entry>}——
 * <b>Entry 是自定义对象（record / 小类）而不是数值</b>，且自带校验值（MAC / 签名 / 摘要）。
 * 写入后若校验不过，{@code getHealth()} 往往退回<b>满血</b>，而不是"扣得少一点"。
 *
 * <p>{@link StaticHealthStoreProbe} 只处理"值就是 Number"的表，遇到这类目标会
 * {@code owns()=true} 但 {@code write()=false}：上层以为"表归我管"于是放弃回落，
 * 这一击最终变成 <b>0 伤害</b>。本类补上这一类。
 *
 * <h2>全部靠可观测结构，不写死任何 mod 类名</h2>
 * <ol>
 *   <li><b>找表</b>：目标所属 jar 的所有 {@code static Map} 中，
 *       {@code map.get(target)} 非空且<b>不是 Number</b> 的那些；</li>
 *   <li><b>血量分量</b>：条目里名字像血量（含 HEALTH / HP、不含 MAX）、浮点、
 *       当前值等于 {@code getHealth()} 的那个；</li>
 *   <li><b>校验分量</b>：条目里名字像校验值（MAC / HASH / SIG / ...）的 long 分量；</li>
 *   <li><b>反解校验配方</b>：枚举 jar 内 {@code (long,long,long[])long} 与
 *       {@code (long,long,long...)} 形态的静态方法，配上三层密钥来源，
 *       把候选「密钥 × 词序 × 是否前置 UUID」都算一遍，
 *       <b>与条目里现成的校验值比对</b>——相等即命中。</li>
 * </ol>
 *
 * <p>第 4 步是<b>自校验</b>的：算错不可能相等，不存在"猜中一半"的中间态。
 * 反解不出来时 {@link #sealed} 为 true、{@link #apply} 恒返回 0，
 * 上层可安全回落 {@code hurt()}，<b>绝不会因为写了坏校验而给对面回满血</b>——
 * 每次写入都会回读验证，没生效就整体还原原条目。
 *
 * <h2>密钥的三层来源</h2>
 * <ol>
 *   <li>jar 内 {@code static Map}，值是"含 ≥2 个 long 字段"的对象；</li>
 *   <li>jar 内 {@code static MethodHandle} 字段，{@code (Target)->Key} 形态
 *       （密钥藏在隐藏类/反射仓库时走这条）；</li>
 *   <li>都没有 → 退化为无盐，试一次 {@code (0,0)}。</li>
 * </ol>
 */
public final class OpaqueHealthStore {

    private static final org.slf4j.Logger LOGGER =
            org.slf4j.LoggerFactory.getLogger("OpaqueHealthStore");

    /** 每个 jar 只扫一次。 */
    private static final Map<String, Scan> SCANS = new ConcurrentHashMap<>();

    /** 每个「条目类#表字段」破译一次；Boolean.FALSE 表示失败、不再重试。 */
    private static final Map<String, Object> PLANS = new ConcurrentHashMap<>();

    private static final int MAX_CLASSES = 20_000;
    private static final int MAX_CLASS_BYTES = 262_144;
    private static final int MAX_KEYS = 64;
    private static final int MAX_HASHES = 256;

    private enum Mode {
        /** 条目没有校验值，改完直接生效。 */
        PLAIN,
        /** 有校验值，已反解出配方。 */
        SIGNED,
        /** 有校验值，但密钥/算法拿不到——不能写。 */
        SEALED
    }

    private OpaqueHealthStore() {
    }

    // ==================== 对外入口 ====================

    /** 目标真血是不是存在"非数值条目"的静态表里。 */
    public static boolean matches(LivingEntity target) {
        return target != null && !target.level().isClientSide && !livingStores(target).isEmpty();
    }

    /**
     * 真血所在的那张表能定位，但校验值破不开：调用方应回落 {@code hurt()}。
     *
     * <p>只看"像血量条目"的表（能破译出血量分量的那些）。同一个实体可能同时出现在
     * 别的无关表里（例如某些排队/冷却表），那些表既不该让本类声称管得着，
     * 也不该反过来把本类判成"能写"。
     */
    public static boolean sealed(LivingEntity target) {
        if (!matches(target)) return false;
        boolean sawSealed = false;
        for (Live live : livingStores(target)) {
            Plan plan = planFor(live);
            if (plan == null) continue;              // 不是血量条目，无关
            if (plan.mode != Mode.SEALED) return false;   // 有一张能写 → 不算密封
            sawSealed = true;
        }
        return sawSealed;
    }

    /** 扣血；{@code amount} 可以远超目标自己的单次上限。 */
    public static float apply(LivingEntity target, float amount) {
        return apply(target, amount, false);
    }

    /**
     * @param releaseCooldown 同时把"时间戳/冷却"型分量复位成"从未发生"，
     *                        让目标自己的受击无敌帧不再挡后续的 {@code hurt()}
     */
    public static float apply(LivingEntity target, float amount, boolean releaseCooldown) {
        if (target == null || target.level().isClientSide) return 0.0F;
        if (!(amount > 0.0F) || !Float.isFinite(amount)) return 0.0F;
        for (Live live : livingStores(target)) {
            float moved = write(live, target, amount, releaseCooldown);
            if (moved > 0.0F) return moved;
        }
        return 0.0F;
    }

    /**
     * 收尾：把真血压到 1，再交给目标自己的 {@code hurt()} 打完最后一点。
     *
     * <p>很多 BOSS 的 {@code die()} 有内部授权位，只有它自己的 {@code hurt()}
     * 结算成功才置位；直接写 0 会得到"0 血但死不掉"。留 1 点让它自己走完，
     * 比反射调 {@code die()} 稳，掉落与死亡演出也都还在。
     *
     * @return 目标是否已进入死亡流程
     */
    public static boolean finish(LivingEntity target, DamageSource source) {
        if (target == null || target.level().isClientSide) return false;
        float health = target.getHealth();
        if (health <= 0.0F) return true;
        if (apply(target, health - 1.0F, true) <= 0.0F) return false;
        if (target.getHealth() > 1.5F) return false;
        try {
            target.invulnerableTime = 0;
            target.hurtTime = 0;
            target.hurt(source, Math.max(8.0F, target.getMaxHealth()));
        } catch (Throwable ignored) {
        }
        return target.isDeadOrDying();
    }

    // ==================== 找表 ====================

    private record Live(LivingEntity owner, Field field, Map<Object, Object> map, Object entry) {
        void put(Object value) {
            try {
                map.put(owner, value);
                if (map.get(owner) == value) return;
            } catch (Throwable ignored) {
            }
        }
    }

    private static List<Live> livingStores(LivingEntity target) {
        List<Live> out = new ArrayList<>();
        for (Field field : scan(target.getClass()).mapFields) {
            try {
                Object value = field.get(null);
                if (!(value instanceof Map<?, ?> map)) continue;
                Object entry = map.get(target);
                // 数值条目归 StaticHealthStoreProbe，本类不抢
                if (entry == null || entry instanceof Number) continue;
                out.add(new Live(target, field, castMap(map), entry));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<Object, Object> castMap(Map<?, ?> map) {
        return (Map<Object, Object>) map;
    }

    // ==================== 写入 ====================

    private static float write(Live live, LivingEntity target, float amount, boolean releaseCooldown) {
        Plan plan = planFor(live);
        if (plan == null || plan.mode == Mode.SEALED) return 0.0F;

        Object original = live.entry;
        try {
            List<Object> values = plan.read(original);
            if (values == null) return 0.0F;

            Object currentObj = values.get(plan.healthIndex);
            if (!(currentObj instanceof Number number)) return 0.0F;
            double current = number.doubleValue();
            if (!Double.isFinite(current) || current <= 0.0D) return 0.0F;

            double next = Math.max(0.0D, current - amount);
            if (!(next < current)) return 0.0F;

            double max = plan.readMax(values);
            if (Double.isFinite(max) && next > max) next = max;
            values.set(plan.healthIndex, plan.coerce(next));

            if (releaseCooldown) plan.releaseTimestamps(values);

            if (plan.mode == Mode.SIGNED) {
                long mac = plan.computeMac(target, values);
                if (mac == Long.MIN_VALUE) return 0.0F;   // 配方失效：宁可不写
                values.set(plan.macIndex, mac);
            }

            Object forged = plan.build(values, original);
            if (forged == null) return 0.0F;

            // 有些目标在表外还留一道"已见计数 > 条目计数即作废"的守卫。
            // 先原样写一次；没生效就把守卫推到我们的计数再试，最后才判失败。
            float moved = commit(live, forged, current);
            if (moved > 0.0F) {
                LOGGER.debug("[opaque-store] {} {} -> {} (requested -{})",
                        target.getClass().getSimpleName(), current, current - moved, amount);
                return moved;
            }
            if (plan.mode == Mode.SIGNED && plan.bumpSeen(values, target)) {
                Object retried = plan.build(values, original);
                if (retried != null) {
                    moved = commit(live, retried, current);
                    if (moved > 0.0F) return moved;
                }
            }

            // 没生效（校验没过 / 目标每 tick 复原）→ 还原，绝不留脏数据
            live.put(original);
            return 0.0F;
        } catch (Throwable t) {
            try {
                live.put(original);
            } catch (Throwable ignored) {
            }
            LOGGER.warn("[opaque-store] write failed for {}: {}",
                    target.getClass().getSimpleName(), t.toString());
            return 0.0F;
        }
    }

    /** 写入并回读验证；返回实际掉血量，0 表示没生效。 */
    private static float commit(Live live, Object forged, double before) {
        live.put(forged);
        float after = live.owner.getHealth();
        return after < before - 0.001F ? (float) (before - after) : 0.0F;
    }

    // ==================== 破译 ====================

    private static Plan planFor(Live live) {
        String key = live.entry.getClass().getName() + "#" + live.field.getName();
        Object cached = PLANS.get(key);
        if (cached != null) return cached == Boolean.FALSE ? null : (Plan) cached;

        Plan plan = resolve(live);
        PLANS.put(key, plan == null ? Boolean.FALSE : plan);
        if (plan == null) {
            // 多半是排队表/冷却表之类恰好也以该实体为键，不是血量条目，静默跳过
            LOGGER.debug("[opaque-store] not a health entry: {}", live.entry.getClass().getSimpleName());
        } else {
            LOGGER.info("[opaque-store] plan entry={} mode={} health={} max={} mac={} hash={} uuid={} reversed={}",
                    live.entry.getClass().getSimpleName(), plan.mode, plan.healthIndex,
                    plan.maxIndex, plan.macIndex,
                    plan.hash == null ? "-" : plan.hash.getName(),
                    plan.uuidPrefixed, plan.reversed);
        }
        return plan;
    }

    private static Plan resolve(Live live) {
        List<Slot> slots = slotsOf(live.entry.getClass());
        if (slots.isEmpty() || slots.size() > 24) return null;

        int healthIndex = -1;
        for (int i = 0; i < slots.size(); i++) {
            Slot slot = slots.get(i);
            if (!isFloating(slot.type)) continue;
            String name = normalize(slot.name);
            if (!(name.contains("HEALTH") || name.contains("HP"))) continue;
            if (name.contains("MAX")) continue;
            healthIndex = i;
            break;
        }
        if (healthIndex < 0) return null;

        int maxIndex = -1;
        for (int i = 0; i < slots.size(); i++) {
            Slot slot = slots.get(i);
            if (i == healthIndex || !isFloating(slot.type)) continue;
            if (normalize(slot.name).contains("MAX")) {
                maxIndex = i;
                break;
            }
        }

        int macIndex = -1;
        for (int i = 0; i < slots.size(); i++) {
            Slot slot = slots.get(i);
            if (!isLong(slot.type)) continue;
            if (looksLikeMac(slot.name)) {
                macIndex = i;
                break;
            }
        }

        Plan plan = new Plan(live.entry.getClass(), slots, healthIndex, maxIndex, macIndex);
        if (macIndex < 0) {
            plan.mode = Mode.PLAIN;
            return plan;
        }
        plan.mode = solveMac(plan, live) ? Mode.SIGNED : Mode.SEALED;
        return plan;
    }

    /**
     * 反解校验配方：候选（哈希方法 × 密钥 × 词序 × 是否前置 UUID）全算一遍，
     * 与条目里现成的校验值比对，相等即命中。
     */
    private static boolean solveMac(Plan plan, Live live) {
        Scan scan = scan(live.owner.getClass());
        if (scan.hashMethods.isEmpty()) return false;

        List<Object> values = plan.read(live.entry);
        if (values == null) return false;
        Object storedObj = values.get(plan.macIndex);
        if (!(storedObj instanceof Number number)) return false;
        long expected = number.longValue();
        UUID id = live.owner.getUUID();

        List<Object> holders = plan.keyHolders;
        List<long[]> keys = keyCandidates(scan, live, holders);
        keys.add(new long[]{0L, 0L});

        for (Method hash : scan.hashMethods) {
            for (long[] k : keys) {
                for (int reverse = 0; reverse < 2; reverse++) {
                    for (int uuid = 0; uuid < 2; uuid++) {
                        boolean reversed = reverse == 1;
                        boolean uuidPrefixed = uuid == 1;
                        long computed = rawHash(hash, k,
                                plan.words(values, id, uuidPrefixed, reversed));
                        if (computed != Long.MIN_VALUE && computed == expected) {
                            plan.hash = hash;
                            plan.key = k;
                            plan.reversed = reversed;
                            plan.uuidPrefixed = uuidPrefixed;
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static long rawHash(Method hash, long[] key, long[] words) {
        if (words == null) return Long.MIN_VALUE;
        try {
            Class<?>[] params = hash.getParameterTypes();
            Object result;
            if (params.length == 3 && params[2] == long[].class) {
                result = hash.invoke(null, key[0], key[1], words);
            } else if (params.length == 2 + words.length) {
                Object[] args = new Object[2 + words.length];
                args[0] = key[0];
                args[1] = key[1];
                for (int i = 0; i < words.length; i++) args[2 + i] = words[i];
                result = hash.invoke(null, args);
            } else {
                return Long.MIN_VALUE;
            }
            return result instanceof Long value ? value : Long.MIN_VALUE;
        } catch (Throwable ignored) {
            return Long.MIN_VALUE;
        }
    }

    // ==================== 密钥发现 ====================

    private static List<long[]> keyCandidates(Scan scan, Live live, List<Object> holders) {
        List<long[]> out = new ArrayList<>();

        // 第 1 层：static Map，值对象含 ≥2 个 long 字段
        for (Field field : scan.mapFields) {
            try {
                Object value = field.get(null);
                if (!(value instanceof Map<?, ?> map) || map.isEmpty()) continue;
                Object holder = lookupByType(map, live.owner.getClass());
                if (collectLongs(holder, out)) holders.add(holder);
            } catch (Throwable ignored) {
            }
        }

        // 第 2 层：static MethodHandle 字段（隐藏类 / 反射仓库里的密钥仓库）
        for (Field field : scan.handleFields) {
            try {
                Object value = field.get(null);
                if (!(value instanceof MethodHandle handle)) continue;
                Object holder = invokeQuietly(handle, live);
                if (collectLongs(holder, out)) holders.add(holder);
            } catch (Throwable ignored) {
            }
        }

        return out.size() > MAX_KEYS ? new ArrayList<>(out.subList(0, MAX_KEYS)) : out;
    }

    private static Object lookupByType(Map<?, ?> map, Class<?> type) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            Object key = entry.getKey();
            if (key != null && type.isInstance(key)) return entry.getValue();
        }
        return null;
    }

    private static Object invokeQuietly(MethodHandle handle, Live live) {
        try {
            Class<?>[] params = handle.type().parameterArray();
            if (params.length != 1) return null;
            Object arg = live.owner;
            if (!params[0].isInstance(arg)) return null;
            try {
                return handle.invokeWithArguments(arg);
            } catch (Throwable ignored) {
                return null;
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 把"含 long 字段"的密钥对象展开成所有有序 long 对。 */
    private static boolean collectLongs(Object holder, List<long[]> out) {
        if (holder == null || holder instanceof Number || holder instanceof CharSequence) return false;
        List<Long> longs = new ArrayList<>();
        for (Class<?> type = holder.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || !isLong(field.getType())) continue;
                try {
                    field.setAccessible(true);
                    longs.add(field.getLong(holder));
                } catch (Throwable ignored) {
                }
            }
        }
        if (longs.size() < 2 || longs.size() > 8) return false;
        for (long a : longs) {
            for (long b : longs) {
                out.add(new long[]{a, b});
            }
        }
        return true;
    }

    // ==================== 分量抽象 ====================

    private record Slot(String name, Class<?> type, Field field, Method accessor) {
        Object read(Object entry) {
            try {
                return accessor != null ? accessor.invoke(entry) : field.get(entry);
            } catch (Throwable ignored) {
                return null;
            }
        }

        boolean write(Object entry, Object value) {
            try {
                if (field != null) {
                    field.set(entry, value);
                    return true;
                }
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    private static List<Slot> slotsOf(Class<?> entryType) {
        List<Slot> slots = new ArrayList<>();
        try {
            if (entryType.isRecord()) {
                for (RecordComponent component : entryType.getRecordComponents()) {
                    Method accessor = component.getAccessor();
                    accessor.setAccessible(true);
                    slots.add(new Slot(component.getName(), component.getType(), null, accessor));
                }
                return slots;
            }
            for (Class<?> type = entryType; type != null && type != Object.class; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) continue;
                    field.setAccessible(true);
                    slots.add(new Slot(field.getName(), field.getType(), field, null));
                }
            }
        } catch (Throwable ignored) {
        }
        return slots;
    }

    /** 一次写入方案：怎么读、怎么改、怎么重算校验。 */
    private static final class Plan {
        final Class<?> entryType;
        final List<Slot> slots;
        final int healthIndex;
        final int maxIndex;
        final int macIndex;
        final Constructor<?> canonical;

        Mode mode = Mode.SEALED;
        Method hash;
        long[] key;
        boolean uuidPrefixed;
        boolean reversed;

        /** 条目里的"计数"分量下标；-1 表示没有。 */
        int counterIndex = -1;
        /** 密钥对象引用（用于同步表外的 lastSeen 守卫）。 */
        final List<Object> keyHolders = new ArrayList<>(2);

        Plan(Class<?> entryType, List<Slot> slots, int healthIndex, int maxIndex, int macIndex) {
            this.entryType = entryType;
            this.slots = slots;
            this.healthIndex = healthIndex;
            this.maxIndex = maxIndex;
            this.macIndex = macIndex;
            this.canonical = canonicalConstructor(entryType, slots);
            for (int i = 0; i < slots.size(); i++) {
                if (i == healthIndex || i == maxIndex || i == macIndex) continue;
                if (!slots.get(i).type().isPrimitive() && slots.get(i).type() != Long.class) continue;
                String name = normalize(slots.get(i).name());
                if (!(name.contains("COUNTER") || name.contains("SEQ")
                        || name.contains("VERSION") || name.contains("REV"))) continue;
                counterIndex = i;
                break;
            }
        }

        List<Object> read(Object entry) {
            List<Object> values = new ArrayList<>(slots.size());
            for (Slot slot : slots) values.add(slot.read(entry));
            return values;
        }

        double readMax(List<Object> values) {
            if (maxIndex < 0) return Double.NaN;
            Object value = values.get(maxIndex);
            return value instanceof Number number ? number.doubleValue() : Double.NaN;
        }

        Object coerce(double value) {
            Class<?> type = slots.get(healthIndex).type();
            return type == float.class || type == Float.class ? (Object) (float) value : (Object) value;
        }

        /** 把"时间戳/冷却"型整型分量复位成"从未发生"，让目标的受击无敌帧不再生效。 */
        void releaseTimestamps(List<Object> values) {
            for (int i = 0; i < slots.size(); i++) {
                if (i == healthIndex || i == macIndex || i == maxIndex) continue;
                Slot slot = slots.get(i);
                String name = normalize(slot.name);
                if (!(name.contains("TICK") || name.contains("TIME")
                        || name.contains("STAMP") || name.contains("COOLDOWN"))) continue;
                if (isLong(slot.type)) {
                    values.set(i, -1L);
                } else if (slot.type == int.class || slot.type == Integer.class) {
                    values.set(i, -1);
                }
            }
        }

        /** record 走规范构造器造新实例；非 record 复制一份再逐字段覆盖。 */
        Object build(List<Object> values, Object original) {
            if (canonical != null) {
                try {
                    return canonical.newInstance(values.toArray());
                } catch (Throwable ignored) {
                    return null;
                }
            }
            Object copy = shallowCopy(original);
            if (copy == null) return null;
            for (int i = 0; i < slots.size(); i++) {
                if (!slots.get(i).write(copy, values.get(i))) return null;
            }
            return copy;
        }

        /**
         * 把"守卫型计数"推到本条目当前的计数。
         *
         * <p>有些实现在表外单独存一个 {@code lastSeen}，条目里的计数比它小就整条作废
         * （{@code getHealth()} 退回满血）。它的值恰好是本条目里那个"计数"分量——
         * 所以不需要知道它叫什么，把密钥对象里除密钥外的 long 字段都推一遍即可。
         *
         * @return 是否真的动到了东西（没动到就不用重试了）
         */
        boolean bumpSeen(List<Object> values, LivingEntity target) {
            if (counterIndex < 0) return false;
            Object counterObj = values.get(counterIndex);
            if (!(counterObj instanceof Number number)) return false;
            long counter = number.longValue();
            boolean touched = false;
            for (Object holder : keyHolders) {
                for (Class<?> type = holder.getClass(); type != null && type != Object.class;
                     type = type.getSuperclass()) {
                    for (Field field : type.getDeclaredFields()) {
                        if (Modifier.isStatic(field.getModifiers()) || !isLong(field.getType())) continue;
                        try {
                            field.setAccessible(true);
                            if (field.getLong(holder) >= counter) continue;
                            field.setLong(holder, counter);
                            touched = true;
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
            return touched;
        }

        long computeMac(LivingEntity target, List<Object> values) {
            if (hash == null || key == null) return Long.MIN_VALUE;
            UUID id = target == null ? null : target.getUUID();
            return rawHash(hash, key, words(values, id, uuidPrefixed, reversed));
        }

        /** 词表：可选 UUID 两段 + 除校验分量外的全部分量，按声明顺序（或反序）。 */
        long[] words(List<Object> values, UUID id, boolean uuidPrefix, boolean reverse) {
            List<Long> list = new ArrayList<>(slots.size() + 2);
            if (uuidPrefix) {
                if (id == null) return null;
                list.add(id.getMostSignificantBits());
                list.add(id.getLeastSignificantBits());
            }
            List<Integer> order = new ArrayList<>(slots.size());
            for (int i = 0; i < slots.size(); i++) {
                if (i == macIndex) continue;
                order.add(i);
            }
            if (reverse) java.util.Collections.reverse(order);
            for (int i : order) {
                Long word = encode(values.get(i), slots.get(i).type());
                if (word == null) return null;
                list.add(word);
            }
            long[] out = new long[list.size()];
            for (int i = 0; i < out.length; i++) out[i] = list.get(i);
            return out;
        }
    }

    // ==================== 工具 ====================

    private static Constructor<?> canonicalConstructor(Class<?> type, List<Slot> slots) {
        if (!type.isRecord()) return null;
        Class<?>[] types = new Class<?>[slots.size()];
        for (int i = 0; i < types.length; i++) types[i] = slots.get(i).type();
        try {
            Constructor<?> ctor = type.getDeclaredConstructor(types);
            ctor.setAccessible(true);
            return ctor;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object shallowCopy(Object original) {
        try {
            Constructor<?> ctor = original.getClass().getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Long encode(Object value, Class<?> type) {
        if (value == null) return null;
        if (type == float.class || type == Float.class) {
            return value instanceof Number number ? (long) Float.floatToRawIntBits(number.floatValue()) : null;
        }
        if (type == double.class || type == Double.class) {
            return value instanceof Number number ? Double.doubleToRawLongBits(number.doubleValue()) : null;
        }
        return value instanceof Number number ? number.longValue() : null;
    }

    private static boolean isFloating(Class<?> type) {
        return type == float.class || type == double.class || type == Float.class || type == Double.class;
    }

    private static boolean isLong(Class<?> type) {
        return type == long.class || type == Long.class;
    }

    private static boolean looksLikeMac(String name) {
        String n = normalize(name);
        return n.contains("MAC") || n.contains("HASH") || n.contains("SIG")
                || n.contains("CHECK") || n.contains("DIGEST") || n.contains("CRC")
                || n.contains("TAG") || n.contains("SEAL") || n.contains("VERIFY");
    }

    private static String normalize(String name) {
        return name.replace("_", "").toUpperCase(Locale.ROOT);
    }

    // ==================== jar 扫描 ====================

    private record Scan(List<Field> mapFields, List<Field> handleFields, List<Method> hashMethods) {
        static final Scan EMPTY = new Scan(List.of(), List.of(), List.of());
    }

    private static Scan scan(Class<?> type) {
        String location = locationOf(type);
        if (location == null) return Scan.EMPTY;
        return SCANS.computeIfAbsent(location, l -> scanLocation(l, type.getClassLoader()));
    }

    private static Scan scanLocation(String location, ClassLoader loader) {
        List<Field> maps = new ArrayList<>();
        List<Field> handles = new ArrayList<>();
        List<Method> hashes = new ArrayList<>();
        try {
            List<String[]> names = new ArrayList<>();
            File file = new File(location);
            if (file.isDirectory()) {
                collect(file, file, names);
            } else if (location.toLowerCase(Locale.ROOT).endsWith(".jar")) {
                try (JarFile jar = new JarFile(file)) {
                    var entries = jar.entries();
                    while (entries.hasMoreElements() && names.size() < MAX_CLASSES) {
                        JarEntry entry = entries.nextElement();
                        String name = entry.getName();
                        if (!name.endsWith(".class") || name.startsWith("META-INF/")) continue;
                        try (var in = jar.getInputStream(entry)) {
                            byte[] bytes = in.readNBytes(MAX_CLASS_BYTES);
                            // 廉价常量池预筛：只有可能持有血量表 / 哈希方法的类才值得加载，
                            // 避免为了探针把整个 jar 的类都触发链接。
                            boolean healthish = mentions(bytes, "ealth") || mentions(bytes, "hp");
                            boolean hashish = mentions(bytes, "hash") || mentions(bytes, "rotateLeft");
                            if (healthish || hashish) {
                                names.add(new String[]{name, healthish ? "1" : "0", hashish ? "1" : "0"});
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }

            for (String[] tagged : names) {
                String className = tagged[0].replace('/', '.').replace('\\', '.');
                if (className.endsWith(".class")) className = className.substring(0, className.length() - 6);
                Class<?> candidate;
                try {
                    candidate = Class.forName(className, false, loader);
                } catch (Throwable ignored) {
                    continue;
                }

                if (tagged[1].equals("1")) {
                    for (Field field : candidate.getDeclaredFields()) {
                        if (!Modifier.isStatic(field.getModifiers())) continue;
                        boolean isMap = Map.class.isAssignableFrom(field.getType());
                        boolean isHandle = field.getType() == MethodHandle.class;
                        if (!isMap && !isHandle) continue;
                        try {
                            field.setAccessible(true);
                            (isMap ? maps : handles).add(field);
                        } catch (Throwable ignored) {
                        }
                    }
                }

                if (tagged[2].equals("1")) {
                    for (Method method : candidate.getDeclaredMethods()) {
                        if (!Modifier.isStatic(method.getModifiers())) continue;
                        if (method.getReturnType() != long.class) continue;
                        if (!isHashShape(method)) continue;
                        try {
                            method.setAccessible(true);
                            hashes.add(method);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[opaque-store] scan failed for {}: {}", location, t.toString());
        }
        if (hashes.size() > MAX_HASHES) hashes = new ArrayList<>(hashes.subList(0, MAX_HASHES));
        return new Scan(maps, handles, hashes);
    }

    /** {@code (JJ[J)J} 或 {@code (JJJJ...)J}：前两个是密钥，其余是待摘要的词。 */
    private static boolean isHashShape(Method method) {
        Class<?>[] params = method.getParameterTypes();
        if (params.length < 3) return false;
        if (params[0] != long.class || params[1] != long.class) return false;
        if (params.length == 3 && params[2] == long[].class) return true;
        for (int i = 2; i < params.length; i++) {
            if (params[i] != long.class) return false;
        }
        return true;
    }

    private static void collect(File root, File dir, List<String[]> names) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (names.size() >= MAX_CLASSES) return;
            if (child.isDirectory()) {
                collect(root, child, names);
            } else if (child.getName().endsWith(".class")) {
                names.add(new String[]{
                        root.toURI().relativize(child.toURI()).getPath(), "1", "1"});
            }
        }
    }

    private static boolean mentions(byte[] bytes, String lower) {
        int limit = bytes.length - lower.length();
        outer:
        for (int i = 0; i <= limit; i++) {
            for (int j = 0; j < lower.length(); j++) {
                if ((bytes[i + j] | 0x20) != lower.charAt(j)) continue outer;
            }
            return true;
        }
        return false;
    }

    private static String locationOf(Class<?> type) {
        try {
            var domain = type.getProtectionDomain();
            if (domain == null || domain.getCodeSource() == null) return null;
            return pathFromUrl(domain.getCodeSource().getLocation());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String pathFromUrl(URL url) {
        if (url == null) return null;
        try {
            String external = url.toExternalForm();
            int bang = external.indexOf('!');
            if (bang >= 0) external = external.substring(0, bang);
            int file = external.indexOf("file:");
            if (file >= 0) return new File(new URL(external.substring(file)).toURI()).getAbsolutePath();
            if ("file".equalsIgnoreCase(url.getProtocol())) return new File(url.toURI()).getAbsolutePath();
            String rest = external;
            int colon = rest.indexOf(':');
            if (colon >= 0) rest = rest.substring(colon + 1);
            if (rest.startsWith("/") && rest.length() > 2 && rest.charAt(2) == ':') rest = rest.substring(1);
            File candidate = new File(rest);
            if (candidate.exists()) return candidate.getAbsolutePath();
        } catch (Throwable ignored) {
        }
        return null;
    }
}