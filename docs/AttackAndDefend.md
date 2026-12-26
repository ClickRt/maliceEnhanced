# 攻击与防御：点名代码清除后的当前状态

本文描述当前工作树的真实状态（2026-12-24 复核）。历史改造过程（Legacy 适配器收口 → 标签化 → 彻底清除）见文末折叠附录；**附录中的开关、文件名与结论均已过时，只作追溯用**。

- 适用版本：Minecraft 1.20.1 / Forge 47.4.10 / Java 17（开发构建用 JDK 21 亦可）。
- 文中行号为复核时的近似位置，以仓库代码为准。
- 验证状态一律区分「本会话实测」「文档记录（前轮会话声称，本会话未复跑）」「未验证」。

## 1. 结论摘要

**针对外部模组的攻击/防御点名代码已清除。** 全树扫描（`com.mega.*`、`com.k1sak1.*`、`com.starfantasy.*`、`flashfur.*`、`com.nakuring.*`、`jerotesvillage`、`avaritia`、`cataclysm`、`omnimobs`、`revelationfix`、`allTitlesApostle`、`apostle/apollyon` 类名与字段名、旧实体 ID 名单）在攻防主干中零命中。剩余第三方引用全部属于：

1. **规格豁免项**（仆从排除、法杖基类、属性联动、原版末影龙）；
2. **功能集成**（Goety 仪式、Iron's Spellbooks 法术 API，按 modid 门控或公开 API）；
3. **一个线程安全修复 Mixin**（`GoetyTeleportRandomMixin`，点名 Apostle 但非攻防对抗，见 §6）。

## 1.5 武器反击泛化通道（2026-12-24 本轮新增，已实机验证）

**问题**：灵魂武器此前对一类「代理实体 + 非 Entity 控制器」Boss 完全打不动——代理 `getHealth()=Infinity`、`hurt()` 恒 false，本体不继承 Entity、无血量，由受保护 static List 管理存续，每 tick 重建代理。现有攻击链全部基于有限 `getHealth()`，在所有 `Float.isFinite` 守卫处被拒。

**新增 `com/enchantmentSkill/health/ProxyControllerProbe.java`**（全泛化，零第三方类名）：
1. 识别代理：服务端非玩家 LivingEntity 且 `getHealth()` 非有限。
2. 找控制器：扫代理实例字段，取「非 MC 类型、声明无参 `public boolean exists()` 或返回 `Vec3` 的 `pos/getPos`」的对象，优先反向引用代理者。
3. 找管理列表：扫控制器所在 jar 的 static List 字段，取 `contains(控制器)` 命中者。
4. 消亡：该 List 的 `remove` 带调用栈校验，改用 **Unsafe 直写 `ArrayList.elementData`/`size`** 移除元素（不经过 `remove()`），回读 `exists()` 变 false。
5. 死亡演出（不瞬间消失）：消亡时**保留本体在管理列表约 20 tick**（巨大模型继续渲染，不瞬间消失），同时解除本体 target（只清 target 字段、保留 proxy 引用，否则本体会重建代理）、关 BossBar、消亡瞬间放爆炸粒子+音效。代理侧手动驱动 `deathTime`（1.20.1 `isDeadOrDying()` 只读 `getHealth()<=0`，代理恒 Infinity 无法自行死亡），经 `S2CProxyDeathPack` 同步客户端，代理渲染器播放倒地旋转。到期（20 tick）由既有 `WitherTitleEventHandler` tick 调 `tickPendingDeaths` 抠管理列表 + `setRemoved(KILLED)` 清代理（不新增订阅）。重复攻击经 `PENDING_DEATH` 去重，不重复触发。红闪 overlay 因 `isDeadOrDying()` 恒假不触发（原版读 health 硬限制）。
6. **关 BossBar**：`BossEvent` 独立于实体/列表存续，抠列表不会自动关血条（对方正常 `remove()` 里手动 `setVisible(false)+removeAllPlayers`，绕过 `remove()` 就漏了）。消亡后泛化扫控制器的 `ServerBossEvent` 字段，`setVisible(false)+removeAllPlayers()`。
7. **看门狗与重试**：管理列表引用在触发时缓存（`PENDING_LIST`），到期直接抠，避免重新扫描 `locationOf` 失败；若到期抠本体失败，清 pending 解锁，让下一次攻击重新触发完整消亡（不永久无敌）；演出超 5 倍时长强制收尾。演出期间每 tick `calmController` 清 target + 清零技能计时，压制重型技能避免卡服/继续攻击。到期/失败均有日志（`expiry removedBody=…`）。`tickPendingDeaths` 挂在 `WitherTitleEventHandler.onServerTick` END 阶段**最前**并包 try/catch，同时挂在 `WitherGuard.onServerTickUndefinedHealthGuard` 循环外。
   - **重要：某些 Boss 会吞掉 `ServerTickEvent`**——它继承 Forge `EventBus` 并替换 `MinecraftForge.EVENT_BUS`，`post()` 对 `ServerTickEvent` 直接 `return false`（不 `super.post`），任何监听器都收不到。因此**不能依赖 tick 事件驱动清理**，也不要去劫持/抢回总线（那会连带停掉对方的本体 tick 与渲染）。
   - 解法：独立 **daemon 定时器**（`proxy-controller-death-watchdog`，50ms）在 watchdog 线程直接推进/收尾（只做 Unsafe 写 + 反射），实体移除与发包投递回 server 线程。**到期判定改用真实时间 `System.nanoTime()`**（`DEATH_MS=1000`），与 gameTime 跳变、事件总线都解耦。不新增 `@SubscribeEvent`。
