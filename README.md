# Silent

基于 **libxposed API 102** 的 LSPosed 模块，面向 **Android 17 / HyperOS 4**，提供三类能力：

1. **模块层权限管理**：不调用系统的 `grantRuntimePermission` / `revokeRuntimePermission`，而是 Hook framework 的权限检查入口，对任意保护级别的权限返回「允许 / 拒绝 / 忽略」。系统授权保持原样，因此不会因为撤销权限杀掉应用。
2. **唤醒锁与定时器拦截**：在 `PowerManagerService` 获取唤醒锁前拦截（只针对应用 uid，系统锁不碰）；在 `AlarmManagerService` 排程与投递两处拦截应用闹钟。
3. **Miuix 界面**：Compose + Miuix（`miuix-ui-android`），包含应用列表、应用详情、统计、设置与诊断信息。

当前版本：`0.5.0`（首个公开版本，Release 构建），仅支持 Android 17（API 37）/ HyperOS 4，许可证 Apache-2.0。

> **版本说明**：0.5.0 之前有 1.0.0–1.3.6 共 10 个闭源内部迭代版本，只保留了 APK，源码从未做版本控制、无法恢复，因此仓库历史从 0.5.0 开始；版本号在公开时重置，0.5.0 对应内部 1.3.6。

---

## 1. 工程结构

```
Silent/
├── app/src/main/
│   ├── java/io/github/dawndream0/silent/
│   │   ├── SilentApp.kt              # Application，注册 XposedService 监听
│   │   ├── core/                     # 不依赖 Xposed 的纯逻辑，App 与注入侧共用
│   │   │   ├── Policy.kt             # 策略键、四态、快照与解析
│   │   │   ├── PolicyStore.kt        # App 侧写 remote preferences
│   │   │   ├── PermissionCatalog.kt  # 全量权限枚举 + 中文标签
│   │   │   ├── SpecialAccessCatalog.kt
│   │   │   └── Stats.kt              # 统计 JSON 模型
│   │   ├── xposed/                   # 仅 system_server 中执行
│   │   │   ├── SilentModule.kt       # 模块入口（java_init.list 注册）
│   │   │   ├── SystemServerHooks.kt  # 安装入口
│   │   │   ├── PolicyRepository.kt   # 读取策略、权限匹配表、AppOps 对账
│   │   │   ├── WakeLockHook.kt
│   │   │   ├── AlarmHook.kt
│   │   │   ├── PermissionHook.kt
│   │   │   ├── PermissionBridge.kt   # 仅升级时修复早期版本的真实撤销
│   │   │   ├── HookGate.kt           # 对账查询时绕过自己的权限 Hook
│   │   │   ├── AppInventory.kt       # 枚举分身 + 发布已授予权限
│   │   │   ├── AppOpsBridge.kt
│   │   │   ├── StatsReporter.kt      # Settings.Global 统计与心跳
│   │   │   ├── Diagnostics.kt
│   │   │   ├── Reflect.kt
│   │   │   └── SystemContext.kt
│   │   └── ui/                       # Miuix Compose 界面
│   └── resources/META-INF/xposed/
│       ├── module.prop               # minApiVersion/targetApiVersion=102
│       ├── java_init.list            # io.github.dawndream0.silent.xposed.SilentModule
│       └── scope.list                # system
├── build.gradle.kts
└── settings.gradle.kts
```

### 数据流

```
App UI ──写──> remote preferences("policy") ──框架推送──> system_server PolicyRepository
                                                              │
                              ┌───────────────────────────────┼────────────────────────┐
                              ▼                               ▼                        ▼
                    Hook 权限检查返回值           AppOpsManager.setMode      Hook 快照
                    (允许/拒绝/忽略)              (仅「忽略」用)              WakeLock / Alarm
                              │
              系统授权保持原样，不做 grant/revoke
                              │
system_server ──Settings.Global("silent_apps"/"silent_perms"/"silent_stats"/"silent_heartbeat")──> App UI
```

remote preferences 在注入进程中只读，因此「App → system_server」走 remote prefs，「system_server → App」走 `Settings.Global`（普通应用可读、system_server 可写），避免自定义 Binder 服务受 SELinux `service_manager` 限制。

