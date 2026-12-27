# 更新日志 (Changelog)

## v1.4.0 (2026-12-27)
- **修复国内版时钟法定工作日闹钟在周末误响的问题**：
  - 定位根因为 Android 14 ART AOT 将 `f7.w.m(Context)` 内联进排期方法 `t5.q2.V`，导致方法 Hook 被绕过。
  - 新增静态缓存字段强制覆写（`f7.w.b=true`、`f7.w.c=false`），并在 Modern Xposed API 下对 `t5.q2.V` / `t5.q2.U` 执行 `deoptimize`，彻底修复排期过滤。
  - 补充 `l8.b.b`、`f7.f.g`、`f7.w.m/d` 的 Hook 状态日志。
- **新增折叠屏内外屏显示一键切换**：
  - 基于 Find N3 `DeviceStateManager` 支持一键切换「强制外屏（展开也用外屏）/ 恢复自动」、锁定外屏、锁定内屏。
  - 新增状态栏快捷磁贴 `ScreenSwitchTile` 与快捷助手电源键双击动作 `screen_switch`。

## v1.3.0 (2026-12-16)
- **新增 APKS / 分包安装器**：
  - 支持 `.apks` / `.xapk` / `.apkm` / `.apk` 解析与分包勾选安装，注册系统「打开方式」（`VIEW`）与「分享」（`SEND`）入口，并在主界面提供自选文件入口。
  - 支持标准 `PackageInstaller` 多分包会话安装及可选 Root 静默安装。
- **优化应用抽屉图标**：
  - 抽屉默认仅保留「ColorOS 助手」单图标，通过 `CircleLauncherAlias` 提供主界面开关，可随时启用或隐藏独立的「圈定即搜」桌面/侧边栏图标。

## v1.2.0 (2026-12-16)
- **新增 / 合并 ColorOS 快捷助手**：
  - 独立 Google 圈定即搜引擎（`IVoiceInteractionManagerService.showSessionFromSession`，无需依赖 MiCTS）。
  - 状态栏快捷设置磁贴（`CircleTile`）与 ColorOS 原生智能侧边栏独立入口（`CircleActivity`）。
  - 完整中文快捷设置页面（`QuickSettingsActivity`），支持深色/浅色主题跟随系统、16 种动作、应用图标选择器、JSON 导入导出与故障诊断。
- **ColorOS 14 电源键双击适配**：
  - 适配 ColorOS 14 `SinglePowerKeyMonitor$OplusPowerKeyRule` 与 `Settings.Global` 配置同步，修复 `this$0` 指向 `SinglePowerKeyMonitor` 导致无法获取 `Context` 的问题。
- **LSPosed Modern API 101**：
  - 迁移至 `io.github.libxposed:api:101.0.0` / `service:101.0.0`，采用 `META-INF/xposed/` 静态作用域配置（`system`、`com.coloros.alarmclock`、`com.android.providers.telephony`）。

## v1.1.x
- 新增 **CVE-2025-10184** 短信/电话存储漏洞实时拦截、Toast 提示与 `yuu.log` 审计日志记录。
- 优化国内版时钟节假日同步为动态年份自动拉取（`2026..(currentYear + 1)`），修复多进程重复写入问题。

## v1.0.x
- 初始版本：ColorOS 15 国内版时钟法定节假日 / 工作日闹钟解锁与 2026/2027 节假日同步。
