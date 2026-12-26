# Malice Guard

Optional Windows x64 JVMTI agent for Malice Enhanced. The default mod JAR contains only the Java bridge. Start the game JVM with `-agentpath:<absolute-path>\malice_guard.dll` to opt in. Omit the argument for Java-only operation.

The agent maintains a locked, read-only health ledger for up to 256 UUIDs, checks method bytecodes after redefinition and supports bounded per-entity field probes. HotSpot private structures and machine code are outside its scope.

See [build and smoke tests](../../docs/native-guard.md) for MSVC, JDK and Forge commands. [Attack and defense](../../docs/AttackAndDefend.md) describes fallback behavior, verification status and the external Watchdog contract.
