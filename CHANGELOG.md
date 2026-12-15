# 更新日志 (Changelog)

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