---

## 2. 构建

已验证环境：

| 组件 | 版本 |
| --- | --- |
| JDK | Temurin 21 |
| Gradle | 9.9.3 |
| AGP | 9.5.3 |
| Kotlin Compose 编译器插件 | 2.4.21 |
| compileSdk | 37（`compileSdkMinor = 2`，即 android-37.2） |
| minSdk / targetSdk | 37 / 37 |
| Compose BOM | 2026.12.00 |
| Miuix | 0.9.5-rc04 |
| libxposed api / service | 102.0.0 |

```bash
export JAVA_HOME=/path/to/jdk21        # 必须是 JDK 21
export PATH="$JAVA_HOME/bin:$PATH"

# 方式一：直接调用已安装的 Gradle 9.9.3
gradle :app:assembleRelease --console=plain

# 方式二：使用仓库脚本
JAVA_HOME=/path/to/jdk21 ./scripts/build.sh
```

产物：`app/build/outputs/apk/release/app-release.apk`（R8 + 仅 arm64-v8a，约 2.5 MB）。

> 若网络经过 TLS 代理，需要让 Java 信任系统 CA：
> `export JAVA_TOOL_OPTIONS="-Djavax.net.ssl.trustStore=/etc/ssl/certs/java/cacerts -Djavax.net.ssl.trustStorePassword=changeit"`。
>
> 仓库不包含 APK、签名文件与 `local.properties`；构建产物见 GitHub Releases。

---

## 3. 安装与启用

1. 安装 APK。包名已改为 `io.github.dawndream0.silent`，与旧 APPMod 不兼容，需先卸载旧版；首次安装后重启一次 system_server。
2. 在 LSPosed 中启用 **Silent**。
3. 作用域只勾选 **系统框架**（`system`）。模块的 `scope.list` 已固定为 `system`，不需要勾选其他应用。
4. 重启设备（或重启 system_server）。
5. 打开 Silent，顶部应显示 LSPosed 版本与 `API 102`，设置页「Hook 锚点」应出现 `PowerManagerService.acquire`、`AlarmManagerService.setImplLocked`、`PermissionService` 等条目，心跳显示在线。

> 模块 UI 本身不依赖注入：即使 system_server 未注入，App 也能打开并显示「未连接/未注入」状态。

---

## 4. 功能说明

### 4.0 策略键：一切以 uid 为单位

0.5.0 起所有策略键从 `pkg/<pkg>/…` 换成 `uid/<uid>/…`，因为应用分身与主应用**同包名、不同 uid**。只有按 uid 存，分身才能拥有和主应用完全独立的权限、唤醒锁与闹钟策略。

`uid/<uid>/pkg` 只作为包名提示（system_server 侧也能用 `PackageManager.getNameForUid` 反查），不参与匹配。

### 4.1 权限（模块层拦截，四态）

- 应用详情页列出该应用清单里**申请的全部权限**（`requestedPermissions` 逐项枚举），按「危险 → 普通 → 签名/特权」排序并按中文分组；`WAKE_LOCK`、`FOREGROUND_SERVICE` 这类普通权限也会出现。另列特殊访问。
- **不再使用开关**，改为 Thanox 风格的「点行展开选项」：点权限名后出现横向可滚动的选项组，选中即写策略、自动收起，当前值高亮。
- **0.5.0 起不再写系统授权**：`reconcile` 不再调用 `grantRuntimePermission` / `revokeRuntimePermission` / `updatePermissionFlags`。所有状态由 `PermissionHook` 在 framework 权限检查处直接回答：
  - **默认**：放行给系统，由系统真实授权状态决定。
  - **允许**：无论系统是否授予，都返回 `PERMISSION_GRANTED`。签名/特权权限也能「允许」，绕过的是 framework 检查。
  - **拒绝**：无论系统是否授予，都返回 `PERMISSION_DENIED`。任何保护级别都能拒绝，不会撤销系统授权，也不会杀进程。
  - **忽略**：模块层直接返回 `PERMISSION_DENIED`，同时尽量把该权限对应的 AppOps 设为 `MODE_IGNORED`。这样即使 HyperOS 的 AppOps 没有兜住某个能力，也不会退化成「允许」；只有存在 `permissionToOp` 映射的权限才显示此项。
