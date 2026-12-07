# Silent

**让应用在后台安静下来。** 一个基于 libxposed API 102 的 LSPosed 模块，面向 Android 17 / HyperOS 4。

Silent 在 `system_server` 里拦截应用行为，不改系统权限数据库、不冻结进程、不杀后台：权限只在检查入口回答「允许 / 拒绝 / 忽略」，唤醒锁与定时任务在获取和投递前丢弃。

## 功能

- **模块层权限**：Hook framework 权限检查，任意保护级别都可设为允许 / 拒绝 / 忽略；不使用系统 `grantRuntimePermission` / `revokeRuntimePermission`，撤销权限不会杀进程。
- **唤醒锁拦截**：按应用（uid）与 tag 拦截 `PowerManagerService` 的 acquire；系统 UID 也会采集，但只支持按标签拦截，列表中以「系统」/「【系统】」标记，避免误关整组系统锁。
- **定时任务拦截**：在 `AlarmManagerService` 的排程与投递两处拦截；支持「拦截全部」和按 `TYPE · tag` 分组；系统 UID 同样只支持按标签拦截。
- **分身独立**：策略按 `uid/<uid>/…` 存储，主应用与分身互不影响。
- **统计与诊断**：拦截排行、唤醒次数、Hook 锚点、权限运行时诊断、上次崩溃记录。模块侧拦截记录默认关闭，可在配置页打开「拦截记录（测试用）」后重现并确认拦截；关闭时 Hook 拒绝路径不累加计数。

## 支持范围

| 项目 | 要求 |
| --- | --- |
| 系统 | Android 17（API 37）/ HyperOS 4 |
| 框架 | LSPosed，libxposed API 102 |
| 架构 | arm64-v8a |
| 作用域 | 仅「系统框架」（`system`） |

其他 Android 版本、其他 ROM 未适配，锚点可能全部失效。

## 实现方式

1. **注入**：模块入口在 `system_server` 启动时安装 Hook，方法均按「类名 + 方法名 + 参数形状」动态查找，不硬编码偏移。
2. **策略**：App 通过 libxposed remote preferences 写入 `uid/<uid>/…` 键，注入侧监听变更并维护权限、唤醒锁、闹钟三张匹配表；统计、应用清单和分身权限经 App 私有 `ContentProvider` 回传到私有 SharedPreferences，不再写入 `Settings.Global`。
3. **拦截**：权限在 `PermissionService` 检查处返回结果，「忽略」同时写 AppOps `MODE_IGNORED`；唤醒锁在 acquire 前判断 uid/tag；闹钟在排程与投递时按 key 丢弃。

不修改系统分区文件，不依赖 Magisk 模块，停用模块并重启即可恢复系统原行为（AppOps 的「忽略」需在应用内还原）。

## 安装

1. 安装 APK。
2. 在 LSPosed 中启用 **Silent**，作用域只勾选 **系统框架**。
3. 重启一次 `system_server`（或整机重启）。首次安装必须重启；之后覆盖安装支持热重载。
4. 打开应用，设置页确认 LSPosed 版本、`API 102`、Hook 锚点与统计刷新正常。

## 构建

需要 JDK 21、Android SDK `platforms;android-37.2`、`build-tools;37.0.0`。

```bash
export JAVA_HOME=/path/to/jdk21
./gradlew :app:assembleRelease
```

产物：`app/build/outputs/apk/release/app-release.apk`。

## 已知限制

- 仅支持 Android 17 / HyperOS 4；系统升级后 Hook 锚点需要重新核对。
- 「拒绝」只影响 framework 权限检查，应用未处理 `SecurityException` 时会自行崩溃。
- 停用模块后权限立即恢复，但「忽略」写入的 AppOps 记录会保留，需在应用内还原。
- 只覆盖经过 framework / `system_server` 的检查；`INTERNET` 等安装期权限与 native 层校验无法拦截。
- 系统 UID（`uid < 10000`）参与唤醒锁与闹钟采集，但只支持按标签拦截；界面会用「系统」/「【系统】」标记，且不提供「拦截全部」，避免误关系统服务。系统 UID 的权限与 AppOps 不在界面开放。
- 同一 UID 下的多个包在应用列表中合并为「共享合集」；搜索会跨分类定位到合集。合集内的唤醒锁/定时器策略仍按 UID + 标签生效，不能按包名隔离。
- 唤醒次数与持锁时间读取系统 `BatteryStats` 的内部接口；不同 HyperOS 版本若改动该接口，会显示「BatteryStats unavailable」，不影响拦截本身。被模块丢弃的唤醒锁不会写入 BatteryStats，必须开启「拦截记录（测试用）」后才能在详情页看到模块侧拦截计数。应用列表与统计均为按需刷新，不保证后台实时。
- 「重置统计」会把当前 BatteryStats 记为基线，之后显示的是重置后的增量，不会删除系统原始累计值。`WindowManager/display*` 属于显示/相机链路保护锁，所有 UID 均不会被拦截。

## 版本

当前 `0.5.3`，在 0.5.2 的基础上把共享 UID 应用收束为合集，增加系统唤醒锁/定时器的危险确认，并完成第 5 节安全与功耗修复：权限总开关、按需统计、事件驱动刷新与系统关键标签保护。此前的版本为闭源内部迭代，仓库历史从 0.5.0 开始。


## 许可证

[Apache License 2.0](LICENSE)，第三方声明见 [NOTICE](NOTICE)。

- AndroidX / Jetpack Compose：Apache-2.0
- libxposed API / service：Apache-2.0
- Miuix：许可证见其上游仓库

实现思路参考了 [Thanox](https://github.com/Tornaco/Thanox)（Apache-2.0）与 [NoWakeLock](https://github.com/NoWakeLock/NoWakeLock)（GPL-3.0）的公开文档与行为，**未复制其源代码**。NoWakeLock 的 GPL 代码未进入本项目；若后续复用，本项目需整体改为 GPL-3.0。