8. **清除剑集成**：`EntityPurgeSwordItem.deepPurge` 对非有限血量代理先走 `tryBanish` + `forceFinish`（即时清除本体+代理），不再只清代理留本体。
9. fail-open：任何一步失败静默返回 false，交回原链路。

**接入点**：`SoulSwordEventHandler.tryDirectWriteDamage(...)` 方法体最开头，`!Float.isFinite(target.getHealth())` 时先试 `tryBanish`（3 行）。

**配套修复 `StaticHealthStoreProbe.pathFromUrl` 与 `ProxyControllerProbe.pathFromUrl` 的 Forge `union:` URL 解析**：原实现把 `union:/F:/...jar%23203!/` 解析成含 `%23203!/` 的非法路径返回 null，导致探针取不到 omnimobs jar、静态真血表写不进。修复后正确提取 jar 磁盘路径（去 `%23` 后缀 + URL 解码）。

**实机验证**（32 模组 pack，独立客户端 run.py，夹具 `counter_trial.jar` 仅测试用、不进正式 JAR）：

| 目标 | 改前 | 改后 |
| --- | --- | --- |
| 普通 Flashfur（真血 750，HealthManager 静态表） | 40 次攻击真血恒 750（union: bug 致静态表写不进） | **第一击 `[static-store] Flashfur 750.0 -> 0.0 via 2 map(s)`，trueHp=0 alive=false** |
| Metapotent（代理 Infinity + 非 Entity 本体） | proxyHp=Infinity、bodyExists=true，完全打不动 | **第一击 `banished controller`，bodyExists=false、proxyAlive=false、barVisible=false** |

证据日志：`.gradle/soul-shield-trial/pack/normalAfter.log`、`metaFinal.log`。正式 JAR 审计：523 条目、DLL=0、测试类=0、`ProxyControllerProbe` 零第三方类名、无新增 `@SubscribeEvent`。

**已知边界**：本体消亡后代理以 `setRemoved(KILLED)` 清除；若某代理重写 `setRemoved` 为空则可能残留无限血空壳（无害，本体已死不再重建/攻击）。对象探针仅处理非有限血量代理，有限血量目标仍走原 StaticHealthStore/Opaque/Shadow 链。

与上一版文档（§11/§12 时期）相比的关键差异：

| 项 | 上一版文档声称 | 当前实际 |
| --- | --- | --- |
| 兼容开关 | 七个旧键 + `generic_guards` | **仅 `generic_guards`**（默认 true） |
| 旧目标标签 | 六个 `entity_types` 标签（`piercing_hit` 等） | **已删除**；仅存仪式献祭标签与原版箭标签 |
| `LegacyModCompatAdapter` / `LegacyAttackPolicy` / `BoundProjectionGuard` / `StarFantasyHadesBan` | 存在（收口层/退路） | **已删除** |
| `gradle/legacy-bindings.properties` / 编译期常量类 | 存在 | **已删除** |
| OmniMobs 7 Mixin、Apostle  barrier/teleport Mixin、StarFantasy 3 Mixin、EnhancedBossBars、HealthDeltaBlock、HaloEvents、CommonConfigWhitelist、PlayerTickrateBlockKeep、SoulSwordAttributeKeep、TimeStopUtils、BlackHole×2、IronSpellCastInterrupt、LivingEntityPreHurt、ApostleMixin | 部分保留 | **全部删除** |
| Mixin 数量 | 62 登记 / 64 类（含 2 孤儿） | **43 登记（34 通用 + 9 客户端）/ 44 文件（含插件），0 孤儿** |
| `SoftDependsMixinPlugin` | 13 项门控 + SEHelper 热移除 | **仅 3 个 Goety Mixin 按 modid 门控**，无热移除 |
| 完整性快照 | `WitherGuard.CORE_SNAPSHOT_TARGETS` 字符串数组 | **`IntegrityMonitor` + Class 版接口，7 个方法**（含 `getHealth`/`die`/`tickUndefinedFinalSkill`/`setHiddenHp`） |
| 实体存在性巡检 | 只诊断 | **真实修复**（section/可见索引补回、彻底离表才 `addFreshEntity`） |
| 客户端一致性 | 只诊断 | **清除破坏性 removalReason**（服务端正式移除包放行） |
| GameTest | 5 项 | **7 项**（新增 `SoulShieldOffsetGameTest` 2 项，2026-12-24） |
| 铁魔法开发依赖 | 3.16.4 | **3.16.2**（`libs/irons_spellbooks-1.20.1-3.16.2.jar`） |

## 2. L1~L6 分层（当前形态）

