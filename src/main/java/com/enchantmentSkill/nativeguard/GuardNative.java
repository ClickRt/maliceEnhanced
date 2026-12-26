package com.enchantmentSkill.nativeguard;

/**
 * Safe optional JNI facade. Native symbols are invoked only after a link probe
 * succeeds, so launching without -agentpath never turns a missing DLL into a
 * server-tick crash. No automatic library loading is performed.
 */
public final class GuardNative {
    private static volatile int linkState = 0; // 0 unknown, 1 linked, -1 absent/broken

    private GuardNative() {
    }

    private static native boolean nativeAvailable();
    private static native boolean nativeVersionOk();
    private static native int nativeApiVersion();
    private static native void nativeConfigure(boolean ledgerEnabled, boolean classGuardEnabled);
    private static native boolean nativeClassGuardEnabled();
    private static native boolean nativeLedgerEnabled();
    private static native boolean nativeLedgerPut(long uuidHigh, long uuidLow, float health, float maxHealth);
    private static native boolean nativeLedgerHas(long uuidHigh, long uuidLow);
    private static native float nativeLedgerHealth(long uuidHigh, long uuidLow);
    private static native void nativeLedgerRemove(long uuidHigh, long uuidLow);
    private static native int nativeLedgerSize();
    private static native long nativeClassLoadCount();
    private static native long nativeTransformCount();
    private static native long nativeRejectedTransformCount();
    private static native String nativeLastRejection();
    private static native boolean nativeIntegritySnapshot(String className, String methodName, String descriptor);
    /** 同上的 Class 版：JNI 调用线程里 FindClass 可能受上下文类加载器限制，直接传 jclass。 */
    private static native boolean nativeIntegritySnapshotClass(Class<?> klass, String className, String methodName, String descriptor);
    private static native int nativeIntegrityVerifyRankClass(Class<?> klass, String className, String methodName, String descriptor);
    private static native int nativeIntegrityVerifyRank(String className, String methodName, String descriptor);
    private static native long nativeIntegrityCount();
    /** 对应 C++ 导出 {@code Java_..._nativeIntegrityLastIssue}（原声明误写为 nativeIntegrityIssue，导致 NLE）。 */
    private static native String nativeIntegrityLastIssue();
    private static native int nativeRedefinitionDirty();
    private static native int nativeTakeRedefinitionDirty();

    /** 原子取走本批通知，复查期间到达的下一批仍由下一个 tick 处理。 */
    public static int takeRedefinitionDirty() {
        if (!linked()) return 0;
        try { return nativeTakeRedefinitionDirty(); }
        catch (UnsatisfiedLinkError olderAgent) {
            int dirty = redefinitionDirty();
            if (dirty != 0) clearRedefinitionDirty();
            return dirty;
        }
    }

    /** L5 只读诊断契约。没有 HotSpot 实现，任何返回值均不参与游戏判定。 */
    public enum DiagnosticStatus { DISABLED, UNSUPPORTED_JDK, UNAVAILABLE }

    public static DiagnosticStatus hotSpotDiagnostic() {
        if (!Boolean.getBoolean("malice_enhanced.hotspotDiagnostics")) return DiagnosticStatus.DISABLED;
        int feature = Runtime.version().feature();
        if (feature != 17 && feature != 21) return DiagnosticStatus.UNSUPPORTED_JDK;
        return DiagnosticStatus.UNAVAILABLE;
    }
    private static native void nativeClearRedefinitionDirty();
    private static native String nativeLastRedefinedClass();

    // ---- L4 扩展（可选）：对象探针 / 主权威账本校验 ----
    private static native boolean nativeObjectProbeAvailable();
    private static native boolean nativeObjectProbeWrite(Object target, float amount);
    private static native int nativeLedgerReadonlyReverse(long uuidHigh, long uuidLow, float[] outHealth);
    private static native boolean nativeLedgerReadonlyAllocate();
    private static native void nativeLedgerReadonlyFree();

    /** Legacy 行为兼容：无 Agent 时 quiesce。 */
    public static int ledgerReadonlyReverse(long high, long low, float[] out) {
        if (!linked()) return 0;
        try {
            return nativeLedgerReadonlyReverse(high, low, out);
        } catch (Throwable t) {
            linkState = -1;
            return 0;
        }
    }

    public static boolean objectProbeAvailable() {
        if (!linked()) return false;
        try {
            return nativeObjectProbeAvailable();
        } catch (Throwable t) {
            linkState = -1;
            return false;
        }
    }

    public static boolean objectProbeWrite(Object target, float amount) {
        if (!linked() || target == null || amount <= 0.0F || !Float.isFinite(amount)) return false;
        try {
            return nativeObjectProbeWrite(target, amount);
        } catch (Throwable t) {
            linkState = -1;
            return false;
        }
    }

    public static boolean ledgerReadonlyAllocate() {
        if (!linked()) return false;
        try {
            return nativeLedgerReadonlyAllocate();
        } catch (Throwable t) {
            linkState = -1;
            return false;
        }
    }