- 真机核对过的入口（`dexdump` 提取，非推测）：
  - `com.android.server.permission.access.permission.PermissionService#checkPermission(String pkg, String perm, String deviceId, int userId)`、`#checkUidPermission(int uid, String perm, String deviceId)`
  - `PermissionManagerService` / `PermissionManagerService$PermissionManagerServiceInternalImpl` / `PermissionManagerServiceInterface`
  - `PackageManagerService#checkPermission(String,String,int)`、`IPackageManagerBase`、`ComputerEngine`
  - `android.app.ActivityManager#checkComponentPermission(String,int,int)`、`#checkUidPermission(String,int)`
  - 另含 AMS / ATM 等共 10 个类，安装时逐类显示锚点状态。
- **防止应用改回**：模块的回答只取决于自己的策略，与应用在系统里申请到什么授权无关；应用调用 `requestPermissions` / `revokeSelfPermission` 改变的是系统状态，检查时仍按模块策略返回。
- **升级修复**：早期内部版本曾用真实撤销，升级后 `migrateRealState` 会把这些被撤销的危险权限一次性还给系统（标记 `Settings.Global.silent_perm_migrated`），之后不再触碰系统授权。
- **还原**：详情页「恢复该应用全部设置」把该 uid 的权限写回默认，权限立即交还系统；不再需要等系统重新授予。
- 边界：`INTERNET`、`WAKE_LOCK` 这类普通权限系统不在运行时检查，选「拒绝」只影响显式权限检查，不会真的断网或阻止持锁——这类能力要配合对应的功能开关（唤醒锁拦截等）。
- 安全边界：`uid < 10000` 的系统 uid 不参与策略匹配。

### 4.2 应用分身

- 普通 App 无法枚举其他用户的包，由 system_server 侧的 `AppInventory` 负责：`UserManager.getUsers()` → 失败退回 `getUserProfiles()` → 再兜底探测 HyperOS 分身常用的 user **999**，用 `getInstalledPackagesAsUser(...)` 逐用户枚举。结果 `[{"u":uid,"p":pkg}]` 写入 `Settings.Global.silent_apps`。
- 启动后 20s 首次发布，之后每 **60 秒**刷新一次。
- 同时发布 `Settings.Global.silent_perms`：每个分身 uid 已被系统授予的**危险权限**列表，来自该用户的 `PackageInfo.requestedPermissionsFlags`。UI 每 5 秒读取，所以分身详情页能显示「系统已授予 / 未授予」，普通权限显示「安装时授予」，签名类仍为未知。
- UI 侧每 30 秒合并实例列表，分身在列表里带「分身」徽标，标题后缀 `· 分身`。
- 分身与主应用**策略完全独立**：所有读写都走各自的 uid，互不影响。

### 4.3 唤醒锁（整包 / 按标签）

Hook 点（真机签名已核对）：`PowerManagerService#acquireWakeLockInternal(IBinder,int,int,String,String,WorkSource,String,int,int,IWakeLockCallback)` / `#releaseWakeLockInternal(IBinder,int)`。

- 按签名定位（首参 `IBinder`，按出现顺序取前两个 `String` 作为 `tag`、`packageName`，第三个 `int` 作为 uid），不硬编码参数下标；诊断页会打印 `uid@N`，真机可直接核对定位是否正确。
- 三级开关：**整包** `uid/<uid>/wakeLock`、**按标签** `uid/<uid>/wakeLock/<tag>`。
- 标签清单来自 system_server 的实际采集（`observeWakeLock(uid, tag)`），列表里出现的都是真机上跑出来的锁。
- 命中时跳过原方法，并把 `IBinder token` 记入 `ConcurrentHashMap`，对应 `release` 一并吞掉。
- 引用计数极端场景（策略开启前已持有同一 token、开启后又 acquire）可能造成一次锁泄漏，属已知限制。

### 4.4 定时器 / 闹钟（整包 / 按分组）