| 层级 | 当前职责 | 典型文件 | 默认状态 |
| --- | --- | --- | --- |
| **L1** 游戏事件/API | 行为判据（应伤害 vs 实际掉血、护甲公式解释、连续零伤）、 Forge 事件、属性/注册名查表、每 tick 20 点预算与 30 tick 受击窗口 | `BehaviorUpgradeChain`、`LimitBreakPursuit`、`SoulSwordEventHandler`、`WitherTitleHelper`、`SoulArmorEvents` | 常开 |
| **L2** Mixin | 43 个登记 Mixin 全部打在**原版类**上（除 3 个 Goety 集成 + 1 个 Apostle 线程修复，均 modid 门控/`require=0`） | `com/enchantmentSkill/mixin/*`、`malice_enhanced.mixins.json`、`SoftDependsMixinPlugin` | 常开；缺目标自动跳过 |
| **L3** 运行期结构探测 | 同步槽覆写特征（`HealthStorageTraits`）、父实体关系（`EntityRelations`）、受击闸/限伤形状（`HurtGate`）、静态表/不透明存储探针、运行期 ASM 写桥 | `StaticHealthStoreProbe`、`OpaqueHealthStore`、`PrivilegedMapPut`、`ShadowHealthChannel`、`HealthDeltaBridge`、`CapabilityHealthStore` | 常开；只信回读，失败降级 |
| **L4** Java Agent/JVMTI/JNI | 可选 x64 DLL：SRWLOCK 只读页账本（256 UUID 槽）、`ClassFileLoadHook` 重定义告警、7 方法字节码指纹、两跳对象探针 | `native/guard/*`、`GuardNative`、`IntegrityMonitor`、`NativeObjectProbe`、`WitherGuard` | **不自动加载**；无 `-agentpath` 时 `available()==false`，fail-open |
| **L5** HotSpot/JIT | 仅只读诊断契约：`GuardNative.hotSpotDiagnostic()` 默认 `DISABLED`；显式开启后 JDK 17/21 返回 `UNAVAILABLE`，其他主版本 `UNSUPPORTED_JDK`。不解析私有布局、不改 `Method*`/code cache | `GuardNative.DiagnosticStatus` | 预留、默认关闭 |
| **L6** OS/进程外 | 仅部署契约：DLL SHA-256 基线、启动参数白名单、Watchdog 留证。无驱动/内核/跨进程注入 | §10 | 文档契约 |

## 3. 攻击侧：点名项 → 当前实现

| 原始点名项 | 当前实现 | 层级 | 退路/边界 | 验证状态 |
| --- | --- | --- | --- | --- |
| `BYPASS_DAMAGE_ENTITIES`（`cataclysm:the_leviathan`、`goety:damned`）、`LEVIATHAN_TYPE` | **已删除**。统一走 `tryDirectWriteDamage` → `BehaviorUpgradeChain.pursueIfClamped`（护甲公式解释 + 差额升级链） | L1/L3/L4 | 无名单；探针失败交回 `LimitBreakPursuit` | 本会话源码核对 + 离线构建；联动未验证 |
| `DIRECT_KILL_ENTITIES`（`jerotesvillage:variant_zsiein`） | **已删除**。影子血目标走 `ShadowHealthChannel.zero` + `finishShadowKill`（通用形状判定，不认 ID） | L1/L3 | capability 血不走一次性击杀，按量扣除 | 同上 |
| `REMOVE_ON_ATTACK_ENTITIES`（`goety:fire_tornado`、`goety:obsidian_monolith`）、`FIRE_TORNADO_TYPE` | **已删除** | — | — | 全树零命中 |
| `avaritia:infinity_*` 无尽套、`INFINITY_ARMOR` | **已删除**。`BehaviorUpgradeChain.explainedByArmor` 用 `CombatRules.getDamageAfterAbsorb(intended, armor, toughness)` 判断掉血是否已被普通护甲解释；连续零伤（同攻击者、40 tick 内、不同 tick）才升级 | L1 | 不创建第三方伤害源 | 同上 |
| `DevourerSegmentEntity`/`DevourerHeadEntity`/`resolveHead` | `SoulHit.resolveTarget` 一行委托 `EntityRelations.hitTarget`：`PartEntity.getParent()` 优先 → 方法/字段形状（`resolveHead`/`getParentEntity`/`parentEntity`/`head`…）→ 同包或 `getParts()` 反查确认，最多 2 跳 | L1/L3 | 无法确认返回原目标 | 同上 |
| `StarFantasyHadesBan`、`HadesEntity`、`ApollyonEntity`、`isApollyonForm`、`apollyonSoulDamage` | **整类删除**（含 3 个 StarFantasy Mixin）。不再有封禁/投影守卫 | — | — | 全树零命中 |
| `ApostleMixin`、`LivingEntityPreHurtMixin`、`APOLLYON_HURT_LIMIT`、`goetyrevelation_stub` | **已删除**。限伤上限 `WitherTitleHelper.getTargetDamageLimit`：玩家灵魂之心 20 / 玩家护盾值 / 自家凋灵配置，其余按方法/字段形状（`getMaxDamagePerTick`/`getDamageCap`/`maxDamageTaken`…）读取，读不到返回 `+∞` 由行为比对兜底 | L1/L3 | 不读第三方配置对象 | 同上 |
| `contains("apostle")`、`SpecialInvulnerabilityState`、`moddedInvul`/`obsidianInvul`/`customInvulnerableTime`/`allTitlesApostle_1_20_1$*`/`revelaionfix$*` | **旧名单全部删除**。`clearBossInvulnFrames` 一行 → `StaticHealthStoreProbe.releaseHurtGate` → `HurtGate.release`：按语义形状扫描实例 int 计时字段（`invul`/`iframe`/`hurttime`/`*hitcooldown`/`*hurtcooldown`，排除 skill/charge/attack/cast/phase）与单 int setter；嵌套攻击先存全部原值，`undo` 列表恢复 | L3 | 写入无效回滚；无 getter 的 setter 跳过 | 同上 |
| `UomWither$UomEntityData`、`EntityASMUtil`、`FE_GET_HEALTH_DATA`、`LivingEntityEC`、`EntityActuallyHurt`、`AbstractNamelessOne`、`DamageCapManager` | **全部删除**。`HealthStorageTraits.customDataWriter` 缓存「`SynchedEntityData` 子类是否覆写 `set`（含 SRG 名）」特征；`ShadowHealthChannel`/`HealthDeltaBridge` 据此选通道，读写后回读验证 | L3/L4 | 不识别具体实体类；失败回落本地 delta/通用直写 | 同上 |
| `ATAHelper2.hasOdamane` | **已删除** | — | — | 全树零命中 |
| `codger`/`crone` 等类型字符串 | `CustomModEventHandler` 按 `MobType.UNDEAD`/`ARTHROPOD` 分类（亡灵杀手/节肢杀手） | L1 | 尊重实体声明 | 源码核对 |
| `SoulStaffItem` 对 RevelationFix `ModAttributes` 的直接引用 | 按注册名查 `ForgeRegistries.ATTRIBUTES`（`goety_revelation:<path>`）+ `ModList.isLoaded("revelationfix")` 门控 | L1 | 未加载/属性不存在返回空 | 源码核对 |

