# Malice Enhanced / 恶意·扩展附魔

Minecraft **1.20.1 / Forge 47.x** 战斗向模组。mod id：`malice_enhanced`，作者：LJY，许可证：All Rights Reserved。

模组由三部分组成：**扩展附魔**（6 个自定义附魔）、**装备**（无垠长魂之剑、浩瀚星魂之弓、星冕宝晶）、**Boss**（「无从认知」凋灵 + 十三种头衔）。仓库里同时保留了 Forge MDK 的 `README.txt`（那是 MDK 模板自带的通用搭建说明，与本模组内容无关）。

## 功能

### 附魔

代码在 `com.enchantmentSkill` 下按 `positive/`（正向）与 `Curse/`（诅咒）分包，每组附魔独立一套 `Enchantment` / `Enchantments` / `EventHandler` / `Registries` 五件套，主类逐个调用 `XxxRegistries.init(bus)` 注册。

| 中文名     | id                         | 最大等级             | 效果                                                       |
| ---------- | -------------------------- | -------------------- | ---------------------------------------------------------- |
| 破限杀手   | `shatterer`              | 1（treasure）        | 无视目标所受的伤害上限 |
| 幸运一击   | `lucky_hit`              | 5                    | 满蓄力攻击有概率造成双倍伤害                               |
| 触手的延伸 | `extension_of_tentacles` | 5（treasure）        | 提升实体触及范围与方块触及范围属性                         |
| 血债血偿   | `blood_debt`             | 1                    | 生命值越低伤害越高；损失的生命值转化为伤害吸收             |
| 纯粹恶意   | `pure_malice`            | 5                    | 命中附加灵魂伤害（`damage_soul` 伤害类型，绕过常规护甲） |
| 嘲讽诅咒   | `mocking_curse`          | 3（诅咒 / treasure） | 蹲下时强制注视你的玩家转向并自动攻击你                     |

### 装备

- **无垠长魂之剑**（`weapon/SoulSwordItem`）—— 通过 Goety 灵魂仪式锻出；可通过铁魔法的法术槽施放灵魂黑洞，另有格挡、法术免疫和飞行，自定义宇宙材质渲染见 `weapon/cosmic/`（`SwordCosmicModelLoader` + `SwordShaders` + `assets/malice_enhanced/shaders/core`）。
- **浩瀚星魂之弓**（`weapon/SoulBowItem`）—— 累积杀敌数，星魂之箭追踪（`SoulBowHoming`），拉弓时显示准星覆盖层（`client/SoulBowAimOverlay`）。
- **星冕宝晶**（`weapon/starcrystal/`）—— Curios 饰品（槽位 `star_crystal`），内嵌头衔宝库存与专用 Screen/Menu，可把多个「头衔之星」的效果压缩进一件饰品；附带悦灵仆从。

### Boss：「无从认知」凋灵

`wither_title/` 包。召唤物 `SummonUndefinedWither`，仆从 `UndefinedWitherServant`，技能实体含引力奇点、闪电球、星冕光束。客户端在 `wither_title/client/`（自绘 BossBar、天穹染色、六角护盾穹顶、充能残影、专属 BGM）。

十三种头衔（下界之星变体，效果数值见 `lang/zh_cn.json` 的 `wither_title.malice_enhanced.*.desc`）：粒子护盾、空间跃迁、极寒风暴、生机收割、电击淋浴、维生续航、稳定聚焦、极限充能、坍缩力场、集束火箭、复生护盾、球状闪电、末日炎爆。

进阶线：`不详征兆 → 无从认知 → 撕裂噩梦`，另加 `灵魂支配`（仪式锻剑）。注册见 `com/enchantmentSkill/advancements/ModAdvancements`，数据在 `data/malice_enhanced/advancements/wither`。

### 配置

`config/` 下的 COMMON 配置（`wither_title/WitherTitleConfig`）：

| 键                         | 默认  | 说明                     |
| -------------------------- | ----- | ------------------------ |
| `HEALTH`                 | 1453  | 无从认知凋灵最大生命值   |
| `HURT_LIMIT`             | 20.0  | 凋灵每 tick 承伤上限     |
| `SOUL_HURT_LIMIT`        | 200.0 | 凋灵单次灵魂伤害上限     |
| `HURT_DEFEND_TICKS`      | 30    | 命中后的无敌帧 tick 数   |
| `SERVANT_LIFETIME_TICKS` | 1200  | 凋灵仆从寿命（0 = 永久） |

## 兼容矩阵

`META-INF/mods.toml` 声明 Forge、Minecraft 和 **GeckoLib（4.4.4 或以上）** 为必需依赖；客户端与服务端都要安装对应的 GeckoLib。其余声明的模组依赖为可选，相关联动按已安装的模组启用：

