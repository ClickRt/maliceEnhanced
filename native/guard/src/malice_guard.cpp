#define NOMINMAX
#include <new>
#include <chrono>
#include <jni.h>
#include <jvmti.h>
#include <windows.h>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <cstdio>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>
#include <algorithm>
#include <cctype>

namespace {
constexpr jint API_VERSION = 1;
constexpr DWORD PAGE = 4096;
constexpr size_t SLOT_COUNT = 256;

struct LedgerSlot {
    std::atomic<uint64_t> hi{0};
    std::atomic<uint64_t> lo{0};
    std::atomic<float> health{0.0f};
    std::atomic<float> maxHealth{0.0f};
    std::atomic<uint8_t> used{0};
};

HMODULE g_module = nullptr;
JavaVM* g_vm = nullptr;
jvmtiEnv* g_jvmti = nullptr;
std::atomic<bool> g_available{false};
std::atomic<bool> g_classGuard{false};
std::atomic<bool> g_ledgerEnabled{false};
std::atomic<bool> g_ledgerInitialized{false};
std::atomic<long long> g_classLoads{0};
std::atomic<long long> g_transforms{0};
std::atomic<long long> g_rejections{0};
std::mutex g_textLock;
std::string g_lastRejection;
std::string g_lastIssue;
std::atomic<uint32_t> g_redefinitionDirty{0};
std::mutex g_redefLock;
std::string g_lastRedefinedClass;
LedgerSlot* g_ledger = nullptr;
SRWLOCK g_ledgerLock = SRWLOCK_INIT;

struct MethodSnapshot {
    std::string className;
    std::string methodName;
    std::string descriptor;
    std::string owner;
    std::vector<unsigned char> bytes;
    uint64_t hash = 0;
};
std::mutex g_snapshotLock;
std::unordered_map<std::string, MethodSnapshot> g_snapshots;

jmethodID findMethod(JNIEnv* env, jclass klass, const char* name, const char* descriptor) {
    jmethodID mid = env->GetMethodID(klass, name, descriptor);
    if (!mid) env->ExceptionClear();
    if (!mid) mid = env->GetStaticMethodID(klass, name, descriptor);
    if (!mid) env->ExceptionClear();
    return mid;
}

std::string jstringToUtf(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(value, chars);
    return out;
}

jstring utfToJstring(JNIEnv* env, const std::string& value) {
    return env->NewStringUTF(value.c_str());
}

uint64_t fnv1a(const unsigned char* data, size_t len) {
    uint64_t hash = 1469598103934665603ULL;
    for (size_t i = 0; i < len; ++i) {
        hash ^= static_cast<uint64_t>(data[i]);
        hash *= 1099511628211ULL;
    }
    return hash;
}

bool shouldProtect(const char* name) {
    if (!name || !*name) return false;
    return std::strncmp(name, "net/minecraft/", 14) == 0
        || std::strncmp(name, "net/minecraftforge/", 19) == 0
        || std::strncmp(name, "wither_title/", 13) == 0
        || std::strncmp(name, "weapon/", 7) == 0
        || std::strncmp(name, "com/enchantmentSkill/", 21) == 0;
}

static_assert(sizeof(LedgerSlot) * SLOT_COUNT <= PAGE * 2);
struct LedgerGuard {
    bool exclusive;
    LedgerGuard(bool ex) : exclusive(ex) { if (ex) AcquireSRWLockExclusive(&g_ledgerLock); else AcquireSRWLockShared(&g_ledgerLock); }
    ~LedgerGuard() { if (exclusive) ReleaseSRWLockExclusive(&g_ledgerLock); else ReleaseSRWLockShared(&g_ledgerLock); }
};

bool secureLedger() {
    LedgerGuard guard(true);
    if (g_ledger) return true;
    void* memory = VirtualAlloc(nullptr, PAGE * 2, MEM_RESERVE | MEM_COMMIT, PAGE_READWRITE);
    if (!memory) return false;
    new (memory) LedgerSlot[SLOT_COUNT]{};
    DWORD old = 0;
    if (!VirtualProtect(memory, PAGE * 2, PAGE_READONLY, &old)) {
        VirtualFree(memory, 0, MEM_RELEASE);
        return false;
    }
    g_ledger = reinterpret_cast<LedgerSlot*>(memory);
    return true;
}

bool writeLedgerLocked(LedgerSlot* slot, uint64_t hi, uint64_t lo, float health, float maxHealth, bool used) {
    DWORD old = 0;
    if (!VirtualProtect(g_ledger, PAGE * 2, PAGE_READWRITE, &old)) return false;
    slot->hi.store(hi, std::memory_order_relaxed);
    slot->lo.store(lo, std::memory_order_relaxed);
    slot->health.store(health, std::memory_order_relaxed);
    slot->maxHealth.store(maxHealth, std::memory_order_relaxed);
    slot->used.store(used ? 1 : 0, std::memory_order_relaxed);
    DWORD ignored = 0;
    if (VirtualProtect(g_ledger, PAGE * 2, PAGE_READONLY, &ignored)) return true;
    // 只读保护恢复失败，停止使用该页，以 Java 账本为准。
    g_ledgerEnabled.store(false, std::memory_order_release);
    g_ledgerInitialized.store(false, std::memory_order_release);
    VirtualFree(g_ledger, 0, MEM_RELEASE);
    g_ledger = nullptr;
    return false;
}

size_t slotFor(uint64_t hi, uint64_t lo) {
    return static_cast<size_t>((hi ^ (lo >> 17) ^ (lo << 7)) % SLOT_COUNT);
}

LedgerSlot* findSlotLocked(uint64_t hi, uint64_t lo, size_t* outIndex = nullptr) {
    if (!g_ledger) return nullptr;
    for (size_t probe = 0; probe < SLOT_COUNT; ++probe) {
        size_t index = (slotFor(hi, lo) + probe) % SLOT_COUNT;
        LedgerSlot* slot = &g_ledger[index];
        if (!slot->used.load(std::memory_order_relaxed)) continue; // removal may leave a hole
        if (slot->hi.load(std::memory_order_relaxed) == hi
                && slot->lo.load(std::memory_order_relaxed) == lo) {
            if (outIndex) *outIndex = index;
            return slot;
        }
    }
    return nullptr;
}

bool putLedger(uint64_t hi, uint64_t lo, float health, float maxHealth) {
    if (!std::isfinite(health) || !std::isfinite(maxHealth) || health < 0 || maxHealth < 0) return false;
    LedgerGuard guard(true);
    if (!g_ledgerEnabled.load(std::memory_order_acquire) || !g_ledger) return false;
    // Reuse a vacant slot only after checking for an existing key past a deletion.
    LedgerSlot* slot = findSlotLocked(hi, lo);
    if (!slot) {
        for (size_t probe = 0; probe < SLOT_COUNT; ++probe) {
            auto* candidate = &g_ledger[(slotFor(hi, lo) + probe) % SLOT_COUNT];
            if (!candidate->used.load(std::memory_order_relaxed)) { slot = candidate; break; }
        }
    }
    return slot && writeLedgerLocked(slot, hi, lo, health, maxHealth, true);
}

std::string readClassName(jvmtiEnv* jvmti, jclass klass) {
    char* signature = nullptr;
    char* generic = nullptr;
    if (!klass || jvmti->GetClassSignature(klass, &signature, &generic) != JVMTI_ERROR_NONE) return {};
    std::string out(signature ? signature : "");
    if (signature) jvmti->Deallocate(reinterpret_cast<unsigned char*>(signature));
    if (generic) jvmti->Deallocate(reinterpret_cast<unsigned char*>(generic));
    return out;
}

void JNICALL onClassPrepare(jvmtiEnv*, JNIEnv* env, jthread, jclass klass) {
    g_classLoads.fetch_add(1, std::memory_order_relaxed);
    if (!g_classGuard.load(std::memory_order_relaxed) || !klass) return;
    std::string signature = readClassName(g_jvmti, klass);
    if (signature.size() < 2 || signature.front() != 'L' || signature.back() != ';') return;
    signature = signature.substr(1, signature.size() - 2);
    if (!shouldProtect(signature.c_str())) return;
    // ClassFileLoadHook is intentionally the final authority. This callback is
    // only a diagnostic count; it does not transform classes or hold oops.
}

void JNICALL ClassFileLoadHook(jvmtiEnv* jvmti, JNIEnv*, jclass redefined,
                               jobject, const char* name, jobject,
                               jint classDataLen, const unsigned char* classData,
                               jint* newLen, unsigned char** newData) {
    g_transforms.fetch_add(1, std::memory_order_relaxed);
    if (!g_classGuard.load(std::memory_order_acquire) || !classData || classDataLen <= 0) return;
    std::string resolved;
    if (!name && redefined) {
        resolved = readClassName(jvmti, redefined);
        if (resolved.size() > 2 && resolved.front() == 'L') {
            resolved = resolved.substr(1, resolved.size() - 2);
            name = resolved.c_str();
        }
    }
    if (!shouldProtect(name)) return;
    if (redefined != nullptr) {
        std::lock_guard<std::mutex> lock(g_redefLock);
        g_lastRedefinedClass = name;
        g_redefinitionDirty.fetch_add(1, std::memory_order_release);
    }
    // Keep the exact byte stream. We do not inject Java bytecode here: the
    // authoritative hooks are native JNI methods registered on GuardNative.
    // A redefinition is accepted only when it still carries the expected
    // structural marker of a class-loader-safe Java class. This is deliberately
    // conservative: arbitrary class file rewriting is outside this foundation.
    bool ok = classDataLen >= 8 && classData[0] == 0xCA && classData[1] == 0xFE
            && classData[2] == 0xBA && classData[3] == 0xBE;
    if (!ok && redefined) {
        g_rejections.fetch_add(1, std::memory_order_relaxed);
        std::lock_guard<std::mutex> lock(g_textLock);
        g_lastRejection = std::string(name ? name : "") + " (invalid classfile during redefinition)";
    }
}

static jint JNICALL guardAgentOnLoad(JavaVM* vm, char* options, void* reserved) {
    g_vm = vm;
    if (vm->GetEnv(reinterpret_cast<void**>(&g_jvmti), JVMTI_VERSION_1_2) != JNI_OK || !g_jvmti) {
        return JNI_ERR;
    }
    jvmtiCapabilities caps{};
    caps.can_generate_all_class_hook_events = 1;
    caps.can_get_bytecodes = 1;
    caps.can_retransform_classes = 1; // receive retransformation callbacks, never issue them
    if (g_jvmti->AddCapabilities(&caps) != JVMTI_ERROR_NONE) {
        caps.can_retransform_classes = 0;
        g_jvmti->AddCapabilities(&caps);
    }
    jvmtiEventCallbacks callbacks{};
    callbacks.ClassFileLoadHook = &ClassFileLoadHook;
    callbacks.ClassPrepare = &onClassPrepare;
    bool observing = g_jvmti->SetEventCallbacks(&callbacks, sizeof(callbacks)) == JVMTI_ERROR_NONE
            && g_jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_CLASS_FILE_LOAD_HOOK, nullptr) == JVMTI_ERROR_NONE;
    g_classGuard.store(observing, std::memory_order_release);
    g_jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_CLASS_PREPARE, nullptr);
    g_available.store(true, std::memory_order_release);
    g_ledgerInitialized.store(secureLedger(), std::memory_order_release);
    g_ledgerEnabled.store(g_ledgerInitialized.load(std::memory_order_relaxed), std::memory_order_release);
    return JNI_OK;
}