### 3.1 行为升级链（`weapon/BehaviorUpgradeChain.java`）

- 入口：`SoulSwordItem.onLeftClickEntity` / `fireAOE` / `SoulSwordEventHandler.applyWeaponSoulDamageWithLimitBreak`。
- 判据：
  - `actual >= intended * 0.5` 或 `explainedByArmor`（原版护甲/韧性公式足以解释掉血）→ 不升级；
  - `actual <= 0` → 记录 `Miss(attacker, tick)`；**同一攻击者在 40 tick 内的不同 tick 再次零伤**才认定被夹（单次零伤视为无敌帧，放弃）；
  - 玩家、自家未定义凋灵、`LimitBreakPursuit.isDelivering()` 重入 → 不走此链。
- 升级顺序：`StaticHealthStoreProbe.write` → `OpaqueHealthStore.apply` → `HealthDeltaBridge.applyDamageVerified` → `NativeObjectProbe.probeAndWrite`（L4，无 Agent 直接 false）→ `LimitBreakPursuit.resolve`（只补差额，`bonus=0`）。
- `LimitBreakPursuit`：`MIN_INTENDED=2.0F`、`REMAINING_EPSILON=0.5F`、`MAX_ATTEMPTS=3`；`landed<=0.5` 视为未破防不追；`ServerTickEvent.START` 重试未完成项。

## 4. 防御侧：点名项 → 当前实现

| 原始点名项 | 当前实现 | 层级 | 边界 | 验证状态 |
| --- | --- | --- | --- | --- |
| OmniMobs 7 Mixin（InvulnGuard/HealthDeltaGuard/RemovalChoke/DeadQueue/EntityRemover/DespawnPacket/SetPosPacket） | **全部删除**，替换为打在原版类上的通用守卫（见 §4.1） | L2/L3 | `generic_guards` + 自身移除白名单 | 本会话源码核对 + 离线构建；GameTest 记录见 §9 |
| `FlashfurInvulnerabilityDetection`、`GetHealthModifyUtil`、`EntityRemovalUtil`、`RemoveDeadEntities`、`EntityRemover`、`S2CSyncDespawn`、`S2CSyncSetPos` | 同上，类名零残留 | — | — | 全树零命中 |
| `ApostleBarrierRemoveGuardMixin`、`ApostleTeleportThreadSafeMixin` | **删除**。死亡计时保护由通用 `EntityMixin.remove` + `EntityRemovalCallbackGuardMixin.onRemove` 覆盖；传送线程修复保留为 `GoetyTeleportRandomMixin`（§6） | L2 | modid 门控 | 源码核对 |
| `StarFantasyHadesEntityMixin`/`RespawnMixin`/`SEHelperCompatMixin`、SEHelper 热移除 | **全部删除**；`SoftDependsMixinPlugin` 不再有 `neutralizeStarFantasyGoetyMixin` | — | — | 全树零命中 |
| `EnhancedBossBarsUndefinedGuardMixin`（`com.nakuring.*`） | **删除**。未定义凋灵血条由自家 `UndefinedWitherBossBar` 渲染 | L1 | — | 源码核对 |
| `HealthDeltaBlockMixin`、`HaloEventsMixin`、`CommonConfigWhitelistMixin`、`PlayerTickrateBlockKeepMixin`、`SoulSwordAttributeKeepMixin`、`TimeStopUtilsMixin` | **全部删除** | — | — | 全树零命中 |
| `isDoomArrowSource`（`revelationfix:doom_arrow`） | **删除**。伤害来源不再按注册 key 豁免 | L1 | — | 全树零命中 |
| `SoulSwordSpellProtectionMixin`（原 Apostle 目标） | 改为 `@Mixin(Entity.class)`，只保护自家 `SoulBowArrow.blocksExternalClear` | L2 | 仅本模组箭 | 源码核对 |
| 玩家格挡/复活无敌/直写回滚 | `SOUL_HURT_DEFEND` 窗口 + `restoreUnexplainedHealth` 每 tick 快照回滚 + `SoulShieldHealthCapMixin`（HEAD+cancel，伤害先落盾）+ `SoulShieldHealthPostMixin` + `SoulShieldEffectiveHealthMixin`（见 §5） | L1/L2/L3 | 仅玩家/窗口内 | 源码核对；GameTest 2 项（记录） |
| 治疗拦截/压制 | `LivingHealEvent` 负治疗 + 窗口拦截；`markSoulSwordHealSuppression` 按 UUID | L1 | — | 源码核对 |
| 外部 delta 注入（`EntityASMUtil`/`GetHealthModifyUtil`/`LivingEntityEC.isDead`） | 兼容桥删除；`LivingEntityHealthDeltaMixin` + `HealthDeltaBridge` 本地 delta + 回读；native 账本反向校验兜底 | L2/L3/L4 | 无 Agent 走 Java | 源码核对 |

