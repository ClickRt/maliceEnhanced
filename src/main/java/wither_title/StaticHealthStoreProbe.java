package wither_title;

import java.io.File;
import java.lang.ref.Reference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import net.minecraft.world.entity.LivingEntity;

/**
 * 静态血量表探针（通用，不认识任何模组类名）。
 *
 * <p>有些 BOSS 的真血根本不在 SynchedEntityData 里，而是存在模组自己的
 * {@code static Map<实体, Float>}。这类实体的
 * {@code getHealth()} 读的是那张表，DATA_HEALTH 只是它每 tick 覆盖回去的镜像，
 * 所以"直接写 DATA_HEALTH"永远打不动。
 *
 * <p>做法：把目标实体所在 jar 里"声明了静态 Map 字段、字段名像血量"的类找出来（只初始化
 * 这些类，不会全量加载），挑出 <b>当前以该实体为键、值等于它 getHealth()</b> 的表全部写入。
 * 写的时候优先 {@code Map.put}，被 {@code ProtectedWeakHashMap} 这类访问校验拦下时改走
 * HashMap/WeakHashMap 内部 Entry 的 value 字段（不经过 put 的栈校验，因此也不会进目标的 hurt()）。
 * Entry 的 next/value 在条目类上，不在 Map 类上；java.base 又没对模组打开，所以用 Unsafe 写偏移。
 *
 * <p>同一实体往往有"真血表 + lastGood 快照表"两张，值相同 —— 一起写才能不被它下一 tick
 * 用快照回滚。写入后若 {@code getHealth()} 没变，全部还原，避免污染无关的表。
 */
public final class StaticHealthStoreProbe {

    private static final org.slf4j.Logger LOGGER =
            org.slf4j.LoggerFactory.getLogger("StaticHealthStoreProbe");

    /** jar/目录 路径 -> 候选静态血量表字段 */
    private static final Map<String, List<Field>> FIELDS_BY_LOCATION = new HashMap<>();
    /** 扫过但没有候选的表：避免每次命中都重扫 */
    private static final List<String> SCANNED = new ArrayList<>();

    private static final int MAX_CLASSES = 20_000;

    private StaticHealthStoreProbe() {
    }

    /** 把目标静态血量表里的血量改成 newHealth；成功（getHealth 真的变了）返回 true。 */
    public static boolean write(LivingEntity target, float newHealth) {
        if (target == null || target.level().isClientSide) return false;
        float before = target.getHealth();
        if (!Float.isFinite(before)) return false;
        float clamped = Math.max(0.0F, newHealth);

        List<Field> fields = fieldsFor(target.getClass());
        if (fields.isEmpty()) return false;

        List<Object[]> written = new ArrayList<>();
        for (Field field : fields) {
            try {
                Object value = field.get(null);
                if (!(value instanceof Map<?, ?> map)) continue;
                Object old = map.get(target);
                if (!(old instanceof Number number)) continue;
                if (Math.abs(number.floatValue() - before) > 1.0F) continue;
                if (putRaw(map, target, Float.valueOf(clamped))) {
                    written.add(new Object[]{map, old});
                }
            } catch (Throwable ignored) {
            }
        }
        if (written.isEmpty()) return false;

        float after = target.getHealth();
        boolean effective = after < before - 0.001F || (before > 0.0F && after <= 0.0F);
        if (!effective) {
            for (Object[] entry : written) {
                try {
                    putRaw((Map<?, ?>) entry[0], target, entry[1]);
                } catch (Throwable ignored) {
                }
            }
            return false;
        }
        // 真血归零后，Boss 自己的特权回血会在死亡动画跑完之前把血抬回 1。
        // 有 healTimer 字段就先按住，让 isDeadOrDying 能维持到移除。
        if (clamped <= 0.0F) pauseRegen(target);
        releaseHurtGate(target);
        LOGGER.info("[static-store] {} {} -> {} via {} map(s)",
                target.getClass().getSimpleName(), before, after, written.size());
        return true;
    }

    /** 目标的真血在静态表里。这种目标不能回落到 hurt()。 */
    /**
     * 目标的真血在这张表里，且<b>本探针确实写得动</b>。
     *
     * <p>以前只判 {@code containsKey}：只要目标在表里就宣称"归我管"，
     * 上层于是放弃回落 {@code hurt()}。可 {@link #write} 只处理"值就是 Number"
     * 的表；真血是 record / 加密对象时一条都写不进，结果这一击变成
     * <b>0 伤害</b>——比"被限伤"更糟。现在要求值可解析为数值，
     * 不透明条目交给 {@link OpaqueHealthStore}，两边不会互相抢也不会互相甩锅。
     */
    public static boolean owns(LivingEntity target) {
        if (target == null || target.level().isClientSide) return false;
        return storeContains(target) && OpaqueHealthStore.matches(target) == false;
    }