粒度是「类型 + `statsTag`」（真机 `Alarm` 同时有 `type:int` 与 `statsTag:String`，已核对）。同一 tag 合并为一行，未打 tag 的按类型归组。键：`uid/<uid>/alarm/<TYPE>|<tag>`、整包 `uid/<uid>/alarm`。

Hook 点（全部在 system_server）：

1. `AlarmManagerService#setImplLocked(Alarm)`：命中时不放进 AlarmStore，内核闹钟不会布防。
2. `#deliverAlarmsLocked(ArrayList, long)`：对策略开启前已排程的闹钟，投递前从触发列表移除。
3. `#deliverPendingBackgroundAlarmsLocked(ArrayList, long)`：覆盖后台投递路径。
4. `AlarmManagerService$DeliveryTracker#deliverLocked(Alarm, long)`：兜底，确保走不到 `mWakeLock.acquire()`。

被 4.4 拦截的应用不会收到闹钟广播。

### 4.5 系统 `*alarm*` 唤醒锁（已移除）

早期内部版本曾尝试在 `acquireWakeLockInternal` 里用 `WorkSource` 反查 owner，拦掉 AMS 投递闹钟时持有的系统 `*alarm*` 锁；现版本已完整删除：卡片、`uid/<uid>/alarmwl` 策略键、`alarmWakes` 计数、WorkSource 反查全部不再存在。

移除原因：真机开启「拦截全部定时任务」后该计数长期为 0，说明这条路径实际没有命中；同时它需要吞掉系统锁的 release，引用计数错位时可能导致投递期间提前休眠。闹钟本身已在 4.4 的排程/投递阶段被丢弃，不再需要额外一层。

旧版本写入的 `alarmwl` 键在升级后会被解析器直接忽略，不需要手动清理。

### 4.6 列表、排行与统计

- **应用列表排序**：顶部「排序」提供名称 / 唤醒最多 / 拦截最多 / 最近活跃四种；右侧固定显示该实例的**唤醒次数**和**累计持锁时长**（`formatCount` 压缩成 1.2k），已配置的应用另外显示拦截次数。
- **唤醒时长**：`StatsReporter` 在 `acquireWakeLockInternal` 记录每个 token 的开始时间，在 `releaseWakeLockInternal` 累加时长到 uid 与 tag；被拦截的 acquire 会立刻丢弃开始标记，不计入持锁时间。单个 uid 的累计值在详情页「累计持锁」中展示。
- **拦截排行只统计已配置应用**：`StatsScreen` 先按 `policy.apps[uid].isConfigured` 过滤，再按拦截总量排序；未配置的应用即使有唤醒也不会上榜。每行带排名、占比进度条和分类明细。
- **详情页统计**：唤醒次数 / 累计持锁 / 拦截总计 / 最近活跃四格 + 锁、闹、权、特的分类计数，下面是该 uid 的最近拦截事件。
- **闹钟标签**：列表直接显示 `TYPE · *walarm*:xxx` / `TYPE · *alarm*:xxx` 原始标签。`*walarm*:` 是唤醒闹钟，`*alarm*:` 是非唤醒闹钟，都是 AlarmManager 的 `statsTag`，不是系统 WakeLock 名。0.5.0 起不再折叠成中文类型。
- **重置统计**：设置页「统计数据 → 重置统计」会清空唤醒、拦截、权限、特殊访问计数和最近拦截事件，不删除任何应用策略。适合覆盖安装或热重载后确认新逻辑是否生效。
- 统计键全部按 uid，分身单独计数；`Settings.Global` 单文档控制在约 40 KB（最多 50 个活跃应用、每应用 15 个锁 tag / 8 个闹钟分组），避免 Binder 事务超限。

### 4.7 真机锚点核对（HyperOS 4 / OS4.0.6.0.XODCNXM 实测）

以下签名用 `dexdump` 从真机 `services.jar` / `framework.jar` 提取，非推测：

