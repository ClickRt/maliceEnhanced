package com.enchantmentSkill.nativeguard;

/**
 * L4 对象探针的 Java 入口（可选 Agent 能力）。
 *
 * <p>这里只做「能力声明 + 失败即放行」：没有挂 {@code -agentpath:malice_guard.dll} 时
 * {@link #available()} 恒为 false，调用方自动退化到 L3 通道。
 *
 * <p>真正的探针逻辑（JNI 侧对单个实体做「按需、限频、带深度与对象数上限」的结构扫描，
 * 找到数值与 {@code getHealth()} 吻合的 Float/Double 字段并微扰回读验证）由
 * {@code GuardNative} 的 native 方法提供；本类只封装入口与结果。
 */
public final class NativeObjectProbe {

    /** 每实体探针最小间隔（tick 数），防止每 tick 全堆扫描。 */
    public static final int MIN_PROBE_INTERVAL_TICKS = 20;

    private static final java.util.Map<net.minecraft.world.entity.LivingEntity, Long> LAST_PROBE =
            new java.util.WeakHashMap<>();

    private NativeObjectProbe() {
    }

    /** 可选 Agent 是否具备对象探针能力（无 Agent / 老版本 Agent 都返回 false）。 */
    public static boolean available() {
        try {
            return GuardNative.available() && GuardNative.objectProbeAvailable();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 对单个实体做 L4 结构探测并尝试扣血。
     *
     * <p>无 Agent 时返回 false（fail-open，由调用方退化到 L3 通道）。
     */
    public static boolean probeAndWrite(net.minecraft.world.entity.LivingEntity target, float amount) {
        if (target == null || amount <= 0.0F || !Float.isFinite(amount)) return false;
        if (!available()) return false;
        if (!(target.level() instanceof net.minecraft.server.level.ServerLevel level)
                || !level.getServer().isSameThread()) return false;
        long now = level.getGameTime();
        Long previous = LAST_PROBE.get(target);
        if (previous != null && now >= previous && now - previous < MIN_PROBE_INTERVAL_TICKS) return false;
        LAST_PROBE.put(target, now);
        try {
            return GuardNative.objectProbeWrite(target, amount);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