### 4.1 通用守卫（替代 OmniMobs 七道护栏）

全部打在**原版类**上，不认任何第三方类名：

| Mixin / 类 | 目标 | 作用 |
| --- | --- | --- |
| `EntityMixin` | `Entity.remove` / `setPosRaw` | 拦截未定义凋灵破坏性 remove；源头拒绝非法坐标（`>3e7`/非有限/`y>1e4`），小位移放行、瞬移判来源 |
| `EntityRemovalCallbackGuardMixin` | `PersistentEntitySectionManager$Callback.onRemove` / `onMove` | 掐掉「反射直写 removalReason + 手动 onRemove」的幽灵实体路径；位移回调在区块系统处理前写回安全位置 |
| `ChunkTicketGuardMixin` | 区块票据 | 世界边界（±3000 万格）以外一律不下票据，防 1e9 坐标 worldgen 崩服 |
| `ClientRemovalPacketMixin` | `ClientPacketListener` | 区分服务端正式移除/同 ID 替换与本地破坏性移除；网络线程不读世界 |
| `ClientLevelRemoveEntityMixin` | `ClientLevel.removeEntity` | 同 id 替换放行，普通 removeEntity 不代表服务端指令 |
| `ClientSectionEvictGuardMixin` | 客户端 section 驱逐 | 防本地破坏性摘除 |
| `WitherGuardGeneric.fenceExtremePosition` | 服务端 tick START | 非法坐标/单 tick 位移 `>4e6` → 拉回上一合法位置或 `getSafePos`；自身尾杀/非破坏性移除放行 |
| `WitherGuardGeneric.checkEntityPresence` | 服务端 tick END | **真实修复**：查 UUID/数字 ID 双索引 + `PersistentEntitySectionManager`（SRG `f_143244_`/`f_157495_`/`f_157494_`）；section 丢失补回、可见索引丢失重建；彻底离表且非尾杀/复活中才 `addFreshEntity`（`beginResurrect`/`endResurrect` 包裹） |
| `WitherGuardGeneric.clientConsistencyCheck` | 客户端 tick | 服务端正式移除包标记（`isServerRemovedOnClient`）放行；否则清除破坏性 removalReason；非法坐标只诊断 |
| `UndefinedWitherClientGuard` | 客户端 tick | 最后合法坐标校正极端跃迁 + 实体消失诊断 |

开关：`CompatConfig.generic_guards`（默认 true，`malice_enhanced-compat.toml`）。**这是当前唯一的兼容开关**；旧七键已随适配器删除。

### 4.2 自家凋灵权威闭环（`WitherGuard` / `WitherTitleHelper`）

- 每 tick 20 点外来伤害预算（`UNDEFINED_DAMAGE_CAP=20.0F`，同 tick 多段共享、先到先得、不读来源）与 30 tick 受击窗口（`HURT_DEFEND_TICKS=30`）**沿用原值**。
- 隐藏血 `HIDDEN_HP` Java 镜像 + 可选 native 账本。`reconcileNativeAuthority`：`ledgerReadonlyReverse` 读只读页，隐藏值/显示值偏差 `>1e-3F` 或非有限 → 按 native 值纠正（尾杀期间保留专用显示锁血），40 tick 限频告警；无记录时 `seedNativeLedger`。
- 账本回收：真杀、非破坏性卸载、`ServerStoppedEvent`（`clearLiveRegistry` 遍历 `ledgerRemove`）三处释放，256 槽不写满。
- NaN/Infinity 清道夫、假死复位（Pose.DYING/SLEEPING → STANDING、deathTime=0、dead=false）。
- 正常尾杀：无铁魔法 340 tick 双波音波（`UNDEFINED_FINAL_TOTAL_TICKS=340`，第二波 `SOUL_BOOM_SECOND_WAVE_TICK=300`）；装铁魔法走黑洞尾杀（200 tick 溶解 + 900 tick 黑洞）。

## 5. 灵魂护盾/护甲（2026-12-24 最新改动）

本轮新增/重写的玩家防御层，全部针对**自家护盾机制**，不点名外部模组：

- `SoulShieldHealthCapMixin`（`SynchedEntityData.set`，priority 1100，HEAD+cancel）：伤害先落盾，血量不变；护盾不足只吸收可吸收部分，其余放行真实掉血。cancel 不会招致凋灵无限追击——`getTargetDamageLimit` 把护盾值作为该玩家限伤上限，凋灵回读 actual 达到上限即停。
- `SoulShieldEffectiveHealthMixin`（`LivingEntity.setHealth`/`getHealth`）：
  - `setHealth` HEAD：识别**负无穷/NaN**（原版会截断成 0），护盾激活时 `absorbInvalidHealthWrite` 扣一次盾并 cancel（同 tick 只扣一次）；
  - `getHealth` RETURN：`applyHealthCompensation` 补偿显示。
