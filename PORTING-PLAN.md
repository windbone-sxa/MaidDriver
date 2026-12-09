# Maid Driver 1.21.1 NeoForge 移植计划

- **源版本**：1.20.1 / Forge 47.4.28，提交 `7e76817`（1.1.0）
- **目标版本**：Minecraft 1.21.1 / NeoForge 21.1.x
- **工作区**：`D:\Minecraft\WineFox\versions\MaidDriver-1.21.1`
- **分支**：`1.21.1-neoforge`（已建好，基于 `7e76817`）
- **目标版本号**：`2.0.0`，tag 建议 `2.0.0-neoforge`
- **总原则**：先砍联动保核心，每阶段有可验证的产出，不在一个提交里同时改构建和业务代码。

---

## 0. 进度（2026-12-09）

| 阶段 | 状态 | 说明 |
|------|------|------|
| M0 准备 | ✅ | TLM 1.5.4-neoforge+mc1.21.1 放进 `libs/`；NeoForge 21.1.268；Gradle 8.8 wrapper |
| M1 构建骨架 | ✅ | ModDevGradle 2.0.144 + Java 21；`neoforge.mods.toml`；`pack_format` 34 |
| M2 代码迁移 | ✅ | 全部编译通过；PayloadRegistrar 网络层；`EntityTickEvent.Post`；地图图标注册表化 |
| M3 Mixin | ✅ 编译 | Mojang 名 + `remap=false`：`defineSynchedData` / `getControllingPassenger` / `travel` / `tickHeadTurn` |
| M4 TLM API | ✅ | `TaskDataKey` 接口未变，仅换包名；`registerTaskData` 走 `ILittleMaid` |
| M5 联动模组 | ✅ | Xaero 世界地图 / JourneyMap / Diorama / 探险者指南针 / 自然罗盘全部移植 |
| M6 实测 | ⏳ | 等 1.21.1 测试包验证 |
| M7 发布 | ✅ | 版本号与 1.20.1 同步为 **1.1.0**；分支 `1.21.1-neoforge` + tag `1.1.0-neoforge`；Modrinth / CurseForge 已上传（CI run 3 成功） |

**已验证**：`gradle build` 通过；`flightRegression` 通过（地图图标分类在纯 JVM 下跳过）；
专用服务器 `runServer` 启动到 `Done`，日志确认任务、任务数据、网络包注册成功，Mixin 兼容级别 JAVA_21；
`-Dmaid_driver.selftest=true` 自检确认 structure / biome / poi 三个查找内核都能返回坐标
（`village_plains=(-400,0,80) plains=(-32,68,32) poi_home=(44,-25,22)`）。

**未验证**：扫帚 Mixin 在实体加载时的实际注入（服务端冒烟测试没生成扫帚）、各联动菜单在客户端里的实际显示。

### 0.1 联动移植要点（M5）

| 联动 | 1.21.1 变化 | 处理 |
|------|-------------|------|
| Xaero 世界地图 1.47.0 | `GuiMap.rightClickX/Y/Z/Dim`、`getRightClickOptions()`、`WaypointReader.getRightClickOptions` 全部未变 | Mixin 原名照搬，只把 `compatibilityLevel` 改 JAVA_21 |
| JourneyMap 6.0.11 | api v2.0.0 接口未变；api 在 `META-INF/jarjar/journeymap-api-neoforge-2.0.0-1.21.1.jar` | 抽出该 jar 作 compileOnly，插件代码原样 |
| Diorama 0.13.0 | `spotItems` / `waypointItems` / `dimension()` / `MapMenu.Item.action` 均未变 | Mixin 原样 |
| 探险者指南针 3.4.0 / 自然罗盘 3.4.0 | **NBT → DataComponent**：`COMPASS_STATE_COMPONENT`/`FOUND_X_COMPONENT`（探险者）、`COMPASS_STATE`/`FOUND_X`（自然罗盘） | `CompassNavHook` 改为反射拿 `DataComponentType` 再 `stack.get(...)` |

### 0.2 `/maiddriver structure|biome|poi` 修复

1.20.1 的实现是「执行原版 `/locate`，解析它输出的可点击 `/tp` 文本」。1.21.1 上解析不到，命令一直报「找不到」。
现在改成直接调用原版查找内核：

