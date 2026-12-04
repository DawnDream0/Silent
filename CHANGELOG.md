# 更新日志

## [0.5.0] - 2026-12-04

首个公开版本。此前的版本为闭源内部迭代，仓库历史从 0.5.0 开始。

### 功能

- **模块层权限**：Hook framework 权限检查入口，返回「允许 / 拒绝 / 忽略」，覆盖任意保护级别；不调用系统 `grantRuntimePermission` / `revokeRuntimePermission`，撤销权限不会杀进程。
- **权限目录**：枚举 `requestedPermissions`，按危险 / 普通 / 特殊分类；「忽略」同时写 AppOps `MODE_IGNORED` 并校验结果。
- **唤醒锁拦截**：按 uid 拦截应用 `acquire`，`uid < 10000` 的系统锁直接放行；支持按 tag 精细控制与拦截计数。
- **定时任务拦截**：`AlarmManagerService` 排程与投递两处拦截；支持「拦截全部」与按 `TYPE · tag` 分组。
- **应用分身**：策略按 `uid/<uid>/…` 存储，主应用与分身完全独立。
- **统计**：拦截排行、应用列表排序、详情页 2×2 统计、重置统计。
- **界面**：Miuix + Compose；设置页含 Hook 锚点、权限运行时诊断与「上次崩溃」记录。
- **热重载**：libxposed API 102，覆盖安装自动热重载；首次安装仍需重启一次。

### 构建

- R8 + 资源压缩，仅保留 `arm64-v8a`，Release APK 约 2.5 MB。
- 使用 debug 签名，证书 SHA-256：`80e20a79a3f086b792cda0c7b9b9fb07d92aa8cf642648e723459b6387fe85ee`。