- `SoulShieldHealthPostMixin`：写入后核对。
- `SoulArmorEvents`：`SHIELD_MAX=777`、战斗回复 5/tick、闲置 33/tick、`DAMAGE_CAP=20`、`SOUL_DAMAGE_CAP=100`；`S2CSoulShieldPack` 同步 + `SoulShieldClientState`/`SoulShieldHud` 客户端显示。
- `SoulArmorCompat`：按 namespace（`goety`/`irons_spellbooks`）+ path 关键字匹配属性（**规格豁免项**）。
- GameTest：`SoulShieldOffsetGameTest.invalidHealthWrites` / `cappedHealthRead`（2 项，2026-12-24 10:59 新增）。

## 6. 仍保留的第三方引用（豁免/集成/线程修复）

| 位置 | 性质 | 说明 |
| --- | --- | --- |
| `SoulSwordItem.isPlayerServant` → `Class.forName("com.Polarice3.Goety…Owned")` + `getTrueOwner() instanceof Player` | **规格豁免** | 友伤排除，非对抗；失败返回 false |
| `SoulStaffItem extends NamelessStaff`（→DarkWand→Item） | **规格豁免** | 编译期继承；`WeaponItems` 按 `ModList.isLoaded("goety")` 决定是否注册（没装不注册，保持 null） |
| `goetyritual/*`、`GoetySummonRitualMixin`、`CursedCageSoulRitualMixin` | 功能集成 | 注册自家仪式类型/配方；`SoftDependsMixinPlugin` 按 modid `goety` 门控 |
| `GoetyTeleportRandomMixin` → `@Mixin(targets="com.Polarice3.Goety…Apostle")` | **线程安全修复** | redirect `lambda$teleportTowards$6` 的 `RandomSource.nextDouble/nextInt` → `ThreadLocalRandom`（后台传送任务不复用主线程随机源）；`require=0` + modid 门控。**唯一仍点名 Apostle 的 Mixin，非攻防对抗** |
| `IronSpellsCompat`、`SoulBlackHoleSpell`、`SoulSpells` → `io.redspace.ironsspellbooks.*` | 功能集成 | 公开 API 注册灵魂学派/黑洞法术（6 级灌注、777 法力、80 tick 读条、10 s 冷却、实体 900 tick） |
| `SoulArmorCompat`/`SoulArmorEvents` 按 namespace 匹配属性 | **规格豁免** | 属性联动 |
| `SoulHit`/`SoulBowArrow` 的 `EnderDragon`/`EntityType.ENDER_DRAGON` | **规格豁免** | 原版 API；末影龙走累计 MAX_HEALTH 修饰符削减 |
| `data/malice_enhanced/tags/entity_types/soul_ritual_sacrifice.json`（`goety:apostle`/`goety:summon_apostle`，`required:false`） | 仪式献祭目标 | 功能集成标签，可由数据包覆盖；非攻防名单 |
| `WitherServantManager`/`UndefinedWitherServant` 等注释「Goety 式」 | 设计思路注释 | 无代码依赖 |

`mods.toml`：`goety`/`irons_spellbooks`/`curios`/`jade` 均 `mandatory=false`，`geckolib` `mandatory=true`。法杖/仪式已按 modid 门控注册，Goety 缺失不再触发类加载风险（上一版 §8.1 已收口）。

## 7. L4 原生层（`native/guard`）

- `malice_guard.dll`：174,592 字节（2026-12-23 17:42 重编）。**不打进 Mod JAR**（本会话实测 JAR 中 `*.dll` 条目 = 0）。
- `GuardNative` façade：账本 `ledgerPut/Has/Health/Remove/Size` + `ledgerReadonlyReverse`；完整性 `integritySnapshot(Class…)`/`integrityVerifyRank(Class…)`（Class 版避开 JNI 线程 `FindClass` 上下文类加载器限制）+ 字符串版；`takeRedefinitionDirty`/`lastRedefinedClass`；对象探针 `objectProbeAvailable`/`objectProbeWrite`；L5 `hotSpotDiagnostic()`。
- `IntegrityMonitor`（`com.enchantmentSkill.nativeguard`）：首次服务端 tick START 对 **7 个方法**建快照——`LivingEntity.getHealth/hurt/setHealth/die`（Mojang+SRG 双名）、`SynchedEntityData.set(3 参)`、`WitherFinalSkill.tickUndefinedFinalSkill`、`WitherTitleHelper.setHiddenHp`。`ClassFileLoadHook` 重定义通知 → 立即复核 + 下一 tick 再核；平时每 200 tick 复查。`rank=2` 漂移 → fail-closed（暂停受保护 die/尾杀），全部快照再次一致才恢复；缺失快照/不可用不算通过。
- 对象探针：JVMTI `GetClassFields` + JNI，目标及最多两跳私有包装，限 8 对象/96 字段/8 候选/4 ms 协作预算；只试与报告血量吻合的可写 float/double 实例字段；微扰→回读→先还原，确认联动才提交差额；Java 每实体 ≥20 tick，原生弱引用表每秒一次。无 `FollowReferences` 全堆扫描。
- 独测：`native/guard/test/smoke.ps1` + `GuardSmoke.java`（premain 夹具）。覆盖 fail-open、256 槽容量/回收/NaN 拒绝、8 线程并发、两跳探针/限频/无效回滚/异常回滚/SRG 映射、预热 rank=1、等价 retransform rank=1、真实 redefine rank=2 + fail-closed + 恢复 rank=1。
- Forge GameTest：`native/guard/test/forge/`（`init.gradle` 仅在 `-PguardSmoke` + 单独 `runGameTestServer` 时注入夹具源）。`GuardGameTest` 5 项（damageAndTimers/guardWarmup/soulBlackHole/finalSkillReleasesLedger/restoreAndUnload）+ `SoulShieldOffsetGameTest` 2 项 = **7 项**。