| Mod                                  | 用途                                                              | 加载方式                                                  |
| ------------------------------------ | ----------------------------------------------------------------- | --------------------------------------------------------- |
| Goety                                | 灵魂仪式（锻剑/锻弓）、使徒相关 Mixin                             | `compileOnly`，运行时由整合包提供 Goety               |
| Iron’s Spellbooks | 灵魂学派、灵魂黑洞、剑与卷轴的法术容器、装备法术属性 | 可选依赖，沿用公开法术 API |
| Curios                               | `star_crystal` 饰品槽                                           | `libs/curios-forge-5.14.1+1.20.1.jar`                   |
| Jade                                 | 仆从实体信息插件                                                  | `compileOnly files('libs/jade-api-11.13.2-mapped.jar')` |
| Patchouli                            | Goety 黑书仪式条目                                                | 资源在 `assets/goety/patchouli_books/`                  |
| GeckoLib                             | 单头箭、灵魂法杖等动画模型                                        | 必需运行时依赖；编译使用 `libs/geckolib-forge-1.20.1-4.8.4.jar` |
| Caelus / Player Animation            | 供相关配套模组使用                                                | `libs/`                                                 |

触及范围加成用的是 Forge 自带的 `ForgeMod.ENTITY_REACH` / `BLOCK_REACH`，不依赖额外属性 mod。

第三方模组不打进本模组的 JAR。`compileOnly` 只描述编译类路径，不代表运行时可省略 GeckoLib；可选联动的 Mixin 由 `mixin/SoftDependsMixinPlugin` 根据目标模组是否存在来筛选。

## 构建

环境要求 JDK 17，Gradle Wrapper 已随仓库提供。Linux/macOS 用 `./gradlew`，Windows PowerShell 用 `.\gradlew.bat`。开发环境启动同样需要运行时依赖。

```bash
./gradlew build          # 产物在 build/libs，已 reobf
./gradlew runClient      # 开发环境客户端
./gradlew runServer
```

首次搭建或依赖异常时：`./gradlew --refresh-dependencies`，必要时 `./gradlew clean` 后重来。IDE 导入按 MDK 常规流程（IntelliJ 直接 import `build.gradle` 后 `./gradlew genIntellijRuns`）。

Mixin 配置在 `src/main/resources/malice_enhanced.mixins.json`，refmap 由 `build.gradle` 的 `mixin { add sourceSets.main, 'malice_enhanced.refmap.json' }` 生成；`processResources` 会展开 `mods.toml` / `pack.mcmeta` / mixins json，并强制 `filteringCharset = 'UTF-8'`（语言文件是中文，别改这行）。

## 仓库导航

```
src/main/java/com/enchantmentSkill/   附魔（positive/ + Curse/）、仪式、属性桥接、全部 Mixin
src/main/java/weapon/                 武器物品、实体、网络包、客户端渲染、cosmic/ 自定义模型、starcrystal/
src/main/java/wither_title/           Boss、技能实体、客户端渲染与 BossBar、Jade 兼容
src/main/resources/assets/            模型、贴图、shader、音效、中英语言文件
src/main/resources/data/              配方（灵魂仪式）、curios 槽位、damage_type、advancements、标签
libs/                                 本地第三方 mod jar（Goety、Curios、Caelus、Iron's Spellbooks 等）
src/generated/resources/              数据生成器输出，纳入主资源集
tools/                                贴图/模型生成脚本、CFR 反编译器、批量重命名脚本
tools/artwork/textures/               原始贴图和 BossBar 预览脚本，不打包
docs/wither-title-design-notes.txt    早期头衔与仪式设计记录
```

运行时贴图位于 `src/main/resources/assets/<namespace>/textures/`。BossBar 预览脚本从仓库内的运行时贴图读取素材，仍将 JPG 输出到运行脚本时的当前目录。Java 路径和资源路径都要与引用中的大小写一致。

## Mixin 相关说明

`MIXIN_README.txt` 记录的是早期方案（当时使徒类在开发环境不可用），只作背景资料。破限杀手已改走**泛化路线**：不再有 `ApostleMixin` / `LivingEntityPreHurtMixin` 这类针对使徒的反射与字段清除，改为「应伤害 vs 实际掉血」的行为比对 + `weapon.LimitBreakPursuit` 多 tick 补打（见 AttackAndDefend.md §1.3 / §9.3）。

实现要点（不写进附魔描述）：

- **只破上限，不破无敌**：这一击必须真的打进去过（血量一点没掉 = 目标在无敌 / 阶段免疫，直接放弃），所以无敌帧、结界、演出免疫都照常生效。
- **等窗口结束才落地一次**：`LimitBreakPursuit.invulnerabilityWindow` 读目标自己声明的受击窗口（原版 `invulnerableTime`/`hurtTime` + 目标暴露的受击冷却字段/方法，最长 100 tick 等待），窗口走完才把被上限吃掉的差额一次性写进权威血量存储，随后立即结账。
- **不叠加、不连改**：同一目标已有一笔待结账时新命中不再累加；补偿完把目标的受击闸按它自己的窗口长度顶起来，等于替它记下"这一下吃过了"，不会演变成持续改血磨血。
- **不改伤害类型**、不附加灵魂伤害语义、不碰玩家血量链、不触发强制击杀阈值。只有附了破限杀手的武器才有这条通道，武器本身不带这个能力。
