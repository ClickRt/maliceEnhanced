package com.enchantmentSkill.nativeguard;

import java.lang.instrument.ClassDefinition;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import javax.tools.ToolProvider;

/** Local fixtures only. No game classes or live game process are required. */
public final class GuardSmoke {
    private static Instrumentation instrumentation;
    public static void premain(String options, Instrumentation instance) {
        instrumentation = instance;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static class Box { private double hp = 17.25; }
    static class Wrapper { private final Box box = new Box(); }
    static class Target {
        private float unrelated = 17.25F;
        private final Wrapper wrapper = new Wrapper();
        public float getHealth() { return (float) wrapper.box.hp; }
    }
    static class Unlinked {
        private double decoy = 17.250001;
        public float getHealth() { return 17.25F; }
    }
    static class Rejecting {
        private float hp = 20F;
        public float getHealth() {
            if (hp < 19F) throw new IllegalStateException("reject");
            return hp;
        }
    }
    static class Mapped {
        private float hp = 25;
        public float m_21223_() { return hp; }
    }

    private static void testLedger() throws InterruptedException {
        for (int i = 0; i < 256; i++) check(GuardNative.ledgerPut(i * 256L, 0, i, 300), "fill");
        check(GuardNative.ledgerSize() == 256 && !GuardNative.ledgerPut(1, 0, 1, 2), "capacity");
        GuardNative.ledgerRemove(0, 0);
        check(GuardNative.ledgerHas(256, 0) && GuardNative.ledgerPut(256, 0, 77, 300), "hole");
        check(GuardNative.ledgerSize() == 255 && GuardNative.ledgerPut(1, 0, 1, 2), "reuse");
        for (int i = 1; i < 256; i++) GuardNative.ledgerRemove(i * 256L, 0);
        GuardNative.ledgerRemove(1, 0);
        check(GuardNative.ledgerSize() == 0, "release");
        check(!GuardNative.ledgerPut(1, 1, Float.NaN, 300), "NaN");
        AtomicInteger errors = new AtomicInteger();
        Thread[] workers = new Thread[8];
        for (int i = 0; i < workers.length; ++i) {
            int key = i * 256;
            workers[i] = new Thread(() -> {
                float[] out = new float[1];
                for (int j = 0; j < 500; j++) {
                    if (!GuardNative.ledgerPut(key, 0, j, 500)
                            || GuardNative.ledgerReadonlyReverse(key, 0, out) != 1 || out[0] != j) {
                        errors.incrementAndGet();
                    }
                    GuardNative.ledgerRemove(key, 0);
                }
            });
            workers[i].setUncaughtExceptionHandler((thread, ex) -> errors.incrementAndGet());
            workers[i].start();
        }
        for (Thread worker : workers) worker.join();
        check(errors.get() == 0 && GuardNative.ledgerSize() == 0, "concurrency");
        System.out.println("ledger capacity=256 recycled=true concurrentErrors=0 finalSize=0");
    }

    private static void testProbe() {
        Target t = new Target();
        check(GuardNative.objectProbeWrite(t, 2) && t.getHealth() == 15.25F && t.unrelated == 17.25F, "wrapper");
        check(!GuardNative.objectProbeWrite(t, 1) && t.getHealth() == 15.25F, "rate");
        Unlinked u = new Unlinked();
        check(!GuardNative.objectProbeWrite(u, 4) && u.decoy == 17.250001, "restore");
        Rejecting r = new Rejecting();
        check(!GuardNative.objectProbeWrite(r, 4) && r.hp == 20, "exception rollback");
        Mapped m = new Mapped();
        check(GuardNative.objectProbeWrite(m, 1) && m.hp == 24, "SRG");
        System.out.println("probe depth=2 rate=true rollback=true exceptionRollback=true mapped=true");
    }

    private static void testIntegrity() throws Exception {
        check(instrumentation != null && GuardNative.classGuardEnabled(), "observation");
        Class<?> type = SmokeFixture.class;
        IntegrityMonitor monitor = new IntegrityMonitor();
        check(monitor.watch(type, "()I", "value"), GuardNative.integrityLastIssue());
        long n = 0;
        for (int i = 0; i < 1_000_000; ++i) n += SmokeFixture.value();
        int warm = GuardNative.integrityVerifyRank(type, "value", "()I");
        check(n == 17000000 && warm == 1, "warmup");
        GuardNative.clearRedefinitionDirty();
        instrumentation.retransformClasses(type);
        check(GuardNative.takeRedefinitionDirty() > 0 && GuardNative.integrityVerifyRank(type, "value", "()I") == 1,
                "unchanged retransform");
        Path dir = Files.createDirectories(Path.of("fixture"));
        Path source = dir.resolve("SmokeFixture.java");
        Files.writeString(source, "package com.enchantmentSkill.nativeguard; final class SmokeFixture {"
                + " static int value() { return 23; } }");
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-proc:none", "-d", dir.toString(), source.toString());
        check(status == 0, "fixture compile");
        byte[] bytes = Files.readAllBytes(dir.resolve(type.getName().replace('.', '/') + ".class"));
        instrumentation.redefineClasses(new ClassDefinition(type, bytes));
        int dirty = GuardNative.redefinitionDirty();
        check(monitor.poll() == 2 && monitor.failClosed(), "fail-closed");
        int rank = GuardNative.integrityVerifyRank(type, "value", "()I");
        check(SmokeFixture.value() == 23 && dirty > 0 && rank == 2 && GuardNative.redefinitionDirty() == 0, "drift");
        check(GuardNative.lastRedefinedClass().endsWith("/SmokeFixture"), "name");
        try (var original = type.getResourceAsStream("SmokeFixture.class")) {
            instrumentation.redefineClasses(new ClassDefinition(type, original.readAllBytes()));
        }
        check(monitor.poll() == 1 && !monitor.failClosed() && SmokeFixture.value() == 17, "recovery");
        System.out.println("warmRank=1 retransformRank=1 dirty=" + dirty + " driftRank=2 cleared=true recovered=true");
    }

    public static void main(String[] args) throws Exception {
        boolean expected = args.length == 1 && args[0].equals("agent");
        check(GuardNative.available() == expected, "availability");
        System.out.println("available=" + expected + " diagnostics=" + GuardNative.hotSpotDiagnostic());
        if (expected) {
            testLedger();
            testProbe();
            testIntegrity();
        } else {
            check(!GuardNative.ledgerPut(0, 0, 1, 1) && !GuardNative.objectProbeWrite(new Target(), 1)
                    && GuardNative.takeRedefinitionDirty() == 0, "fail-open");
        }
        System.out.println("SMOKE_DONE");
    }
}

final class SmokeFixture {
    static int value() { return 17; }
}