| 命令 | 调用 |
|------|------|
| `structure` | `level.getChunkSource().getGenerator().findNearestMapStructure(level, holders, origin, 100, false)` |
| `biome` | `level.findClosestBiome3d(result, origin, 6400, 32, 64)` |
| `poi` | `level.getPoiManager().findClosestWithType(result, origin, 256, Occupancy.ANY)` |

结构结果只有 X/Z（原版也显示 `~`），高度传 -1 哨兵，由目标处地表重算。

### 0.3 CI 发布（`.github/workflows/publish-neoforge.yml`）

推 `*-neoforge` 的 tag（如 `1.1.0-neoforge`）触发，checkout `1.21.1-neoforge` 分支、JDK 21 构建，
再用 `Kira-NT/mc-publish@v3` 把 jar 传到 Modrinth / CurseForge（不建 GitHub Release、不动 `main` 的 1.20.1 流程）。

**两次失败的教训**：仓库里的 `gradle.properties` 不能写本机专属配置，否则 Linux runner 直接挂：

| 写进仓库的配置 | CI 上的后果 |
|----------------|-------------|
| `systemProp.http(s).proxyHost=127.0.0.1` | Gradle wrapper 下载走不存在的代理 → `ConnectException: Connection refused` |
| `org.gradle.java.installations.paths=D:\Java21` | Linux 把 `D:\Java21` 当 URI → `URISyntaxException: Illegal character in opaque part`，BUILD FAILED |

两条都移到用户级 `~/.gradle/gradle.properties`，仓库里只留注释说明。

---

## 1. 现状盘点

### 1.1 工程规模

| 项目 | 数量 |
|------|------|
| Java 源文件 | 37 |
| Mixin 配置 | 3 份（核心 / Xaero / Diorama） |
| 语言文件 | 2（zh_cn / en_us） |
| 构建 | ForgeGradle 6 + official mappings |
| CI | `.github/workflows/publish.yml`（Kira-NT/mc-publish@v3） |

### 1.2 模块与平台依赖

| 模块 | 文件 | 平台 API 依赖 | 移植难度 |
|------|------|---------------|----------|
| 入口/配置 | `MaidDriverMod`、`MaidDriverConfig`、`MaidDriverExtension` | `@Mod`、`FMLJavaModLoadingContext`、`ModLoadingContext`、`ForgeConfigSpec` | 中 |
| 网络 | `NetworkHandler`、`SetDestinationMessage`、`ClearDestinationMessage` | `SimpleChannel`、`NetworkEvent` | **高（整体重写）** |
| 事件 | `MaidDriverTicker`、`MaidDriverCommands`、`MaidDriverTransformHandler`、`MapDestinationEvents`、`EyeOfEnderEvents` | `@Mod.EventBusSubscriber`、`SubscribeEvent`、`TickEvent`、`EntityJoinLevelEvent`、`PlayerInteractEvent`、`LivingEvent`、`RegisterCommandsEvent` | 低 |
| 客户端 | `ClientDestinations`、`CompassNavHook` | `Dist`、`ScreenEvent`、`@EventBusSubscriber` | 低 |
| 飞行核心 | `FlightPilot`、`FlightSteering`、`FlightCollision`、`FlightProgress`、`LocalFlightPath`、`FlightMotionPolicy`、`MaidFlightService`、`FlightStandLocator`、`BroomAutopilot`、`LandingSearchPolicy` | 纯 Minecraft API + `LevelChunkSection.maybeHas` | 低-中 |
| 任务数据 | `TaskDrive`、`DriveData` | TLM 的 `TaskDataKey` / `MaidTaskDataMaps` | **中-高（取决于 TLM 1.21.1 API）** |
| 代驾流程 | `MaidTransportService`、`ServerDestinations`、`MapDestinationReader`、`MapDestinationEvents`、`EyeOfEnderEvents` | `MapItem`/`MapItemSavedData`/`MapDecoration`、`EyeOfEnder` | 中 |
| Xaero 联动 | `MaidRightClickOption`、`GuiMapMixin`、`WaypointReaderMixin`、`XaeroMixinPlugin` | Xaero 1.20.1 内部类 | **高（API 换代）** |
| JourneyMap 联动 | `MaidDriverJourneyMapPlugin` | JourneyMap API 2.0 | 中 |
| Diorama 联动 | `DioramaMapScreenMixin`、`DioramaMixinPlugin` | Diorama 0.11.0 | **高（可能无 1.21.1 版本）** |

### 1.3 Mixin 清单