    /** 目标在某个"名字像血量"的静态表里（不判断本探针是否写得进）。 */
    public static boolean storeContains(LivingEntity target) {
        if (target == null || target.level().isClientSide) return false;
        for (Field field : fieldsFor(target.getClass())) {
            try {
                Object value = field.get(null);
                if (!(value instanceof Map<?, ?> map)) continue;
                if (!map.containsKey(target)) continue;
                // 值必须是 Number 才算本探针可处理；record/不透明条目归 OpaqueHealthStore。
                if (map.get(target) instanceof Number) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static boolean putRaw(Map<?, ?> map, Object key, Object value) {
        if (map == null || value == null) return false;
        try {
            @SuppressWarnings("unchecked")
            Map<Object, Object> raw = (Map<Object, Object>) map;
            raw.put(key, value);
            Object got = raw.get(key);
            if (got instanceof Number g && value instanceof Number v
                    && Math.abs(g.doubleValue() - v.doubleValue()) < 1.0E-4D) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return putEntryValue(map, key, value);
    }

    /** 与嵌套伤害共用受击计时器识别规则，永久释放不改限伤上限。 */
    public static void releaseHurtGate(LivingEntity target) {
        HurtGate.release(target, null);
    }

    /**
     * 绕过 Map.put 的栈校验，直接改桶里那条 Entry 的 value。
     * next/value 在 Entry 上（WeakHashMap.Entry / HashMap.Node），不在 Map 上。
     */
    private static boolean putEntryValue(Map<?, ?> map, Object key, Object value) {
        try {
            Object table = readDeep(map, "table");
            if (!(table instanceof Object[] slots)) return false;
            for (Object slot : slots) {
                for (Object entry = slot; entry != null; entry = readDeep(entry, "next")) {
                    if (entryKey(entry) == key) {
                        return writeDeep(entry, "value", value);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static Object entryKey(Object entry) {
        try {
            if (entry instanceof Reference<?> reference) return reference.get();
            return readDeep(entry, "key");
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 血量写到 0 时，按住目标自己的回血计时，避免死亡判定被下一跳特权治疗抬起来。 */
    private static void pauseRegen(LivingEntity target) {
        Field field = findInstanceField(target.getClass(), "healTimer");
        if (field == null || field.getType() != int.class) return;
        try {
            if (field.getInt(target) < 40) field.setInt(target, 40);
        } catch (Throwable ignored) {
        }
    }

    private static Field findInstanceField(Class<?> type, String name) {
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                if (Modifier.isStatic(field.getModifiers())) continue;
                field.setAccessible(true);
                return field;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static Object readDeep(Object instance, String name) {
        if (instance == null || !Memory.ready()) return null;
        Field field = findDeclared(instance.getClass(), name);
        if (field == null) return null;
        try {
            long offset = Memory.offset(field);
            return Memory.get(instance, offset);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean writeDeep(Object instance, String name, Object value) {
        if (instance == null || !Memory.ready()) return false;
        Field field = findDeclared(instance.getClass(), name);
        if (field == null) return false;
        try {
            long offset = Memory.offset(field);
            Memory.put(instance, offset, value);
            Object got = Memory.get(instance, offset);
            if (got == value) return true;
            return got instanceof Number g && value instanceof Number v
                    && Math.abs(g.doubleValue() - v.doubleValue()) < 1.0E-4D;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Field findDeclared(Class<?> type, String name) {
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** java.base 的字段不能 setAccessible，但拿得到 Field 就能用 Unsafe 读写。 */
    private static final class Memory {
        private static final Object UNSAFE;
        private static final java.lang.reflect.Method OFFSET;
        private static final java.lang.reflect.Method GET;
        private static final java.lang.reflect.Method PUT;

        static {
            Object unsafe = null;
            java.lang.reflect.Method offset = null;
            java.lang.reflect.Method get = null;
            java.lang.reflect.Method put = null;
            try {
                Class<?> type = Class.forName("sun.misc.Unsafe");
                Field field = type.getDeclaredField("theUnsafe");
                field.setAccessible(true);
                unsafe = field.get(null);
                offset = type.getMethod("objectFieldOffset", Field.class);
                get = type.getMethod("getObject", Object.class, long.class);
                put = type.getMethod("putObjectVolatile", Object.class, long.class, Object.class);
            } catch (Throwable t) {
                LOGGER.warn("[static-store] Unsafe unavailable, protected health maps stay read-only: {}", t.toString());
                unsafe = null;
            }
            UNSAFE = unsafe;
            OFFSET = offset;
            GET = get;
            PUT = put;
        }

        private static boolean ready() {
            return UNSAFE != null && OFFSET != null && GET != null && PUT != null;
        }

        private static long offset(Field field) throws Throwable {
            return (long) OFFSET.invoke(UNSAFE, field);
        }

        private static Object get(Object instance, long offset) throws Throwable {
            return GET.invoke(UNSAFE, instance, offset);
        }

        private static void put(Object instance, long offset, Object value) throws Throwable {
            PUT.invoke(UNSAFE, instance, offset, value);
        }
    }

    private static List<Field> fieldsFor(Class<?> type) {
        String location = locationOf(type);
        if (location == null) return List.of();
        synchronized (FIELDS_BY_LOCATION) {
            List<Field> cached = FIELDS_BY_LOCATION.get(location);
            if (cached != null) return cached;
            if (SCANNED.contains(location)) return List.of();
            List<Field> found = scan(location, type.getClassLoader());
            FIELDS_BY_LOCATION.put(location, found);
            SCANNED.add(location);
            return found;
        }
    }

    private static String locationOf(Class<?> type) {
        String path = pathFromUrl(codeSourceUrl(type));
        if (path != null) return path;
        return pathFromUrl(resourceUrl(type));
    }

    private static URL codeSourceUrl(Class<?> type) {
        try {
            var domain = type.getProtectionDomain();
            if (domain == null || domain.getCodeSource() == null) return null;
            return domain.getCodeSource().getLocation();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static URL resourceUrl(Class<?> type) {
        try {
            ClassLoader loader = type.getClassLoader();
            if (loader == null) return null;
            return loader.getResource(type.getName().replace('.', '/') + ".class");
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** file:、jar:file:、以及 Forge 运行时的 union: 都收成磁盘上的 jar 或目录。 */
    private static String pathFromUrl(URL url) {
        if (url == null) return null;
        try {
            String external = url.toExternalForm();
            int bang = external.indexOf('!');
            if (bang >= 0) external = external.substring(0, bang);
            int file = external.indexOf("file:");
            if (file >= 0) external = external.substring(file + 5);
            else if (external.startsWith("union:")) external = external.substring(6);
            else if ("file".equalsIgnoreCase(url.getProtocol())) external = external.substring(url.toExternalForm().indexOf(':') + 1);
            int hash = external.indexOf("%23");
            if (hash >= 0) external = external.substring(0, hash);
            external = java.net.URLDecoder.decode(external, java.nio.charset.StandardCharsets.UTF_8);
            while (external.startsWith("/") && external.length() > 2 && external.charAt(2) == ':') external = external.substring(1);
            File candidate = new File(external);
            if (candidate.exists()) return candidate.getAbsolutePath();
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static List<Field> scan(String location, ClassLoader loader) {
        List<Field> out = new ArrayList<>();
        File file = new File(location);
        try {
            List<String> names = new ArrayList<>();
            if (file.isDirectory()) {
                collectDirectory(file, file, names);
            } else if (location.toLowerCase(Locale.ROOT).endsWith(".jar")) {
                try (JarFile jar = new JarFile(file)) {
                    var entries = jar.entries();
                    while (entries.hasMoreElements() && names.size() < MAX_CLASSES) {
                        JarEntry entry = entries.nextElement();
                        String name = entry.getName();
                        if (!name.endsWith(".class") || name.startsWith("META-INF/")) continue;
                        // 先在字节里找 "health"/"hp" 常量，命中才加载这个类：
                        // 避免为了探针把整个 jar 的类都触发 Mixin 应用与静态初始化。
                        try (var in = jar.getInputStream(entry)) {
                            byte[] bytes = in.readNBytes(MAX_CLASS_BYTES);
                            if (mentionsHealth(bytes)) names.add(name);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
            for (String name : names) {
                String className = name.replace('/', '.').replace('\\', '.');
                if (className.endsWith(".class")) className = className.substring(0, className.length() - 6);
                try {
                    Class<?> candidate = Class.forName(className, false, loader);
                    for (Field field : candidate.getDeclaredFields()) {
                        if (!Modifier.isStatic(field.getModifiers())) continue;
                        if (!Map.class.isAssignableFrom(field.getType())) continue;
                        String normalized = field.getName().toLowerCase(Locale.ROOT);
                        if (!normalized.contains("health") && !normalized.contains("hp")) continue;
                        field.setAccessible(true);
                        out.add(field);
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[static-store] scan failed for {}: {}", location, t.toString());
        }
        return out;
    }

    private static final int MAX_CLASS_BYTES = 262_144;

    /** 极廉价的常量池粗筛：类文件里出现 health / hp 字样才值得加载。 */
    private static boolean mentionsHealth(byte[] bytes) {
        int limit = bytes.length - 3;
        for (int i = 0; i <= limit; i++) {
            int c = bytes[i] | 0x20;
            if (c == 'h') {
                if ((bytes[i + 1] | 0x20) == 'e' && matchAscii(bytes, i, "health")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matchAscii(byte[] bytes, int offset, String lower) {
        if (offset + lower.length() > bytes.length) return false;
        for (int i = 0; i < lower.length(); i++) {
            if ((bytes[offset + i] | 0x20) != lower.charAt(i)) return false;
        }
        return true;
    }

    private static void collectDirectory(File root, File dir, List<String> names) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (names.size() >= MAX_CLASSES) return;
            if (child.isDirectory()) {
                collectDirectory(root, child, names);
            } else if (child.getName().endsWith(".class")) {
                String relative = root.toURI().relativize(child.toURI()).getPath();
                names.add(relative);
            }
        }
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }
}