构建/复测命令与预期输出见 [native-guard.md](native-guard.md)。

## 8. 红线复核（本会话实测）

| 红线 | 结果 |
| --- | --- |
| 所有 `@SubscribeEvent` 只在既有事件类，不新增到 `wither_title` 主干外 | ✅ `WitherGuardGeneric` 实际注解数 = 0（grep 命中为 Javadoc 文字）；由 `WitherTitleEventHandler` 既有回调调用 |
| 每 tick 20 点预算 / 30 tick 受击窗口 / 正常尾杀 | ✅ `UNDEFINED_DAMAGE_CAP=20.0F`、`HURT_DEFEND_TICKS=30`、`UNDEFINED_FINAL_TOTAL_TICKS=340` 沿用 |
| 默认 JAR 不含 DLL | ✅ 521 条目，`*.dll` = 0；测试类/结构/夹具 = 0 |
| 无 Agent fail-open | ✅ `GuardNative.available()==false` 时所有方法返回默认不抛错（独测记录） |
| 豁免项保留 | ✅ 木桩/玩家/驯服/仆从/Owned、末影龙、SoulArmorCompat、法杖继承、头衔/头颅归属/挑战 UUID/applyPureMaliceDamage |
| Mixin 配置一致 | ✅ 43 登记 = 34+9；44 文件含插件；**0 孤儿**；refmap 1 个 |

## 9. 验证状态（严格区分证据来源）

### 9.1 本会话实测（2026-12-24）

- `gradlew.bat build --offline --console=plain` → **BUILD SUCCESSFUL in 22s**。
- JAR 审计：`malice_enhanced-1.0.5-r85.jar`，521 条目；DLL=0；mixin 类 44；登记 43（34+9）；孤儿 0；refmap 1；测试类/结构 0；`LegacyModCompatAdapter` 0；`EntityRelations`/`HealthStorageTraits` 在包内。
- 全树点名扫描：攻防主干零命中（§1/§6 清单）。
- `WitherGuardGeneric` 真实 `@SubscribeEvent` 数 = 0。

### 9.2 文档记录（前轮会话声称，本会话未复跑）

以下结果来自上一版文档与 `native-guard.md` 的记录，**本会话没有重新执行**，引用时须注明：

- 独测：fail-open `available=false diagnostics=DISABLED`；挂载后 256 槽回收、8 线程并发 0 错、探针两跳/限频/回滚/异常回滚/SRG 通过；预热与等价重转换 rank=1、真实改变 rank=2、恢复 rank=1。
- Forge GameTest：隔离世界 7 项通过（受击计时器恢复、技能冷却不变、同 tick 重复零伤不升级、部分伤害只补差额、隐藏/显示漂移恢复、section 补回、卸载释放、7 方法快照、200 tick 后 `integrityVerifyRank=1 snapshots=7`、铁魔法灌注/黑洞尾杀账本回收）。
- 隔离服务端分别验证铁魔法 + Goety 同载与两者缺席两组。**注意**：上一版文档写「铁魔法 3.16.4」，当前 `libs/` 与 `build.gradle` 为 **3.16.2**，该记录对应的依赖版本与当前树不一致，复跑时以 3.16.2 为准。
- `runServer` 确认 `-agentpath` 到达 EULA 提示；客户端仅完成任务计划与映射检查。

### 9.3 未验证

- 真实 Forge 世界 + 第三方模组组合（Goety/Cataclysm/StarFantasy/OmniMobs/Enhanced Boss Bars/Iron's Spellbooks）下的攻防行为。
- 客户端施法按键与画面。
- 普通专用服世界、联机存档。
- `SoulShieldOffsetGameTest` 2 项（2026-12-24 新增）本会话未运行。

### 9.4 复测命令

```powershell
Set-Location 'F:\admx\newFile\Extend_enchantment'
.\gradlew.bat build --offline --console=plain
.\native\guard\test\smoke.ps1 -Jdk 'C:\Users\26296\.jdks\jbr-17.0.14'
.\gradlew.bat runGameTestServer --offline --console=plain -PguardSmoke "-PguardAgent=native/guard/malice_guard.dll" -PguardCompilation -I native/guard/test/forge/init.gradle
```

`-PguardSmoke` 使用 `build/guard-smoke` 临时目录（`clean` 会删除）；`-PguardAgent` 解析为绝对路径传给游戏 JVM；对照组去掉 `-PguardAgent`。真实世界验收清单见 §10。

## 10. 真实世界待核对清单

1. 备份世界分别启动有/无 Agent 两组，装真实联动模组及前置。挂载组应见 `native integrity snapshots=7/7`，C1/C2 预热后再等 ≥200 tick 确认 `integrityVerifyRank=1 snapshots=7` 无误报；未挂载组不应抛 JNI 链接异常。
2. 普通护甲、高减免、两次零伤、私有血条、多段体、技能冷却分别实测；核对木桩/友军/末影龙例外。
3. `/summon minecraft:wither ~ ~ ~ {Tags:["undefined_wither"]}` 建目标：核对每 tick 预算 20、受击无敌 30 tick、非法直写零扣血、自有位移、正常尾杀与再入世界；死亡/跨区卸载/重启后无重复实体或账本槽位残留。
4. 强删、移除队列、delta、非法坐标、客户端移除/瞬移包逐项测试；服务端 ID/UUID/分区与客户端本体/血条一致；离开追踪范围、同 ID 替换、正常传送放行。
5. 灵魂护盾：负无穷/NaN 直写只扣一次盾、护盾破防过渡干净、HUD 同步正确（对应 `SoulShieldOffsetGameTest` 2 项的真实世界等价场景）。