| 配置 | 类 | 目标 | 迁移点 |
|------|----|------|--------|
| `maid_driver.mixins.json` | `EntityBroomMixin` | TLM `EntityBroom` 的 `travel` / `getControllingPassenger` / `defineSynchedData` | SRG 名 → Mojang 名 |
| `maid_driver.mixins.json` | `LivingEntityBroomRotMixin` | TLM 扫帚转向 | 核对目标方法名 |
| `maid_driver.xaero.mixins.json` | `GuiMapMixin`、`WaypointReaderMixin` | Xaero 1.47 的 `GuiMap` / `WaypointReader` | 1.21.1 Xaero 类结构可能变 |
| `maid_driver.diorama.mixins.json` | `DioramaMapScreenMixin` | Diorama 0.11 的 `MapScreen` | 视 1.21.1 是否有 Diorama |

---

## 2. 版本差异总览

| 项 | 1.20.1 Forge | 1.21.1 NeoForge |
|----|--------------|-----------------|
| 构建插件 | ForgeGradle 6 | ModDevGradle 2.x（或 NeoGradle） |
| 元数据文件 | `META-INF/mods.toml` | `META-INF/neoforge.mods.toml` |
| 加载器依赖 | `modId="forge" [47,)` | `modId="neoforge" [21.1,)` |
| MC 依赖 | `[1.20.1,1.21)` | `[1.21.1,1.22)` |
| 资源包格式 | 15 | 34（以实际为准） |
| Java | 17 | 21 |
| API 包名 | `net.minecraftforge.*` | `net.neoforged.*` |
| 事件总线 | `MinecraftForge.EVENT_BUS` | `NeoForge.EVENT_BUS` |
| 配置 | `ForgeConfigSpec` | `ModConfigSpec` |
| 网络 | `SimpleChannel` | `PayloadRegistrar` + `CustomPacketPayload` |
| 服务端 tick | `TickEvent.ServerTickEvent`（`phase`） | `ServerTickEvent.Post`（两个独立事件） |
| Mixin 目标名 | SRG（`m_7023_` 等） | Mojang 名（`travel` 等） |
| `ResourceLocation` | `new ResourceLocation(ns, path)` | `ResourceLocation.fromNamespaceAndPath` |
| TLM 编译依赖 | 1.5.3 forge | 1.5.3 neoforge+mc1.21.1 |

---

## 3. 阶段计划

### M0 准备（约 0.5 天）

**目标**：把移植所需的物料凑齐，记录 1.20.1 基线。

| 步骤 | 内容 | 产出 |
|------|------|------|
| 0.1 | worktree 与分支 | 已完成：`MaidDriver-1.21.1` / `1.21.1-neoforge` |
| 0.2 | 下载 TLM `1.5.3-neoforge+mc1.21.1`，放 `libs/touhoulittlemaid.jar` | 编译依赖就位 |
| 0.3 | 确认 NeoForge 21.1.x 具体版本（maven-metadata 或 Modrinth） | `neo_version` 确定 |
| 0.4 | 在主目录跑一次 `gradle build` + `flightRegression`，记录通过 | 1.20.1 基线 |
| 0.5 | 备份 1.20.1 的 `build/libs/maid-driver-1.1.0.jar` | 回滚参照 |

**DoD**：`libs/touhoulittlemaid.jar` 是新版 TLM；1.20.1 构建基线有记录。

---

### M1 构建骨架（约 0.5–1 天）

**目标**：用 ModDevGradle 搭出能产出 jar 的空壳工程，先不碰业务代码。

| 文件 | 改动 |
|------|------|
| `settings.gradle` | `pluginManagement` 增加 `maven.neoforged.net/releases` 与 `maven.neoforged.net/releases/net/neoforged/moddev` |
| `build.gradle` | 整体重写为 ModDevGradle 2.x：`neoForge { version = neo_version; runs { client; server }; mods { maid_driver { sourceSet sourceSets.main } } }`；保留 `libs/` 的 `compileOnly` 依赖写法 |
| `gradle.properties` | `minecraft_version=1.21.1`、`neo_version=21.1.x`；删除 `forge_version`、`mapping_channel`、`mapping_version`；`mod_version=2.0.0` |
| `src/main/resources/META-INF/mods.toml` | `git mv` 为 `neoforge.mods.toml`；`modLoader="javafml"`；依赖改 `neoforge [21.1,)`、`minecraft [1.21.1,1.22)`、`touhou_little_maid [1.5.3,)` |
| `pack.mcmeta` | `pack_format` 15 → 34 |
| `.github/workflows/publish.yml` | 先不动，M7 处理 |