| 目标 | 签名 | 状态 |
|---|---|---|
| `PowerManagerService` | `acquireWakeLockInternal(IBinder,int,int,String,String,WorkSource,String,int,int,IWakeLockCallback)` | 一致 |
| `PowerManagerService` | `releaseWakeLockInternal(IBinder,int)` | 一致 |
| `AlarmManagerService` | `setImplLocked(Alarm)`、`setImplLocked(...)` 15 参重载 | 一致 |
| `AlarmManagerService` | `deliverAlarmsLocked(ArrayList,long)`、`deliverPendingBackgroundAlarmsLocked(ArrayList,long)` | 一致 |
| `AlarmManagerService$DeliveryTracker` | `deliverLocked(Alarm,long)` | 一致 |
| `Alarm` | `packageName`、`sourcePackage`、`statsTag`（String），`type`（int） | 一致，按 `type+statsTag` 分组 |
| `PermissionService`（新 access 架构） | `checkPermission(String,String,String,int)`、`checkUidPermission(int,String,String)` | **新增目标** |
| `PermissionManagerService` | `checkPermission(String,String,String,int)`、`checkUidPermission(int,String,int)`、`grantRuntimePermission(...)`、`revokeRuntimePermission(...)`、`updatePermissionFlags(...)` | 一致 |
| `PackageManagerService` / `IPackageManagerBase` | `checkPermission(String,String,int)` / `checkUidPermission(String,int)` | **新增目标** |
| `ComputerEngine` | `checkUidPermission(String,int)` | 新增目标 |
| `ActivityManagerService` / `ActivityTaskManagerService` / `ActivityManagerStructured` | `checkPermission(...)` | 新增目标 |
| `android.app.ActivityManager` | `checkComponentPermission`（4/5 参，PUBLIC STATIC）、`checkUidPermission(String,int)`（PUBLIC STATIC） | 新增目标 |
| `android.permission.PermissionManager` | `grantRuntimePermission(String,String,UserHandle)`、`revokeRuntimePermission(String,String,UserHandle,String)`、`updatePermissionFlags(String,String,int,int,UserHandle)` | 授权/撤销真实入口 |

**与 AOSP 的关键差异（决定了本版实现）**

1. AOSP 的 `com.android.server.pm.permission.PermissionManagerServiceImpl` 在 HyperOS 4 中**不存在**，权限逻辑迁到 `com.android.server.permission.access.permission.PermissionService`。
2. `revokeRuntimePermission` / `updatePermissionFlags` 已从 `IPackageManager` 迁到 `android.permission.IPermissionManager`；客户端侧统一走 `android.permission.PermissionManager`（隐藏 API，模块内用反射调用）。因此撤销/改标记不经过 `IPackageManager`，必须经 `PermissionManager` 或直接反射 `PermissionService`。
3. `AlarmManagerService` 的投递列表来自 `AlarmStore.removePendingAlarms(long)`，因此在投递列表中删除元素是**最终生效**的，不会被循环重投；HyperOS 另有 `isNeedCachedAlarmForAurogon`、`isUidFrozen`、`isBackgroundRestricted` 前置过滤。

### 4.8 统计与诊断

- system_server 每 10 秒把计数器、Top 应用、Hook 锚点状态、最近 30 条事件写入 `Settings.Global`：
  - `silent_stats`：JSON
  - `silent_heartbeat`：毫秒时间戳
- App 每 5 秒读取并展示；关闭「统计与心跳」后仍写心跳，便于区分“模块未激活”和“统计关闭”。
- 设置页展示每个 Hook 锚点是否找到及其签名，便于在 HyperOS 4 上核对。

---

## 5. 验证清单（真机）

由于当前开发环境没有 Android 设备，以下项目需要在 HyperOS 4 真机上确认：

```bash
# 1. 模块是否加载进 system_server
adb logcat -s Silent LSPosed
# 期望：Silent loaded in system_server (systemServer=true) api=102

# 2. Hook 锚点
adb shell dumpsys activity service SystemServer  # 或直接看 App 设置页「Hook 锚点」
adb logcat -s Silent | grep -E "hook|failed|anchor"

# 3. 唤醒锁拦截
adb shell dumpsys power | grep -i "wake lock"   # 对比拦截前后目标应用条目
adb logcat -s Silent | grep "wl"

# 4. 定时器拦截
adb shell dumpsys alarm | grep -A3 <包名>
adb logcat -s Silent | grep "alarm"

# 5. 权限模块级拦截
adb shell dumpsys package <包名> | grep -A2 "runtime permissions"   # 系统授权应保持原样
adb shell appops get <包名> <op>                                    # 「忽略」才会看到 ignore
adb logcat -s Silent | grep -E "perm|PolicyContext"
```