JNIEXPORT jint JNICALL Agent_OnAttach(JavaVM* vm, char* options, void* reserved) {
    return guardAgentOnLoad(vm, options, reserved);
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* reserved) {
    g_vm = vm;
    return JNI_VERSION_1_8;
}
}

extern "C" {
JNIEXPORT jint JNICALL Agent_OnLoad(JavaVM* vm, char* options, void* reserved) { return guardAgentOnLoad(vm, options, reserved); }


JNIEXPORT jboolean JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeAvailable(JNIEnv*, jclass) {
    return g_available.load(std::memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeVersionOk(JNIEnv*, jclass) {
    return g_available.load(std::memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jint JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeApiVersion(JNIEnv*, jclass) {
    return API_VERSION;
}
JNIEXPORT void JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeConfigure(JNIEnv*, jclass, jboolean ledger, jboolean cls) {
    LedgerGuard guard(false);
    g_ledgerEnabled.store(ledger && g_ledger != nullptr, std::memory_order_release);
    g_classGuard.store(cls, std::memory_order_release);
}
JNIEXPORT jboolean JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeClassGuardEnabled(JNIEnv*, jclass) {
    return g_classGuard.load(std::memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeLedgerEnabled(JNIEnv*, jclass) {
    return g_ledgerEnabled.load(std::memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeLedgerPut(JNIEnv*, jclass, jlong hi, jlong lo, jfloat health, jfloat maxHealth) {
    return putLedger(static_cast<uint64_t>(hi), static_cast<uint64_t>(lo), health, maxHealth) ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeLedgerHas(JNIEnv*, jclass, jlong hi, jlong lo) {
    LedgerGuard guard(false);
    return findSlotLocked(static_cast<uint64_t>(hi), static_cast<uint64_t>(lo)) ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jfloat JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeLedgerHealth(JNIEnv*, jclass, jlong hi, jlong lo) {
    LedgerGuard guard(false);
    LedgerSlot* slot = findSlotLocked(static_cast<uint64_t>(hi), static_cast<uint64_t>(lo));
    return slot ? slot->health.load(std::memory_order_relaxed) : 0.0f;
}
JNIEXPORT void JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeLedgerRemove(JNIEnv*, jclass, jlong hi, jlong lo) {
    LedgerGuard guard(true);
    LedgerSlot* slot = findSlotLocked(static_cast<uint64_t>(hi), static_cast<uint64_t>(lo));
    if (slot) writeLedgerLocked(slot, 0, 0, 0, 0, false);
}
JNIEXPORT jint JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeLedgerSize(JNIEnv*, jclass) {
    LedgerGuard guard(false);
    if (!g_ledger) return 0;
    jint n = 0;
    for (size_t i = 0; i < SLOT_COUNT; ++i) if (g_ledger[i].used.load(std::memory_order_relaxed)) ++n;
    return n;
}
JNIEXPORT jlong JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeClassLoadCount(JNIEnv*, jclass) {
    return g_classLoads.load(std::memory_order_relaxed);
}
JNIEXPORT jlong JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeTransformCount(JNIEnv*, jclass) {
    return g_transforms.load(std::memory_order_relaxed);
}
JNIEXPORT jlong JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeRejectedTransformCount(JNIEnv*, jclass) {
    return g_rejections.load(std::memory_order_relaxed);
}
JNIEXPORT jstring JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeLastRejection(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> lock(g_textLock);
    return utfToJstring(env, g_lastRejection);
}
JNIEXPORT jboolean JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeIntegritySnapshot(JNIEnv* env, jclass, jstring cls, jstring method, jstring descriptor) {
    if (!g_jvmti) return JNI_FALSE;
    std::string className = jstringToUtf(env, cls);
    std::string methodName = jstringToUtf(env, method);
    std::string desc = jstringToUtf(env, descriptor);
    jclass klass = env->FindClass(className.c_str());
    if (!klass) {
        env->ExceptionClear();
        std::lock_guard<std::mutex> lock(g_textLock);
        g_lastIssue = "FindClass failed: " + className;
        return JNI_FALSE;
    }
    jmethodID mid = findMethod(env, klass, methodName.c_str(), desc.c_str());
    if (!mid) {
        env->ExceptionClear();
        env->DeleteLocalRef(klass);
        std::lock_guard<std::mutex> lock(g_textLock);
        g_lastIssue = "GetMethodID failed: " + className + "#" + methodName + desc;
        return JNI_FALSE;
    }
    jint bytecodeCount = 0;
    unsigned char* bytecodes = nullptr;
    jvmtiError getBytecodesError = g_jvmti->GetBytecodes(mid, &bytecodeCount, &bytecodes);
    if (getBytecodesError != JVMTI_ERROR_NONE || !bytecodes) {
        std::lock_guard<std::mutex> lock(g_textLock);
        g_lastIssue = "GetBytecodes failed: " + className + "#" + methodName + desc + " error=" + std::to_string(static_cast<int>(getBytecodesError));
        env->DeleteLocalRef(klass);
        return JNI_FALSE;
    }
    MethodSnapshot snapshot;
    snapshot.className = className;
    snapshot.methodName = methodName;
    snapshot.descriptor = desc;
    snapshot.owner = className;
    snapshot.bytes.assign(bytecodes, bytecodes + bytecodeCount);
    snapshot.hash = fnv1a(bytecodes, static_cast<size_t>(bytecodeCount));
    g_jvmti->Deallocate(bytecodes);
    std::lock_guard<std::mutex> lock(g_snapshotLock);
    g_snapshots[className + "#" + methodName + desc] = std::move(snapshot);
    env->DeleteLocalRef(klass);
    return JNI_TRUE;
}
JNIEXPORT jboolean JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeIntegritySnapshotClass(
        JNIEnv* env, jclass, jclass klass, jstring cls, jstring method, jstring descriptor) {
    if (!g_jvmti || !klass) return JNI_FALSE;
    std::string className = jstringToUtf(env, cls);
    std::string methodName = jstringToUtf(env, method);
    std::string desc = jstringToUtf(env, descriptor);
    jmethodID mid = findMethod(env, klass, methodName.c_str(), desc.c_str());
    if (!mid) {
        env->ExceptionClear();
        std::lock_guard<std::mutex> lock(g_textLock);
        g_lastIssue = "GetMethodID failed: " + className + "#" + methodName + desc;
        return JNI_FALSE;
    }
    jint bytecodeCount = 0;
    unsigned char* bytecodes = nullptr;
    jvmtiError err = g_jvmti->GetBytecodes(mid, &bytecodeCount, &bytecodes);
    if (err != JVMTI_ERROR_NONE || !bytecodes) {
        std::lock_guard<std::mutex> lock(g_textLock);
        g_lastIssue = "GetBytecodes failed: " + className + "#" + methodName + desc
                + " error=" + std::to_string(static_cast<int>(err));
        return JNI_FALSE;
    }
    MethodSnapshot snapshot;
    snapshot.className = className;
    snapshot.methodName = methodName;
    snapshot.descriptor = desc;
    snapshot.owner = className;
    snapshot.bytes.assign(bytecodes, bytecodes + bytecodeCount);
    snapshot.hash = fnv1a(bytecodes, static_cast<size_t>(bytecodeCount));
    g_jvmti->Deallocate(bytecodes);
    std::lock_guard<std::mutex> lock(g_snapshotLock);
    g_snapshots[className + "#" + methodName + desc] = std::move(snapshot);
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeIntegrityVerifyRankClass(
        JNIEnv* env, jclass, jclass klass, jstring cls, jstring method, jstring descriptor) {
    if (!g_jvmti || !klass) return -1;
    std::string className = jstringToUtf(env, cls);
    std::string methodName = jstringToUtf(env, method);
    std::string desc = jstringToUtf(env, descriptor);
    std::string key = className + "#" + methodName + desc;
    MethodSnapshot expected;
    {
        std::lock_guard<std::mutex> lock(g_snapshotLock);
        auto it = g_snapshots.find(key);
        if (it == g_snapshots.end()) return 0;
        expected = it->second;
    }
    jmethodID mid = findMethod(env, klass, methodName.c_str(), desc.c_str());
    if (!mid) { env->ExceptionClear(); return -1; }
    jint count = 0;
    unsigned char* data = nullptr;
    jvmtiError err = g_jvmti->GetBytecodes(mid, &count, &data);
    if (err != JVMTI_ERROR_NONE || !data) return -1;
    bool same = count == static_cast<jint>(expected.bytes.size())
            && fnv1a(data, static_cast<size_t>(count)) == expected.hash
            && std::memcmp(data, expected.bytes.data(), static_cast<size_t>(count)) == 0;
    g_jvmti->Deallocate(data);
    if (!same) {
        std::lock_guard<std::mutex> lock(g_textLock);
        g_lastIssue = key + " bytecode changed";
    }
    return same ? 1 : 2;
}

JNIEXPORT jint JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeIntegrityVerifyRank(JNIEnv* env, jclass, jstring cls, jstring method, jstring descriptor) {
    if (!g_jvmti) return -1;
    std::string className = jstringToUtf(env, cls);
    std::string methodName = jstringToUtf(env, method);
    std::string desc = jstringToUtf(env, descriptor);
    std::string key = className + "#" + methodName + desc;
    MethodSnapshot expected;
    {
        std::lock_guard<std::mutex> lock(g_snapshotLock);
        auto it = g_snapshots.find(key);
        if (it == g_snapshots.end()) return 0;
        expected = it->second;
    }
    jclass klass = env->FindClass(className.c_str());
    if (!klass) { env->ExceptionClear(); return -1; }
    jmethodID mid = findMethod(env, klass, methodName.c_str(), desc.c_str());
    if (!mid) { env->ExceptionClear(); env->DeleteLocalRef(klass); return -1; }
    jint count = 0;
    unsigned char* data = nullptr;
    jvmtiError err = g_jvmti->GetBytecodes(mid, &count, &data);
    env->DeleteLocalRef(klass);
    if (err != JVMTI_ERROR_NONE || !data) return -1;
    bool same = count == static_cast<jint>(expected.bytes.size())
            && fnv1a(data, static_cast<size_t>(count)) == expected.hash
            && std::memcmp(data, expected.bytes.data(), static_cast<size_t>(count)) == 0;
    g_jvmti->Deallocate(data);
    if (!same) {
        std::lock_guard<std::mutex> lock(g_textLock);
        g_lastIssue = key + " bytecode changed";
    }
    return same ? 1 : 2;
}
JNIEXPORT jlong JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeIntegrityCount(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lock(g_snapshotLock);
    return static_cast<jlong>(g_snapshots.size());
}
JNIEXPORT jint JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeRedefinitionDirty(JNIEnv*, jclass) {
    return static_cast<jint>(g_redefinitionDirty.load(std::memory_order_acquire));
}
JNIEXPORT void JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeClearRedefinitionDirty(JNIEnv*, jclass) {
    g_redefinitionDirty.exchange(0, std::memory_order_acq_rel);
}
JNIEXPORT jint JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeTakeRedefinitionDirty(JNIEnv*, jclass) {
    return static_cast<jint>(g_redefinitionDirty.exchange(0, std::memory_order_acq_rel));
}
JNIEXPORT jstring JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeLastRedefinedClass(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> lock(g_redefLock);
    return env->NewStringUTF(g_lastRedefinedClass.c_str());
}

JNIEXPORT jstring JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeIntegrityLastIssue(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> lock(g_textLock);
    return utfToJstring(env, g_lastIssue);
}

// L4: strictly bounded instance probing. Static maps are handled by the Java store probes.
namespace {
using Clock = std::chrono::steady_clock;
constexpr int MAX_OBJECTS = 8, MAX_DEPTH = 2, MAX_FIELDS = 96, MAX_CANDIDATES = 8;
struct RateEntry { jweak target; Clock::time_point time; };
RateEntry rates[256]{};
std::mutex rateMutex;

bool clearFailure(JNIEnv* env) {
    if (!env->ExceptionCheck()) return false;
    env->ExceptionClear();
    return true;
}

bool probeRateAllow(JNIEnv* env, jobject target) {
    std::lock_guard<std::mutex> lock(rateMutex);
    auto now = Clock::now();
    RateEntry* free = nullptr;
    for (auto& entry : rates) {
        if (!entry.target || now - entry.time >= std::chrono::seconds(1)
                || env->IsSameObject(entry.target, nullptr)) {
            if (!free) free = &entry;
        } else if (env->IsSameObject(entry.target, target)) {
            return false;
        }
    }
    // A burst of distinct entities must not evict an unexpired entry.
    if (!free) return false;
    jweak weak = env->NewWeakGlobalRef(target);
    if (clearFailure(env) || !weak) return false;
    if (free->target) env->DeleteWeakGlobalRef(free->target);
    *free = {weak, now};
    return true;
}

struct FieldList {
    jfieldID* ids = nullptr;
    ~FieldList() { if (ids) g_jvmti->Deallocate(reinterpret_cast<unsigned char*>(ids)); }
};

struct HealthProbe {
    JNIEnv* env;
    jobject root;
    jmethodID getter;
    float before;
    float desired;
    Clock::time_point deadline;
    struct Node { jobject object; int depth; };
    Node nodes[MAX_OBJECTS]{};
    int count = 1, remaining = MAX_FIELDS, trials = MAX_CANDIDATES;

    bool linked(jobject object, jfieldID id, bool wide, double old) {
        if (!std::isfinite(old) || std::abs(old - before) > 0.001 || trials <= 0) return false;
        --trials;
        auto write = [&](double value) {
            if (wide) env->SetDoubleField(object, id, value);
            else env->SetFloatField(object, id, static_cast<jfloat>(value));
            return !clearFailure(env);
        };
        auto matches = [&](float expected) {
            float observed = env->CallFloatMethod(root, getter);
            return !clearFailure(env) && std::isfinite(observed) && observed == expected;
        };
        // Keep a probe positive even when the requested hit would be lethal.
        float test = before - std::min(before * 0.125f, std::max(0.015625f, before * 0.00001f));
        if (!(test > 0 && test < before)) return false;
        bool tracks = write(test) && matches(test);
        if (!write(old) || !tracks || !matches(before) || Clock::now() >= deadline) return false;
        if (write(desired) && matches(desired)) return true;
        write(old);
        return false;
    }

    void enqueue(jobject value, int depth) {
        if (!value) return;
        for (int i = 0; i < count; ++i) {
            if (env->IsSameObject(value, nodes[i].object)) {
                env->DeleteLocalRef(value);
                return;
            }
        }
        nodes[count++] = {value, depth};
    }

    bool run() {
        nodes[0] = {root, 0};
        for (int i = 0; i < count && remaining > 0 && trials > 0; ++i) {
            auto node = nodes[i];
            jclass type = env->GetObjectClass(node.object);
            if (clearFailure(env) || !type) return false;
            for (int base = 0; type && base < 4 && remaining > 0; ++base) {
                if (Clock::now() >= deadline) return false;
                std::string owner = readClassName(g_jvmti, type);
                if (owner.empty() || owner.rfind("Ljava/", 0) == 0 || owner.rfind("Lnet/minecraft/", 0) == 0) break;
                const auto prefix = owner.substr(0, owner.find_last_of('/') + 1);
                jint fields = 0;
                FieldList list;
                if (g_jvmti->GetClassFields(type, &fields, &list.ids) != JVMTI_ERROR_NONE) return false;
                for (int k = 0; k < fields && remaining > 0 && trials > 0; ++k) {
                    if (Clock::now() >= deadline) return false;
                    --remaining;
                    jfieldID id = list.ids[k];
                    jint flags = 0;
                    if (g_jvmti->GetFieldModifiers(type, id, &flags) != JVMTI_ERROR_NONE
                            || (flags & (0x0008 | 0x1000))) continue; // static, synthetic
                    char* raw = nullptr;
                    if (g_jvmti->GetFieldName(type, id, nullptr, &raw, nullptr) != JVMTI_ERROR_NONE || !raw) continue;
                    std::string sig(raw);
                    g_jvmti->Deallocate(reinterpret_cast<unsigned char*>(raw));
                    if ((sig == "F" || sig == "D") && !(flags & 0x0010)) {
                        double old = sig == "D" ? env->GetDoubleField(node.object, id)
                                                : env->GetFloatField(node.object, id);
                        if (!clearFailure(env) && linked(node.object, id, sig == "D", old)) return true;
                    } else if (count < MAX_OBJECTS && node.depth < MAX_DEPTH && (flags & 0x0002)
                            && sig.front() == 'L' && !prefix.empty() && sig.rfind(prefix, 0) == 0) {
                        // Only private same-package wrappers. Never follow a world, collection or arbitrary heap edge.
                        jobject value = env->GetObjectField(node.object, id);
                        if (!clearFailure(env)) enqueue(value, node.depth + 1);
                    }
                }
                jclass parent = env->GetSuperclass(type);
                env->DeleteLocalRef(type);
                type = parent;
            }
            if (type) env->DeleteLocalRef(type);
        }
        return false;
    }
};

bool objectProbeWriteImpl(JNIEnv* env, jobject target, float amount) {
    auto deadline = Clock::now() + std::chrono::milliseconds(4);
    jclass type = env->GetObjectClass(target);
    if (clearFailure(env) || !type) return false;
    jmethodID getter = env->GetMethodID(type, "getHealth", "()F");
    if (!getter) {
        env->ExceptionClear();
        getter = env->GetMethodID(type, "m_21223_", "()F");
    }
    if (clearFailure(env) || !getter) return false;
    float before = env->CallFloatMethod(target, getter);
    if (clearFailure(env) || !(before > 0) || !std::isfinite(before)) return false;
    float desired = std::max(0.0f, before - amount);
    if (!(desired < before)) return false;
    HealthProbe probe{env, target, getter, before, desired, deadline};
    return probe.run();
}
} // namespace

JNIEXPORT jboolean JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeObjectProbeAvailable(JNIEnv*, jclass) {
    return g_available.load(std::memory_order_acquire) && g_jvmti != nullptr ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeObjectProbeWrite(
        JNIEnv* env, jclass, jobject target, jfloat amount) {
    if (!g_available.load(std::memory_order_acquire) || env == nullptr || target == nullptr) return JNI_FALSE;
    if (!g_jvmti || !std::isfinite(amount) || amount <= 0 || !probeRateAllow(env, target)) return JNI_FALSE;
    if (env->PushLocalFrame(48) < 0) { env->ExceptionClear(); return JNI_FALSE; }
    bool ok = false;
    try { ok = objectProbeWriteImpl(env, target, amount); } catch (...) { ok = false; }
    clearFailure(env);
    env->PopLocalFrame(nullptr);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeLedgerReadonlyReverse(
        JNIEnv* env, jclass, jlong hi, jlong lo, jfloatArray outHealth) {
    if (env == nullptr || outHealth == nullptr) return 0;
    LedgerGuard guard(false);
    if (!g_ledger || !g_ledgerEnabled.load(std::memory_order_acquire)) return 0;
    LedgerSlot* slot = findSlotLocked(static_cast<uint64_t>(hi), static_cast<uint64_t>(lo));
    if (slot == nullptr || !slot->used.load(std::memory_order_relaxed)) return 0;
    jfloat value = slot->health.load(std::memory_order_relaxed);
    if (env->GetArrayLength(outHealth) < 1) return 0;
    env->SetFloatArrayRegion(outHealth, 0, 1, &value);
    return 1;
}

JNIEXPORT jboolean JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeLedgerReadonlyAllocate(JNIEnv*, jclass) {
    // 主权威模式下由 Java 侧触发分配（与 secureLedger 同一把 SRW 锁），fail-open。
    bool ok = secureLedger();
    if (ok) g_ledgerInitialized.store(true, std::memory_order_release);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_enchantmentSkill_nativeguard_GuardNative_nativeLedgerReadonlyFree(JNIEnv*, jclass) {
    // 不释放只读页（进程生命周期内保留，避免 Java 侧仍在读）；仅作接口占位。
}
}