**验证**：临时把 `src/main/java` 与 `src/main/resources` 的 mixin 配置移出构建，跑 `gradle build`，确认能产出 `maid-driver-2.0.0.jar`；装进 1.21.1 NeoForge 客户端能加载不崩。

**风险**：ModDevGradle 的 DSL 与 ForgeGradle 差异大，第一次配置可能要试几轮。

---

### M2 代码迁移（约 2–3 天）

**目标**：所有源码在 NeoForge 1.21.1 下编译通过。

按这个顺序改，每步都能缩小编译错误范围：

1. **包名机械替换**（全局）：
   - `net.minecraftforge.event.*` → `net.neoforged.neoforge.event.*`
   - `net.minecraftforge.eventbus.api.SubscribeEvent` → `net.neoforged.bus.api.SubscribeEvent`
   - `net.minecraftforge.fml.common.Mod` → `net.neoforged.fml.common.Mod`
   - `net.minecraftforge.api.distmarker` → `net.neoforged.api.distmarker`
   - `net.minecraftforge.common.MinecraftForge` → `net.neoforged.neoforge.common.NeoForge`
2. **主类** `MaidDriverMod`：构造注入 `IEventBus modEventBus, ModContainer container`；`container.registerConfig(ModConfig.Type.COMMON, SPEC)`；移除 `FMLJavaModLoadingContext` / `ModLoadingContext`。
3. **配置** `MaidDriverConfig`：`ForgeConfigSpec` → `ModConfigSpec`。
4. **网络层**（改动最大，三个文件重写）：
   - `NetworkHandler`：`RegisterPayloadHandlersEvent` + `PayloadRegistrar`，注册两个 payload；
   - `SetDestinationMessage` / `ClearDestinationMessage`：实现 `CustomPacketPayload`，加 `TYPE` 与 `StreamCodec`；
   - 发送端 `ClientDestinations` / `CompassNavHook` 改为 `PacketDistributor.sendToServer(...)`。
5. **事件**：
   - `TickEvent.ServerTickEvent`（`phase` 判断）→ `ServerTickEvent.Post`；
   - `@Mod.EventBusSubscriber` → `@EventBusSubscriber`（NeoForge）；
   - `RegisterCommandsEvent`、`EntityJoinLevelEvent`、`PlayerInteractEvent.RightClickItem`、`LivingEvent.LivingTickEvent`、`ScreenEvent` 换包名。
6. **`ResourceLocation`**：`new ResourceLocation(ns, path)` → `ResourceLocation.fromNamespaceAndPath(ns, path)`；`tryParse` 保留。
7. **地图 API 核对**：
   - `MapDecoration` 在 1.21 变成 record，`getX()`/`getY()` 可能变 `x()`/`y()`；
   - `MapItemSavedData.getDecorations()` 的返回类型；
   - `MapItem.getSavedData` 签名。
8. **岩浆扫描**：`LevelChunkSection.maybeHas` 在 1.21 可能改名或改参数，编译时核对。

**DoD**：`gradle build` 全绿，`flightRegression` 通过。

---

### M3 Mixin 迁移（约 0.5–1 天）

**目标**：扫帚骑乘与自动驾驶的 Mixin 在 1.21.1 生效。

| 文件 | 改动 |
|------|------|
| `EntityBroomMixin` | `m_7023_(Lnet/minecraft/world/phys/Vec3;)V` → `travel`；`m_6688_()Lnet/minecraft/world/entity/LivingEntity;` → `getControllingPassenger`；`m_8097_()V` → `defineSynchedData`；`remap = false` 保留 |
| `LivingEntityBroomRotMixin` | 核对 1.21.1 的 `LivingEntity` 目标方法名（SRG → Mojang） |
| `maid_driver.mixins.json` | `compatibilityLevel` `JAVA_17` → `JAVA_21` |
| `build.gradle` manifest | `MixinConfigs` 条目保留 |

**验证**：进游戏，玩家骑扫帚 + 女仆上后座，确认自动驾驶接管、按键无效、落地交还。

**风险**：1.21.1 的 `travel` 方法在 `LivingEntity` 上（扫帚继承 `LivingEntity`），签名可能加参数，需按实际编译结果调整。

---

### M4 TLM API 适配（约 1–2 天）