    public static void ledgerReadonlyFree() {
        if (!linked()) return;
        try {
            nativeLedgerReadonlyFree();
        } catch (Throwable t) {
            linkState = -1;
        }
    }

    private static boolean linked() {
        int state = linkState;
        if (state != 0) return state == 1;
        try {
            boolean ok = nativeAvailable();
            linkState = ok ? 1 : -1;
            return ok;
        } catch (Throwable t) {
            linkState = -1;
            return false;
        }
    }

    public static boolean available() {
        return linked();
    }

    public static boolean versionOk() {
        if (!linked()) return false;
        try { return nativeVersionOk(); } catch (Throwable t) { linkState = -1; return false; }
    }

    public static int apiVersion() {
        if (!linked()) return 0;
        try { return nativeApiVersion(); } catch (Throwable t) { linkState = -1; return 0; }
    }

    public static void configure(boolean ledgerEnabled, boolean classGuardEnabled) {
        if (!linked()) return;
        try { nativeConfigure(ledgerEnabled, classGuardEnabled); } catch (Throwable t) { linkState = -1; }
    }

    public static boolean classGuardEnabled() {
        if (!linked()) return false;
        try { return nativeClassGuardEnabled(); } catch (Throwable t) { linkState = -1; return false; }
    }

    public static boolean ledgerEnabled() {
        if (!linked()) return false;
        try { return nativeLedgerEnabled(); } catch (Throwable t) { linkState = -1; return false; }
    }

    public static boolean ledgerPut(long high, long low, float health, float maxHealth) {
        if (!linked()) return false;
        try { return nativeLedgerPut(high, low, health, maxHealth); } catch (Throwable t) { linkState = -1; return false; }
    }

    public static boolean ledgerHas(long high, long low) {
        if (!linked()) return false;
        try { return nativeLedgerHas(high, low); } catch (Throwable t) { linkState = -1; return false; }
    }

    public static float ledgerHealth(long high, long low) {
        if (!linked()) return 0.0F;
        try { return nativeLedgerHealth(high, low); } catch (Throwable t) { linkState = -1; return 0.0F; }
    }

    public static void ledgerRemove(long high, long low) {
        if (!linked()) return;
        try { nativeLedgerRemove(high, low); } catch (Throwable t) { linkState = -1; }
    }

    public static int ledgerSize() {
        if (!linked()) return 0;
        try { return nativeLedgerSize(); } catch (Throwable t) { linkState = -1; return 0; }
    }

    public static long classLoadCount() {
        if (!linked()) return 0L;
        try { return nativeClassLoadCount(); } catch (Throwable t) { linkState = -1; return 0L; }
    }

    public static long transformCount() {
        if (!linked()) return 0L;
        try { return nativeTransformCount(); } catch (Throwable t) { linkState = -1; return 0L; }
    }

    public static long rejectedTransformCount() {
        if (!linked()) return 0L;
        try { return nativeRejectedTransformCount(); } catch (Throwable t) { linkState = -1; return 0L; }
    }

    public static String lastRejection() {
        if (!linked()) return "agent unavailable";
        try { return nativeLastRejection(); } catch (Throwable t) { linkState = -1; return "agent unavailable"; }
    }

    public static boolean integritySnapshot(String className, String methodName, String descriptor) {
        if (!linked()) return false;
        try { return nativeIntegritySnapshot(className, methodName, descriptor); } catch (Throwable t) { linkState = -1; return false; }
    }

    public static boolean integritySnapshot(Class<?> klass, String methodName, String descriptor) {
        if (!linked() || klass == null) return false;
        try { return nativeIntegritySnapshotClass(klass, klass.getName(), methodName, descriptor); } catch (Throwable t) { linkState = -1; return false; }
    }

    public static int integrityVerifyRank(Class<?> klass, String methodName, String descriptor) {
        if (!linked() || klass == null) return -1;
        try { return nativeIntegrityVerifyRankClass(klass, klass.getName(), methodName, descriptor); } catch (Throwable t) { linkState = -1; return -1; }
    }

    public static int integrityVerifyRank(String className, String methodName, String descriptor) {
        if (!linked()) return -1;
        try { return nativeIntegrityVerifyRank(className, methodName, descriptor); } catch (Throwable t) { linkState = -1; return -1; }
    }

    public static long integrityCount() {
        if (!linked()) return 0L;
        try { return nativeIntegrityCount(); } catch (Throwable t) { linkState = -1; return 0L; }
    }

    public static String integrityLastIssue() {
        if (!linked()) return "agent unavailable";
        try { return nativeIntegrityLastIssue(); } catch (Throwable t) { linkState = -1; return "agent unavailable"; }
    }

    public static int redefinitionDirty() {
        if (!linked()) return 0;
        try { return nativeRedefinitionDirty(); } catch (Throwable t) { linkState = -1; return 0; }
    }

    public static void clearRedefinitionDirty() {
        if (!linked()) return;
        try { nativeClearRedefinitionDirty(); } catch (Throwable t) { linkState = -1; }
    }

    public static String lastRedefinedClass() {
        if (!linked()) return "";
        try { return nativeLastRedefinedClass(); } catch (Throwable t) { linkState = -1; return ""; }
    }
}