建议先在**可随时恢复**的测试应用上验证「禁止相机/定位」与「拦截唤醒锁」，确认系统行为符合预期后再用于常用应用。

---

## 6. 已知限制与风险

1. **停用模块后权限自动恢复，但 AppOps 忽略会留下**：0.5.0 不再改系统授权，所以 LSPosed 停用模块或取消 root 后，权限立即回到系统原本的授予状态，不需要手动还原。唯一残留是「忽略」写入的 AppOps `MODE_IGNORED`（0.5.0 起「忽略」同时由模块层拒绝，停用后才会回到系统状态），停用前请用「还原全部」清掉。
2. **仅 Android 17 / HyperOS 4**：`minSdk=37`；低版本无法安装。锚点已按 `OS4.0.6.0.XODCNXM` 核对，系统大版本升级后需重新核对。
3. **运行时锚点发现**：所有 Hook 方法均按类名 + 方法名 + 参数形状动态匹配；若 HyperOS 4 修改了方法名或签名，设置页会显示对应锚点失败，需要按日志调整。
4. **拒绝不再杀进程**：0.5.0 的拒绝只在 framework 权限检查处返回 DENIED，应用进程不会被系统杀死；如果应用自己没处理 `SecurityException`，崩溃由应用自身负责。
5. **拦截覆盖范围**：只覆盖经过 framework / system_server 的权限检查。`INTERNET`、`WAKE_LOCK` 这类系统不做运行时检查的普通权限，以及部分厂商在 native 层直接校验的能力，模块无法拦截。
6. **已排程闹钟的首次唤醒**：策略开启前已经布防的内核闹钟可能仍会唤醒设备一次，但不会向应用投递，也不会产生 `*alarm*`；之后不再布防。
7. **唤醒锁引用计数**：极端 acquire/release 交错场景可能有一次锁残留（见 4.2）。
8. **remote prefs 推送依赖框架**：已同时使用监听与 10 秒轮询/重新获取兜底；若所用 LSPosed 版本不支持 remote preferences，设置页会显示 `RemotePreferences: unavailable`。
9. **系统应用**：`uid < 10000` 的应用不显示在列表中；`android` 包不参与唤醒/闹钟拦截；其他系统应用可配置，但可能影响系统稳定性。
10. **广播唤醒**：拦掉闹钟和唤醒锁后，冻结类模块常看到「广播」原因的解冻次数上升。这不是模块漏拦：厂商推送（MiPush 等）和系统广播本身就是广播投递，不走 AlarmManager；应用不再被自己的闹钟周期性拉活后，每次广播都要单独解冻一次，原先被闹钟掩盖的广播就全部显形。要区分「唤醒次数真的变多」还是「归因从 alarm 迁到 broadcast」，看总唤醒次数与各原因占比，而不是只看广播这一栏。

---

## 7. 后续可扩展

- 定时器：增加 JobScheduler / WorkManager / JobService 拦截。
- 唤醒锁：白名单 tag。
- 权限：适配 HyperOS 后续版本可能再次调整 `permission.access` 架构；补充 `AccessCheckDelegate`、`UriGrantsManagerService` 等旁路入口。
- 分身：若真机上 `getInstalledPackagesAsUser` 被 HyperOS 拦截，改用 `IPackageManager` 反射逐用户查询。
- 统计：应用内历史曲线、导出日志。
- 热重载：首次安装仍需重启一次；之后覆盖安装会自动热重载，设置页也提供手动「立即热重载 system_server」。
- 构建：R8 Release（约 2.5 MB）。若以后需要兼容非 arm64 设备，再补 ABI；当前只保留 `arm64-v8a`。
- 若观察到广播唤醒占比升高，属于 AlarmManager 被拦后的路径迁移，不是模块漏拦；排查方法见第 6 节「广播唤醒」。

---

## 8. 许可证

Apache License 2.0。项目中未复制 Thanox / NoWakeLock 的源代码，仅参考其公开思路与 AOSP 行为。