**目标**：代驾任务数据与女仆/扫帚的 TLM API 在 1.21.1 版本上工作。

**做法**：反编译 `libs/touhoulittlemaid.jar`，核对：

| 用到的 TLM API | 核对点 |
|----------------|--------|
| `TaskDataKey<Data>` | 接口方法是否仍是 `writeSaveData/readSaveData`，还是换成 Codec |
| `MaidTaskDataMaps` | `getOrCreateData` / `setAndSyncData` 签名 |
| `EntityMaid` | `getTask()`、`getOwnerUUID()`、`getVehicle()`、`startRiding` |
| `EntityBroom` | 类是否还在、`getFirstPassenger`、`getPassengers` |
| `TaskDrive` | 任务注册方式（`TaskManager`？） |

**重点**：如果 `TaskDataKey` 在 1.21.1 改成了 Codec 序列化，`DriveData` 的 `writeSaveData/readSaveData` 要整体重写；如果仍是 `CompoundTag`，基本不用动。

**DoD**：女仆能切到「代驾」工作、设置目的地、存档退出重进后数据还在。

---

### M5 联动模组（约 2–3 天，可后置）

**目标**：地图/指南针联动在 1.21.1 恢复。

| 联动 | 做法 | 风险 |
|------|------|------|
| **Xaero's World Map** | 换成 1.21.1 版本 jar，重写 `GuiMapMixin` / `WaypointReaderMixin` 的目标类与方法，`MaidRightClickOption` 适配新菜单 API | **高**：Xaero 内部类结构可能大改 |
| **JourneyMap** | 换 1.21.1 的 `journeymap-api`，核对 `@JourneyMapPlugin` 注解与 `PopupMenu` API | 中 |
| **Diorama** | 先查 1.21.1 是否发布；没有就**删除** `compat/diorama`、`mixin/diorama`、`maid_driver.diorama.mixins.json` 与 manifest 条目 | 中：删了不影响核心 |
| **探险者指南针 / 自然罗盘** | 反射方法名核对（搜索结果界面按钮） | 低 |

**策略**：第一版 1.21.1 可以**先不带任何联动**发布，核心飞行 + 命令 + 原版地图 + 末影之眼已经可用；联动作为 2.0.x 增量。

---

### M6 游戏实测（约 1–2 天）

**清单**（1.21.1 客户端 + NeoForge 21.1.x + TLM neoforge）：

- [ ] 女仆切「代驾」，玩家骑扫帚，女仆上车
- [ ] 起飞、直飞、绕障、下界顶板
- [ ] 流动岩浆不穿过
- [ ] 落地交还控制权；水面/无落点时立即交接
- [ ] Shift 停止；空中改目的地
- [ ] `/maiddriver set / here / clear / list / structure / biome / poi`
- [ ] 原版地图 Shift+右键：单标记、多标记点选
- [ ] 末影之眼：跟随、回收、1 秒等待、1024 格外目的地
- [ ] 存档退出重进，代驾状态不丢
- [ ] 多人（两名玩家各一只女仆）

---

### M7 发布（约 0.5 天）

| 项 | 内容 |
|----|------|
| 版本号 | `gradle.properties` `mod_version=2.0.0` |
| CI | 新 workflow（或在本分支的 `publish.yml` 里按 tag 区分），构建 NeoForge jar |
| Modrinth | 同一项目新增 version：`game_versions=["1.21.1"]`、`loaders=["neoforge"]` |
| CurseForge | 同一项目新增 1.21.1 NeoForge 文件 |
| 文案 | README / MODRINTH.md / CURSEFORGE.md 增加 1.21.1 NeoForge 支持说明 |
| tag | `2.0.0-neoforge`（与 1.20.1 的 `1.x` 区分） |

---

## 4. 代码迁移对照表

