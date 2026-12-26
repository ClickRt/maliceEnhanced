package com.enchantmentSkill.health;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * 泛化的「代理实体 → 非 Entity 控制器」消亡通道。
 *
 * <h2>要解决的一类目标</h2>
 * 有些 BOSS 由两部分组成：一个 {@link LivingEntity} <b>代理</b>负责碰撞与受击，
 * 但它的 {@code getHealth()} 返回非有限值（{@code Infinity}/{@code NaN}），
 * {@code hurt()} 恒返回 false；真正的本体是一个<b>不继承 Entity</b> 的普通对象，
 * 由某个管理类里的 {@code static List} 持有，{@code exists()} 即「该 List 是否含自己」。
 * 代理失效后本体每 tick 重建代理，所以单纯清除代理无效。
 *
 * <p>现有攻击链全部基于有限的 {@code getHealth()}，对这类目标在所有
 * {@code Float.isFinite} 守卫处被拒，表现为「打不动」。本通道补上这一类。
 *
 * <h2>全部靠可观测结构，不写死任何 mod 类名</h2>
 * <ol>
 *   <li><b>识别代理</b>：{@code getHealth()} 非有限的服务端 LivingEntity（非玩家）。</li>
 *   <li><b>找控制器</b>：扫代理类（含父类，跳过原版/Forge 声明）的实例引用字段，
 *       读出「非 MC 类型、且声明了无参 {@code public boolean exists()}（或返回
 *       {@code Vec3} 的无参 {@code pos/getPos}）」的对象；优先选反向引用代理的那个。</li>
 *   <li><b>找管理列表</b>：扫控制器所在 jar 的 {@code static List} 字段，
 *       取 {@code list.contains(控制器)} 命中者。</li>
 *   <li><b>消亡</b>：该 List 的 {@code remove} 往往带调用栈校验，反射调用会被拒。
 *       改用 Unsafe 直写 {@code ArrayList.elementData}/{@code size} 内部结构移除元素
 *       （不经过 {@code remove()}），回读 {@code exists()} 应变 false。</li>
 *   <li><b>清代理</b>：本体消亡后 {@code discard()} 代理。</li>
 * </ol>
 *
 * <p>任何一步失败/异常都静默返回 false（fail-open），交回原有链路，绝不崩服。
 */
public final class ProxyControllerProbe {

    private static final org.slf4j.Logger LOGGER =
            org.slf4j.LoggerFactory.getLogger("ProxyControllerProbe");

    /** 代理类 → 控制器字段（null 表示探测过但没有）。 */
    private static final Map<Class<?>, Field> CONTROLLER_FIELD = new ConcurrentHashMap<>();
    /** 探测失败后暂缓重试的截止 tick（按代理类）。 */
    private static final Map<Class<?>, Long> MISS_UNTIL = new ConcurrentHashMap<>();
    private static final long MISS_TTL_TICKS = 100L;
    /** jar 路径 → 候选 static List 字段。 */
    private static final Map<String, List<Field>> LIST_FIELDS = new ConcurrentHashMap<>();
    private static final List<String> SCANNED = new ArrayList<>();
    private static final int MAX_CLASSES = 20_000;

    private ProxyControllerProbe() {
    }

    /**
     * 尝试消亡「非有限血量代理」背后的非 Entity 控制器。成功返回 true。
     * 有限血量目标不归本通道管，直接 false。
     */
    public static boolean tryBanish(LivingEntity proxy, Entity attacker) {
        if (proxy == null || proxy.level().isClientSide || proxy instanceof Player) return false;
        if (Float.isFinite(proxy.getHealth())) return false;
        // 已在死亡演出中：不重复触发。
        if (PENDING_DEATH.containsKey(proxy.getId())) return true;
        long now = proxy.level().getGameTime();
        Long miss = MISS_UNTIL.get(proxy.getClass());
        if (miss != null && now < miss) return false;
        try {
            Object controller = findController(proxy);
            if (controller == null) {
                MISS_UNTIL.put(proxy.getClass(), now + MISS_TTL_TICKS);
                return false;
            }
            List<?> managedList = findManagedList(controller, proxy);
            if (managedList == null) {
                MISS_UNTIL.put(proxy.getClass(), now + MISS_TTL_TICKS);
                return false;
            }
            // 关闭 BossBar（独立于实体系统）。
            dismissBossBars(controller);
            // 解除本体攻击意图，让它在死亡演出期间无害。
            neutralizeController(controller);
            // 死亡演出：本体保留渲染约 20 tick（巨大模型不瞬间消失），代理同步倒地旋转，
            // 到期再抠管理列表 + 清代理。
            startProxyDeathSequence(proxy, controller, managedList);
            LOGGER.info("[proxy-controller] banished controller behind {} (attacker={})",
                    proxy.getClass().getSimpleName(),
                    attacker == null ? "none" : attacker.getClass().getSimpleName());
            return true;
        } catch (Throwable t) {
            MISS_UNTIL.put(proxy.getClass(), now + MISS_TTL_TICKS);
            return false;
        }
    }

