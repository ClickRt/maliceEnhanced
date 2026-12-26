package com.enchantmentSkill.nativeguard;

import java.util.ArrayList;
import java.util.List;

/** Baseline loaded classes once. A later world must not bless a changed class as a new baseline. */
public final class IntegrityMonitor {
    private record Watch(Class<?> type, String name, String descriptor) {}
    private final List<Watch> watches = new ArrayList<>();
    private volatile boolean drift;
    private int ticksUntilRecheck;
    private String conflict = "";

    public boolean watch(Class<?> type, String descriptor, String... names) {
        for (String name : names) {
            if (GuardNative.integritySnapshot(type, name, descriptor)) {
                watches.add(new Watch(type, name, descriptor));
                return true;
            }
        }
        return false;
    }

    /** ClassFileLoadHook precedes installation. Recheck after the notification and periodically after warmup. */
    public int poll() {
        if (!GuardNative.classGuardEnabled()) return -1;
        int dirty = GuardNative.takeRedefinitionDirty();
        if (dirty == 0 && --ticksUntilRecheck > 0) return 0;
        ticksUntilRecheck = dirty != 0 ? 1 : 200;
        boolean verified = !watches.isEmpty();
        for (Watch method : watches) {
            int rank = GuardNative.integrityVerifyRank(method.type, method.name, method.descriptor);
            if (rank == 2) {
                conflict = method.type.getName() + "#" + method.name + " last=" + GuardNative.lastRedefinedClass();
                drift = true;
                return 2;
            }
            if (rank != 1) verified = false;
        }
        if (!verified) return -1;
        drift = false;
        conflict = "";
        return 1;
    }

    public boolean failClosed() {
        return drift && GuardNative.classGuardEnabled();
    }

    public String conflict() {
        return conflict;
    }

    public int size() {
        return watches.size();
    }
}