| 1.20.1 Forge | 1.21.1 NeoForge |
|--------------|-----------------|
| `net.minecraftforge.common.MinecraftForge.EVENT_BUS` | `net.neoforged.neoforge.common.NeoForge.EVENT_BUS` |
| `net.minecraftforge.eventbus.api.SubscribeEvent` | `net.neoforged.bus.api.SubscribeEvent` |
| `net.minecraftforge.fml.common.Mod` | `net.neoforged.fml.common.Mod` |
| `@Mod.EventBusSubscriber` | `@EventBusSubscriber` |
| `net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext` | 构造注入 `IEventBus` |
| `net.minecraftforge.fml.ModLoadingContext.registerConfig` | `ModContainer#registerConfig` |
| `net.minecraftforge.common.ForgeConfigSpec` | `net.neoforged.neoforge.common.ModConfigSpec` |
| `NetworkRegistry.newSimpleChannel` / `SimpleChannel` | `RegisterPayloadHandlersEvent` + `PayloadRegistrar` |
| `NetworkEvent.Context` | `IPayloadContext` |
| `TickEvent.ServerTickEvent` + `phase` | `ServerTickEvent.Post` |
| `net.minecraftforge.event.RegisterCommandsEvent` | `net.neoforged.neoforge.event.RegisterCommandsEvent` |
| `net.minecraftforge.event.entity.EntityJoinLevelEvent` | `net.neoforged.neoforge.event.entity.EntityJoinLevelEvent` |
| `net.minecraftforge.event.entity.living.LivingEvent` | `net.neoforged.neoforge.event.entity.living.LivingEvent` |
| `net.minecraftforge.event.entity.player.PlayerInteractEvent` | `net.neoforged.neoforge.event.entity.player.PlayerInteractEvent` |
| `net.minecraftforge.client.event.ScreenEvent` | `net.neoforged.neoforge.client.event.ScreenEvent` |
| `net.minecraftforge.api.distmarker.Dist` | `net.neoforged.api.distmarker.Dist` |
| `new ResourceLocation(ns, path)` | `ResourceLocation.fromNamespaceAndPath(ns, path)` |
| Mixin `m_7023_` / `m_6688_` / `m_8097_` | `travel` / `getControllingPassenger` / `defineSynchedData` |

---

## 5. 风险登记

| # | 风险 | 影响 | 概率 | 应对 |
|---|------|------|------|------|
| 1 | TLM 1.21.1 的 `TaskDataKey` 改成 Codec | `DriveData` 重写，工作量 +1 天 | 中 | M4 反编译先确认 |
| 2 | Diorama 没有 1.21.1 版本 | 删除 Diorama 联动 | 高 | 直接砍，不影响核心 |
| 3 | Xaero 1.21.1 内部类大改 | 地图右键入口重写 | 高 | 后置到 2.0.x |
| 4 | `MapDecoration` record 化 / `LevelChunkSection.maybeHas` 变化 | 地图读取、岩浆扫描小改 | 中 | 编译期暴露，逐个改 |
| 5 | NeoForge 21.1 的 `ServerTickEvent` 结构 | 1 个文件小改 | 低 | 已知 |
| 6 | ModDevGradle 配置试错 | M1 多花半天 | 中 | 用官方模板起步 |
| 7 | 1.21.1 客户端/服务端联调 | 网络包注册问题 | 低 | 单机先通，再联机 |

---

## 6. 时间表

| 阶段 | 内容 | 预计 |
|------|------|------|
| M0 | 准备 | 0.5 天 |
| M1 | 构建骨架 | 0.5–1 天 |
| M2 | 代码迁移 | 2–3 天 |
| M3 | Mixin | 0.5–1 天 |
| M4 | TLM API | 1–2 天 |
| M5 | 联动模组（可后置） | 2–3 天 |
| M6 | 实测 | 1–2 天 |
| M7 | 发布 | 0.5 天 |
| **合计** | 不含联动 | **约 6–10 天** |
| | 含联动 | 约 8–13 天 |

---

## 7. 不需要改的部分

- **飞行算法**：`FlightPilot` / `FlightSteering` / `FlightCollision` / `FlightProgress` / `LocalFlightPath` / `FlightMotionPolicy` 只用 `Vec3`、`BlockPos`、`AABB`、`Mth` 等纯 MC API，1.21.1 基本不变；
- **命令逻辑**：Brigadier API 稳定；
- **语言文件**：键不变，`pack_format` 不影响 lang；
- **图标与资源包结构**：`assets/maid_driver` 原样保留。

---

## 8. 分支与发布策略

- **分支**：`1.21.1-neoforge`，不合并回 `main`；
- **版本号**：`2.0.0`，tag `2.0.0-neoforge`；
- **1.20.1 线**：`main` 继续维护，1.1.x 补丁不受影响；
- **发布**：CurseForge / Modrinth 同一项目新增 1.21.1 + neoforge 的版本文件，不新建项目；
- **CI**：1.21.1 分支单独的 workflow，避免 `main` 的 tag 触发 1.20.1 构建。