    // =====================================================================================
    // 找控制器
    // =====================================================================================

    private static Object findController(LivingEntity proxy) {
        Field cached = CONTROLLER_FIELD.get(proxy.getClass());
        if (cached != null) {
            try {
                Object v = cached.get(proxy);
                if (v != null) return v;
            } catch (Throwable ignored) {
            }
        }
        Object best = null;
        Field bestField = null;
        for (Class<?> c = proxy.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if (isVanilla(c)) continue;
            for (Field f : c.getDeclaredFields()) {
                int mods = f.getModifiers();
                if (Modifier.isStatic(mods) || Modifier.isFinal(mods)) continue;
                if (f.getType().isPrimitive() || f.getType().isArray()) continue;
                if (isMcType(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(proxy);
                    if (v == null || isMcType(v.getClass())) continue;
                    if (!looksLikeController(v.getClass())) continue;
                    // 优先反向引用代理的控制器
                    if (referencesProxy(v, proxy)) {
                        CONTROLLER_FIELD.put(proxy.getClass(), f);
                        return v;
                    }
                    if (best == null) {
                        best = v;
                        bestField = f;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        if (bestField != null) CONTROLLER_FIELD.put(proxy.getClass(), bestField);
        return best;
    }

    /** 控制器形状：声明无参 public boolean exists()，或返回 Vec3 的无参 pos/getPos。 */
    private static boolean looksLikeController(Class<?> type) {
        if (isVanilla(type) || isMcType(type)) return false;
        boolean hasExists = false;
        boolean hasPos = false;
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) || m.getParameterCount() != 0) continue;
                String n = m.getName().toLowerCase(Locale.ROOT);
                if (n.equals("exists") && m.getReturnType() == boolean.class) hasExists = true;
                if ((n.equals("pos") || n.equals("getpos")) && Vec3.class.isAssignableFrom(m.getReturnType())) hasPos = true;
            }
        }
        return hasExists || hasPos;
    }

    private static boolean referencesProxy(Object controller, LivingEntity proxy) {
        for (Class<?> c = controller.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if (isVanilla(c)) continue;
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    if (f.get(controller) == proxy) return true;
                } catch (Throwable ignored) {
                }
            }
        }
        return false;
    }

    private static boolean stillExists(Object controller) {
        try {
            for (Class<?> c = controller.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                try {
                    Method m = c.getDeclaredMethod("exists");
                    m.setAccessible(true);
                    Object r = m.invoke(controller);
                    return Boolean.TRUE.equals(r);
                } catch (NoSuchMethodException ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * 关闭控制器持有的 BossBar。BossEvent 独立于实体/列表存续，抠列表不会自动关血条。
     * 泛化：扫控制器实例字段，凡 {@code net.minecraft.world.BossEvent} 子类都
     * {@code setVisible(false)} + {@code removeAllPlayers()}。不认任何 mod 类名。
     */
    private static void dismissBossBars(Object controller) {
        for (Class<?> c = controller.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if (isVanilla(c)) continue;
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!net.minecraft.server.level.ServerBossEvent.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    Object bar = f.get(controller);
                    if (!(bar instanceof net.minecraft.server.level.ServerBossEvent server)) continue;
                    server.setVisible(false);
                    server.removeAllPlayers();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // =====================================================================================
    // 找管理列表并消亡
    // =====================================================================================

    private static List<?> findManagedList(Object controller, LivingEntity proxy) {
        String location = locationOf(controller.getClass());
        if (location == null) location = locationOf(proxy.getClass());
        if (location == null) return null;
        for (Field f : listFieldsFor(location, controller.getClass().getClassLoader())) {
            try {
                Object value = f.get(null);
                if (value instanceof List<?> list && indexOfIdentity(list, controller) >= 0) return list;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** 解除本体攻击意图：只清 target 类引用字段，保留 proxy 引用（否则本体会重建代理）。 */
    private static void neutralizeController(Object controller) {
        for (Class<?> c = controller.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if (isVanilla(c)) continue;
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!LivingEntity.class.isAssignableFrom(f.getType())) continue;
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (!n.contains("target")) continue;
                try {
                    f.setAccessible(true);
                    f.set(controller, null);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 到期从管理列表移除本体（绕过 remove 栈校验）。 */
    private static boolean removeFromManagedList(Object controller, LivingEntity proxy) {
        String location = locationOf(controller.getClass());
        if (location == null) location = locationOf(proxy.getClass());
        if (location == null) return false;
        for (Field f : listFieldsFor(location, controller.getClass().getClassLoader())) {
            try {
                Object value = f.get(null);
                if (!(value instanceof List<?> list)) continue;
                int index = indexOfIdentity(list, controller);
                if (index < 0) continue;
                if (removeByInternalStructure(list, index)) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static int indexOfIdentity(List<?> list, Object target) {
        try {
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i) == target) return i;
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    /**
     * 绕过 {@code List.remove} 的调用栈校验：直写 {@code ArrayList.elementData}/{@code size}。
     * elementData/size 在 java.util.ArrayList 声明，java.base 不开 setAccessible，用 Unsafe 偏移。
     */
    private static boolean removeByInternalStructure(List<?> list, int index) {
        if (!Memory.ready()) return false;
        try {
            Field elementData = findDeclared(list.getClass(), "elementData");
            Field sizeField = findDeclared(list.getClass(), "size");
            if (elementData == null || sizeField == null) return false;
            long edOffset = Memory.offset(elementData);
            long sizeOffset = Memory.offset(sizeField);
            Object[] data = (Object[]) Memory.getObject(list, edOffset);
            int size = Memory.getInt(list, sizeOffset);
            if (data == null || index < 0 || index >= size) return false;
            int moved = size - index - 1;
            if (moved > 0) System.arraycopy(data, index + 1, data, index, moved);
            data[size - 1] = null;
            Memory.putInt(list, sizeOffset, size - 1);
            return Memory.getInt(list, sizeOffset) == size - 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static List<Field> listFieldsFor(String location, ClassLoader loader) {
        List<Field> cached = LIST_FIELDS.get(location);
        if (cached != null) return cached;
        synchronized (SCANNED) {
            if (SCANNED.contains(location)) return List.of();
            List<Field> found = scanLists(location, loader);
            LIST_FIELDS.put(location, found);
            SCANNED.add(location);
            return found;
        }
    }

    private static List<Field> scanLists(String location, ClassLoader loader) {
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
                        names.add(name);
                    }
                }
            }
            for (String name : names) {
                String className = name.replace('/', '.').replace('\\', '.');
                if (className.endsWith(".class")) className = className.substring(0, className.length() - 6);
                try {
                    Class<?> candidate = Class.forName(className, false, loader);
                    for (Field f : candidate.getDeclaredFields()) {
                        if (!Modifier.isStatic(f.getModifiers())) continue;
                        if (!List.class.isAssignableFrom(f.getType())) continue;
                        f.setAccessible(true);
                        out.add(f);
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    // =====================================================================================
    // 代理死亡序列（原版红闪 + 倒地旋转，约 20 tick 后清除）
    // =====================================================================================

    /** 待清除代理：entityId → 死亡起始 System.nanoTime()。 */
    private static final Map<Integer, Long> PENDING_DEATH = new ConcurrentHashMap<>();
    private static final Map<Integer, LivingEntity> PENDING_PROXY = new ConcurrentHashMap<>();
    private static final Map<Integer, Object> PENDING_CONTROLLER = new ConcurrentHashMap<>();
    /** 缓存管理列表引用，到期直接抠，避免重新扫描 locationOf 失败。 */
    private static final Map<Integer, List<?>> PENDING_LIST = new ConcurrentHashMap<>();
    private static final int DEATH_TICKS = 20;
    /** 演出时长（毫秒）：20 tick ≈ 1000ms，按真实时间计，与卡顿/事件总线无关。 */
    private static final long DEATH_MS = 1000L;

    /**
     * 备用驱动：某些 Boss 存在期间会替换/吞掉 Forge 的 ServerTickEvent，
     * 挂在 tick 事件上的到期清理不会跑。用独立 daemon 定时器（不依赖事件总线、
     * 不新增 @SubscribeEvent）每 50ms 驱动一次，与 tick 驱动互为冗余（removeIf 原子）。
     */
    private static volatile boolean WATCHDOG_STARTED;

    private static void ensureWatchdog() {
        if (WATCHDOG_STARTED) return;
        synchronized (ProxyControllerProbe.class) {
            if (WATCHDOG_STARTED) return;
            WATCHDOG_STARTED = true;
            Thread t = new Thread(() -> {
                while (true) {
                    try {
                        Thread.sleep(50L);
                        if (PENDING_DEATH.isEmpty()) continue;
                        // 直接在 watchdog 线程推进/收尾：只做 Unsafe 写 + 反射，不依赖 server 线程；
                        // 实体移除才投递到 server 线程（避免跨线程动实体表）。
                        try {
                            tickPendingDeaths(0L);
                        } catch (Throwable ignored) {
                        }
                    } catch (InterruptedException e) {
                        return;
                    } catch (Throwable ignored) {
                    }
                }
            }, "proxy-controller-death-watchdog");
            t.setDaemon(true);
            t.start();
        }
    }

    private static void startProxyDeathSequence(LivingEntity proxy, Object controller, List<?> managedList) {
        // 1.20.1 的 isDeadOrDying() 只读 getHealth()<=0；代理 getHealth() 恒 Infinity，
        // 无法靠 dead 字段进入死亡状态。手动驱动 deathTime（代理渲染器读它画倒地旋转）。
        try {
            ((com.enchantmentSkill.mixin.LivingEntityAccessor) proxy).shatter$setDeathTime(1);
        } catch (Throwable ignored) {
            proxy.deathTime = 1;
        }
        PENDING_DEATH.put(proxy.getId(), System.nanoTime());
        PENDING_PROXY.put(proxy.getId(), proxy);
        PENDING_CONTROLLER.put(proxy.getId(), controller);
        PENDING_LIST.put(proxy.getId(), managedList);
        ensureWatchdog();
        sendDeathTime(proxy, 1);
        deathBurst(proxy);
    }

    /** 消亡瞬间的击杀反馈：爆炸粒子 + 音效（通用，不点名）。 */
    private static void deathBurst(LivingEntity proxy) {
        try {
            if (proxy.level() instanceof net.minecraft.server.level.ServerLevel server) {
                server.sendParticles(net.minecraft.core.particles.ParticleTypes.EXPLOSION_EMITTER,
                        proxy.getX(), proxy.getY() + proxy.getBbHeight() / 2, proxy.getZ(),
                        3, 1.5, 1.5, 1.5, 0.0);
                server.sendParticles(net.minecraft.core.particles.ParticleTypes.SOUL_FIRE_FLAME,
                        proxy.getX(), proxy.getY() + proxy.getBbHeight() / 2, proxy.getZ(),
                        40, 2.0, 2.0, 2.0, 0.1);
                server.playSound(null, proxy.blockPosition(),
                        net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE,
                        net.minecraft.sounds.SoundSource.HOSTILE, 3.0F, 0.8F);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void sendDeathTime(LivingEntity proxy, int deathTime) {
        try {
            if (!(proxy.level() instanceof net.minecraft.server.level.ServerLevel server)) return;
            // 发包必须在 server 线程；watchdog 线程调用时投递过去。
            net.minecraft.server.MinecraftServer mcServer =
                    net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
            if (mcServer != null && !mcServer.isSameThread()) {
                mcServer.execute(() -> sendDeathTime(proxy, deathTime));
                return;
            }
            com.enchantmentSkill.net.S2CProxyDeathPack pack =
                    new com.enchantmentSkill.net.S2CProxyDeathPack(proxy.getId(), deathTime);
            for (net.minecraft.server.level.ServerPlayer player : server.players()) {
                weapon.net.NetworkHandler.CHANNEL.send(
                        net.minecraftforge.network.PacketDistributor.PLAYER.with(() -> player), pack);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 立即收尾某个代理的死亡演出（清除剑等需要即时清除的场景）。 */
    public static void forceFinish(int entityId) {
        Long start = PENDING_DEATH.remove(entityId);
        if (start == null) return;
        LivingEntity proxy = PENDING_PROXY.remove(entityId);
        Object controller = PENDING_CONTROLLER.remove(entityId);
        List<?> list = PENDING_LIST.remove(entityId);
        if (list != null && controller != null) {
            int idx = indexOfIdentity(list, controller);
            if (idx >= 0) removeByInternalStructure(list, idx);
        }
        if (controller != null) removeFromManagedList(controller, proxy);
        clearProxy(entityId);
    }

    /**
     * 推进死亡演出，到期抠列表 + 清代理。
     *
     * <p>用**真实时间**而非 gameTime 判定：卡顿时 gameTime 会跳变，且某些 Boss 会吞掉
     * ServerTickEvent，tick 驱动可能长时间不跑；真实时间驱动与两者都解耦。
     * 参数 {@code gameTime} 仅为兼容旧调用方保留，不再参与判定。
     */
    public static void tickPendingDeaths(long gameTime) {
        if (PENDING_DEATH.isEmpty()) return;
        long nowNanos = System.nanoTime();
        PENDING_DEATH.entrySet().removeIf(entry -> {
            int id = entry.getKey();
            long startNanos = entry.getValue();
            long elapsedMs = (nowNanos - startNanos) / 1_000_000L;
            LivingEntity proxy = PENDING_PROXY.get(id);
            Object controller = PENDING_CONTROLLER.get(id);
            // 看门狗：演出超 5 倍时长仍未完成 → 强制收尾并解锁，避免永久无敌。
            boolean force = elapsedMs >= DEATH_MS * 5L;
            if (elapsedMs >= DEATH_MS || force || proxy == null || proxy.isRemoved()) {
                List<?> list = PENDING_LIST.get(id);
                boolean removedBody = false;
                if (list != null && controller != null) {
                    int idx = indexOfIdentity(list, controller);
                    LOGGER.info("[proxy-controller] expiry id={} elapsedMs={} idx={} listSize={}",
                            id, elapsedMs, idx, list.size());
                    if (idx >= 0) removedBody = removeByInternalStructure(list, idx);
                }
                if (!removedBody && controller != null) {
                    removedBody = removeFromManagedList(controller, proxy);
                }
                LOGGER.info("[proxy-controller] expiry removedBody={} force={}", removedBody, force);
                if (!removedBody) {
                    // 抠不掉也要解锁：清 pending，让下一次攻击重新触发完整消亡流程。
                    LOGGER.warn("[proxy-controller] failed to remove controller id={}; unlocking for retry", id);
                }
                clearProxy(id);
                PENDING_PROXY.remove(id);
                PENDING_CONTROLLER.remove(id);
                PENDING_LIST.remove(id);
                return true;
            }
            int dt = (int) Math.max(1L, Math.min(DEATH_TICKS, elapsedMs / 50L));
            try {
                ((com.enchantmentSkill.mixin.LivingEntityAccessor) proxy).shatter$setDeathTime(dt);
            } catch (Throwable ignored) {
                proxy.deathTime = dt;
            }
            sendDeathTime(proxy, dt);
            // 演出期间压制本体：清 target + 清技能计时，避免重型技能卡服/继续攻击。
            calmController(controller);
            tiltController(controller, dt);
            return false;
        });
    }

    /** 演出期间每 tick 压制本体：清 target 引用、清零技能计时字段（名字含 timer 的 int）。 */
    private static void calmController(Object controller) {
        if (controller == null) return;
        for (Class<?> c = controller.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if (isVanilla(c)) continue;
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                String n = f.getName().toLowerCase(Locale.ROOT);
                try {
                    if (LivingEntity.class.isAssignableFrom(f.getType()) && n.contains("target")) {
                        f.setAccessible(true);
                        f.set(controller, null);
                    } else if (f.getType() == int.class && n.contains("timer")) {
                        f.setAccessible(true);
                        f.setInt(controller, 0);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 渐变本体 rotX（float 字段）到 90°，让巨大模型呈现倒地姿态。 */
    private static void tiltController(Object controller, int dt) {
        if (controller == null) return;
        float pitch = Math.min(90.0F, dt * (90.0F / DEATH_TICKS));
        for (Class<?> c = controller.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if (isVanilla(c)) continue;
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != float.class) continue;
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (!n.contains("rotx") && !n.contains("pitch") && !n.contains("xrot")) continue;
                try {
                    f.setAccessible(true);
                    f.setFloat(controller, pitch);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void clearProxy(int entityId) {
        try {
            net.minecraft.server.MinecraftServer server =
                    net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
            if (server == null) return;
            if (!server.isSameThread()) {
                server.execute(() -> clearProxy(entityId));
                return;
            }
            for (net.minecraft.server.level.ServerLevel level : server.getAllLevels()) {
                Entity e = level.getEntity(entityId);
                if (e == null) continue;
                // 代理可能重写 remove() 为空；setRemoved 直接标记，必要时反射清 removalReason 之外的引用。
                try { e.setRemoved(Entity.RemovalReason.KILLED); } catch (Throwable ignored) {}
                try { e.discard(); } catch (Throwable ignored) {}
                return;
            }
        } catch (Throwable ignored) {
        }
    }

    // =====================================================================================
    // 工具
    // =====================================================================================

    private static boolean isVanilla(Class<?> type) {
        String n = type.getName();
        return n.startsWith("net.minecraft.") || n.startsWith("net.minecraftforge.")
                || n.startsWith("java.") || n.startsWith("jdk.") || n.startsWith("sun.");
    }

    private static boolean isMcType(Class<?> type) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            if (isVanilla(c)) return true;
        }
        return Entity.class.isAssignableFrom(type) || Level.class.isAssignableFrom(type)
                || Vec3.class.isAssignableFrom(type);
    }

    private static Field findDeclared(Class<?> type, String name) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    private static String locationOf(Class<?> type) {
        try {
            var domain = type.getProtectionDomain();
            URL cs = (domain != null && domain.getCodeSource() != null) ? domain.getCodeSource().getLocation() : null;
            if (cs != null) {
                String p = pathFromUrl(cs);
                if (p != null) return p;
            }
            ClassLoader loader = type.getClassLoader();
            URL res = loader != null ? loader.getResource(type.getName().replace('.', '/') + ".class") : null;
            if (res != null) {
                String p = pathFromUrl(res);
                if (p != null) return p;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String pathFromUrl(URL url) {
        if (url == null) return null;
        try {
            String external = url.toExternalForm();
            // Forge union: / jar: 都收成磁盘 jar 路径
            int bang = external.indexOf('!');
            if (bang >= 0) external = external.substring(0, bang);
            int file = external.indexOf("file:");
            if (file >= 0) external = external.substring(file + 5);
            else if (external.startsWith("union:")) external = external.substring(6);
            else if ("file".equalsIgnoreCase(url.getProtocol())) external = external.substring(url.toExternalForm().indexOf(':') + 1);
            // 去掉 Forge 的 %23<id> 后缀（jar 路径里的 #modid 编码）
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

    private static void collectDirectory(File root, File dir, List<String> names) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (names.size() >= MAX_CLASSES) return;
            if (child.isDirectory()) collectDirectory(root, child, names);
            else if (child.getName().endsWith(".class")) {
                names.add(root.toURI().relativize(child.toURI()).getPath());
            }
        }
    }

    /** Unsafe 读写桥（含 int），java.base 字段不开 setAccessible 也能读写。 */
    private static final class Memory {
        private static final Object UNSAFE;
        private static final Method OFFSET;
        private static final Method GET_OBJ;
        private static final Method GET_INT;
        private static final Method PUT_INT;

        static {
            Object unsafe = null;
            Method offset = null;
            Method getObj = null;
            Method getInt = null;
            Method putInt = null;
            try {
                Class<?> type = Class.forName("sun.misc.Unsafe");
                Field f = type.getDeclaredField("theUnsafe");
                f.setAccessible(true);
                unsafe = f.get(null);
                offset = type.getMethod("objectFieldOffset", Field.class);
                getObj = type.getMethod("getObject", Object.class, long.class);
                getInt = type.getMethod("getInt", Object.class, long.class);
                putInt = type.getMethod("putIntVolatile", Object.class, long.class, int.class);
            } catch (Throwable t) {
                LOGGER.warn("[proxy-controller] Unsafe unavailable: {}", t.toString());
                unsafe = null;
            }
            UNSAFE = unsafe;
            OFFSET = offset;
            GET_OBJ = getObj;
            GET_INT = getInt;
            PUT_INT = putInt;
        }

        static boolean ready() {
            return UNSAFE != null && OFFSET != null && GET_OBJ != null && GET_INT != null && PUT_INT != null;
        }

        static long offset(Field field) throws Throwable {
            return (long) OFFSET.invoke(UNSAFE, field);
        }

        static Object getObject(Object instance, long offset) throws Throwable {
            return GET_OBJ.invoke(UNSAFE, instance, offset);
        }

        static int getInt(Object instance, long offset) throws Throwable {
            return (int) GET_INT.invoke(UNSAFE, instance, offset);
        }

        static void putInt(Object instance, long offset, int value) throws Throwable {
            PUT_INT.invoke(UNSAFE, instance, offset, value);
        }
    }
}