## 11. L6 进程外部署契约

部署方在可信构建环境为 DLL 生成 SHA-256 基线，连同版本/架构/允许绝对路径存放在游戏进程无写权限处：

```powershell
Get-FileHash -Algorithm SHA256 -LiteralPath .\native\guard\malice_guard.dll
```

外部启动器创建 JVM 前规范化路径、校验白名单与哈希、检查启动命令/环境变量中附加的 Agent 参数；失败按策略停止或记录降级并省略 Agent。错误 DLL 路径可致 JVM 启动前退出，Java 无法接管。Watchdog 记录启动时间/JDK/加载路径/哈希/退出码/校验等级/冲突类名，异常退出归档 `hs_err_pid*.log`、崩溃报告、审计日志与转储。进程内 Mod 与 DLL 不提供进程外隔离保证。

## 12. 已知遗留

1. `MANIFEST.MF` 的 `MixinConfigs` 与 `mods.toml` 的 `[[mixins]]` 仍同时声明同一配置（重复加载警告风险，未收口）。
2. L3 结构探测/兼容集成无正式回归单测（GameTest 覆盖部分场景，但第三方版本漂移行为只能实机验证）。
3. L4/L5/L6 未在真实世界实机（§9.3）。
4. `GoetyTeleportRandomMixin` 的 `lambda$teleportTowards$6` 方法名绑定 Goety 具体版本，对方改名即失效（`require=0` 静默跳过，无功能损失，仅失去线程修复）。
5. 本文行号/结论随后续重构需同步。

---

<details>
<summary>附录 A：改造前历史记录（旧文件名、阈值、开关均已过时，仅作追溯）</summary>

### A.1 第一轮：Legacy 适配器收口（2026-12-22）

曾新建 `com/enchantmentSkill/compat/LegacyModCompatAdapter.java` 集中旧点名（`legacyBypassDamage`/`isLegacyDirectKillTarget`/`isLegacyRemoveOnAttackTarget`/`isLegacyLeviathan`/`isLegacyFireTornado`/`isLegacyInfiniteArmorUser`/`legacyHasOdamane`/`isLegacyUomEntityData`/`legacyHealthDeltaUtilClass`/`legacyResetUomHealthDelta`/`legacyClearLivingEntityEcDead`/`legacyGateFields`/`legacyCooldownAccessors`/`isLegacyDevourerPart`/`legacyResolveDevourerHead`/`isLegacyPageantHades`/`isLegacyApollyonBoss`/`legacyApollyonHurtLimit`/`legacySpecialHurtClass`/`legacyApplyNamelessSoulDamage`/`isLegacyAdaptationExemptDamage`/`legacyClearHurtGates`/`legacyOmniHealthUtilClass` 等），配 `CompatConfig` 三键 `legacy_attack_list`/`legacy_defense_compat`/`generic_guards`（默认 true）。`BehaviorUpgradeChain`/`NativeObjectProbe`/`WitherGuardGeneric` 该轮新建。native 修复 `nativeIntegrityIssue`→`nativeIntegrityLastIssue` 名称不一致与 Class 版快照。该轮 DLL 163,328 字节，独测通过。

### A.2 第二轮：标签化与兼容退路（2026-12-23 上午，§11 时期）

曾引入 `LegacyAttackPolicy`、`BoundProjectionGuard`、`HurtGate`、六个 `entity_types` 标签（`piercing_hit`/`single_piercing_hit`/`banish_on_hit`/`dispel_on_hit`/`dispel_near_wielder`/`bound_projections`）、`gradle/legacy-bindings.properties` 编译期常量、七个兼容键、`IntegrityMonitor` 七方法快照、`WitherGuardGeneric` 真实 section 修复。OmniMobs/Apostle/StarFantasy 旧 Mixin 该轮仍在但受开关控制。

### A.3 第三轮：彻底清除（2026-12-23 下午 ~ 12-24，当前状态）

删除 `LegacyModCompatAdapter`/`LegacyAttackPolicy`/`BoundProjectionGuard`/`StarFantasyHadesBan` 及全部旧点名 Mixin（OmniMobs×7、Apostle×3、StarFantasy×3、EnhancedBossBars、HealthDeltaBlock、HaloEvents、CommonConfigWhitelist、PlayerTickrateBlockKeep、SoulSwordAttributeKeep、TimeStopUtils、BlackHole×2、IronSpellCastInterrupt、LivingEntityPreHurt、ApostleMixin）；删除六标签与编译期绑定；`CompatConfig` 仅留 `generic_guards`；`SoftDependsMixinPlugin` 仅门控 3 个 Goety Mixin；新增 `EntityRelations`/`HealthStorageTraits` 纯结构探测；`SoulSwordSpellProtectionMixin` 改保护自家箭；灵魂护盾三 Mixin + `SoulShieldOffsetGameTest` 2 项。本文正文即该轮状态。

</details>