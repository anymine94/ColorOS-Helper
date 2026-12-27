# ColorOS 助手 (ColorOS Helper)

适用于 **ColorOS 14 / 15**（实测机型：OPPO Find N3 `CPH2499`，Android 14，Root + Magisk + LSPosed 2.2+）的多合一 Xposed / LSPosed 增强模块与快捷助手，采用 **Modern Xposed API 101**（`io.github.libxposed`）与 **静态作用域（`staticScope=true`）** 设计。

## 核心功能

### 1. 国内版时钟「法定节假日 / 工作日闹钟」解锁与动态同步
- **作用域**：`com.coloros.alarmclock`
- 解锁移植版 ColorOS 15 国内时钟在国际版系统中的 **法定节假日 / 工作日闹钟** 模块。
- **动态年度自动同步**：从 [NateScarlet/holiday-cn](https://github.com/NateScarlet/holiday-cn) 动态拉取当年及次年（`2026..(currentYear + 1)`）中国法定节假日与调休安排（含内置离线回退），自动补全并去重写入时钟 `alarm_holiday` 表。
- **免 Root 跨进程写入桥接**：通过主进程 `BroadcastReceiver` + `ContentResolver` 直接写入时钟数据库（附带 `su -mm` + `SQLiteDatabase` 回退）。

### 2. CVE-2025-10184 短信 / 电话存储漏洞防护
- **作用域**：`com.android.providers.telephony`
- 拦截第三方非系统应用对 `PushMessageProvider`、`PushShopProvider`、`ServiceNumberProvider` 的越权 `query / insert / update / delete` 调用。
- 拦截时自动弹出 Toast 提示，并将详细调用包名、操作与 URI 记录至：
  `/storage/emulated/0/Android/data/com.android.providers.telephony/files/yuu.log`

### 3. 独立 Google 圈定即搜与快捷助手
- **独立圈搜引擎**：基于 Android `IVoiceInteractionManagerService.showSessionFromSession` 触发 Google 圈定即搜（无需安装 MiCTS，不依赖 Google 机型伪装或 Flag 修改）。
- **状态栏快捷磁贴（`CircleTile`）**：点击自动收起通知栏并触发圈定即搜，支持一键请求添加到快捷设置面板。
- **智能侧边栏入口（`CircleActivity` / `CircleLauncherAlias`）**：抽屉默认仅保留「ColorOS 助手」单图标，可在主界面开关随时启用/隐藏独立的「圈定即搜」桌面与侧边栏入口，点击直接触发而不打开设置页。
- **ColorOS 14 电源键双击适配**（作用域：`system` / 系统框架）：
  - 针对 ColorOS 14 `SinglePowerKeyMonitor$OplusPowerKeyRule` 进行精确适配，默认关闭且仅在亮屏解锁状态生效，完整保留单击息屏/亮屏、长按电源键、SOS 5 连按、电源+音量键组合与息屏双击音量下键启动相机。
  - 支持 16 种可自定义动作：Google 圈定即搜、Google 助理、截屏、手电筒、相机、微信/支付宝扫一扫及付款码、任意已安装应用（带图标选择器）、自定义包名/Activity、自定义 Intent 与 Tasker 任务等。
  - 完整中文设置界面（支持浅色/深色主题跟随系统、JSON 配置导入导出与恢复默认、诊断信息面板）。

### 4. APKS / 分包安装器
- **支持格式**：`.apks`、`.xapk`、`.apkm` 与单/多分包 `.apk`。
- **双入口安装**：
  - 在文件管理、微信、浏览器中通过「打开方式」或「分享」直接选择 **APKS 安装器**。
  - 进入「ColorOS 助手」主界面点击 **打开 APKS 安装器（自选文件）** 手动多选文件安装。
- **安装方式**：自动解压并展示应用名、包名、版本及各分包大小（支持逐个勾选/取消），支持标准 `PackageInstaller` 多分包会话安装与可选 Root 静默安装（`pm install-create` / `install-write` / `install-commit`）。

### 5. 折叠屏内外屏显示一键切换
- 基于 OPPO Find N3 的 `DeviceStateManager` 实现（需 Root 权限）：
  - **锁定外屏（`TENT` / `CLOSED`）**：展开状态下也仅使用外屏显示并熄灭内屏。
  - **锁定内屏（`OPENED`）**：强制使用内屏显示。
  - **恢复自动（`reset`）**：恢复系统默认折叠屏切换逻辑。
- 提供主界面卡片按钮、状态栏快捷磁贴（`ScreenSwitchTile`）及快捷助手电源键双击动作（`screen_switch`）三种触发入口。

## 模块作用域（静态声明）

模块在 `META-INF/xposed/module.prop` 中启用了 `staticScope=true`，仅需以下 3 个作用域（无需勾选 `android`）：
- `system`（系统框架 `system_server`，用于电源键双击适配）
- `com.coloros.alarmclock`（时钟，用于节假日闹钟解锁与同步）
- `com.android.providers.telephony`（电话/短信存储，用于 CVE-2025-10184 防护）

## 构建方式

环境要求：JDK 17+（推荐 JDK 21）、Android SDK（`compileSdk 36` / `targetSdk 34`）、Gradle 9.0。

```powershell
$env:JAVA_HOME = "C:\tools\jdk-21"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
gradle :app:assembleDebug
```

输出 APK 路径：`app/build/outputs/apk/debug/app-debug.apk`

## 开源致谢

- [MiCTS](https://github.com/parallelcc/MiCTS)（GPL-3.0）：独立圈定即搜触发机制研究参考
- [holiday-cn](https://github.com/NateScarlet/holiday-cn)：中国法定节假日与调休数据来源
- [ColorOS-CVE-2025-10184](https://github.com/yuuouu/ColorOS-CVE-2025-10184)：漏洞研究与防护思路参考

## 许可证

本项目基于 [GNU General Public License v3.0](LICENSE) 开源。
