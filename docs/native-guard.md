# 可选 Windows x64 原生守卫

适用于 Forge 1.20.1。Java 入口为 `com.enchantmentSkill.nativeguard.GuardNative`，DLL 在 `native/guard/malice_guard.dll` 独立交付。默认 Mod JAR 不内嵌也不自动加载 DLL。未指定 Agent 参数时 `available()` 返回 false，Java 路径继续工作。传入不存在、位数不符或损坏的 DLL 可能导致 JVM 启动失败。

## 构建与独立验证

在已初始化 MSVC x64 环境的 Developer PowerShell 中，从仓库根目录执行。示例使用本机 JDK 17。编译输出先放在 build 下，独测成功后再更新部署副本。替换前关闭使用该 DLL 的 JVM。

```powershell
$env:JAVA_HOME = 'C:\Users\26296\.jdks\jbr-17.0.14'
$jdk = $env:JAVA_HOME
New-Item -ItemType Directory -Force build/native-guard/classes | Out-Null
& "$jdk\bin\javac.exe" -encoding UTF-8 -h native/guard/include -d build/native-guard/classes src/main/java/com/enchantmentSkill/nativeguard/GuardNative.java
if ($LASTEXITCODE) { throw 'JNI header generation failed' }
cl.exe /nologo /utf-8 /LD /O2 /std:c++17 /EHsc "/I$jdk\include" "/I$jdk\include\win32" native/guard/src/malice_guard.cpp /Fo:build/native-guard/malice_guard.obj /Fe:build/native-guard/malice_guard.dll
if ($LASTEXITCODE) { throw 'DLL build failed' }
.\native\guard\test\smoke.ps1 -Jdk $jdk -Agent build/native-guard/malice_guard.dll
Copy-Item -LiteralPath build/native-guard/malice_guard.dll -Destination native/guard/malice_guard.dll -Force
Get-FileHash -Algorithm SHA256 -LiteralPath native/guard/malice_guard.dll
```

单独复测已部署副本可用 `.\native\guard\test\smoke.ps1 -Jdk $env:JAVA_HOME`。该脚本在 `build/native-guard/verification` 构建独立测试程序，先验证无 Agent 降级，再用 `-Xcheck:jni`、分层编译、原生 Agent 和仅针对测试夹具的 Java Agent 验证以下输出。

```text
available=false diagnostics=DISABLED
SMOKE_DONE
available=true diagnostics=DISABLED
ledger capacity=256 recycled=true concurrentErrors=0 finalSize=0
probe depth=2 rate=true rollback=true exceptionRollback=true mapped=true
warmRank=1 retransformRank=1 dirty=1 driftRank=2 cleared=true recovered=true
SMOKE_DONE
```

## Forge 验证

```powershell
.\gradlew.bat runGameTestServer --offline --console=plain -PguardSmoke "-PguardAgent=native/guard/malice_guard.dll" -PguardCompilation -I native/guard/test/forge/init.gradle
.\gradlew.bat runClient --offline --console=plain -PguardSmoke "-PguardAgent=native/guard/malice_guard.dll"
.\gradlew.bat runServer --offline --console=plain -PguardSmoke "-PguardAgent=native/guard/malice_guard.dll"
```

三条命令分别运行。GameTest 夹具只在显式传入 init 脚本并单独运行该任务时加入。`-PguardSmoke` 使用 `build/guard-smoke` 作为临时目录，执行 clean 会删除该目录。`-PguardAgent` 把路径解析为绝对路径并作为游戏 JVM 参数传入。在其他启动器中使用 `-agentpath:F:\admx\newFile\Extend_enchantment\native\guard\malice_guard.dll`。专用服首次启动会要求服主自行处理 EULA。

## 能力与限制

- L4 账本以 SRWLOCK 管理最多 256 个 UUID 槽。正常只读，在独占锁内切换写权限，写完恢复只读。服务端 tick END 对比隐藏和显示血量，尾杀期间保留专用显示。超出容量的实体继续 Java 路径。
- L4 完整性检查使用 JVMTI ClassFileLoadHook 和 GetBytecodes。首次服务端 tick 对七个已完成 Mixin 转换的方法建立快照。重定义通知触发复核，字节码漂移才进入保护状态。JIT 编译本身不会改变比较基准。
- L4 探针使用 JVMTI GetClassFields 和 JNI 访问目标实例及最多两跳的私有包装，限八个对象、96 个字段、八个候选、4 ms 协作式预算。Java 每实体间隔至少 20 tick，原生弱引用表另限每秒一次。可写 float 和 double 字段必须通过微扰与读数还原验证。没有全堆扫描，Java getter 的其他副作用无法由字段回滚撤销。
- L5 只有默认关闭的只读诊断契约，JDK 17 和 21 也没有实际 HotSpot 私有结构检查。L6 的哈希、参数白名单、日志和崩溃转储由进程外部署方负责。

完整的层级定义见 [AttackAndDefend §2](AttackAndDefend.md)，真实世界验收清单见 §10，Watchdog 约定见 §11。
