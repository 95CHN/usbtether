# USB 网络共享 · HyperOS

为小米 14（`houji` / HyperOS 3.0 / Android 16）做的**Miuix 原生界面** USB 网络共享工具。
单位宿舍没有宽带？手机插上电脑，自动把手机的移动网络共享给电脑，电脑即上网。

- **Miuix 原生 UI**：Jetpack Compose + [Miuix](https://github.com/compose-miuix-ui/miuix) 0.9.4（小米开源设计系统）
- **底部 NavigationBar 三 Tab**：主页（状态卡 / 设备信息 / 日志 / 开启按钮）、设置（自动开启 / 保活 / 深色模式 / 诊断 / 电池 / 自启动 / 关于）、关于（渐变页 + 作者 / 链接 / 版本）
- **深色模式**：跟随系统 / 深色 / 浅色 三选项，即时生效并同步状态栏图标
- 自动跟随深/浅色，HyperOS 风格自适应图标（含单色主题图标）
- 核心逻辑保留轻量 Java 实现（服务 / 磁贴 / root 命令引擎）

| 主页（深色） | 设置（深色） | 关于（深色） |
| --- | --- | --- |
| ![主页深色](docs/screenshots/主页-深色.png) | ![设置深色](docs/screenshots/设置-深色.png) | ![关于深色](docs/screenshots/关于-深色.png) |

| 主页（浅色） | 设置（浅色） | 关于（浅色） |
| --- | --- | --- |
| ![主页浅色](docs/screenshots/主页-浅色.png) | ![设置浅色](docs/screenshots/设置-浅色.png) | ![关于浅色](docs/screenshots/关于-浅色.png) |

![Toast](docs/screenshots/Toast提示.png)

![图标](docs/screenshots/应用图标.png)

## 功能对照

| 需求 | 实现 |
| --- | --- |
| 插上电脑自动开启 USB 网络共享 | 前台服务动态注册 `USB_STATE` sticky 广播，`connected && configured` 即触发开启 |
| MIUIX 外观 / 原生 Miuix UI | Compose + Miuix 组件：`TopAppBar` / `Card` / `NavigationBar` / `SwitchPreference` / `ArrowPreference` / `OverlaySpinnerPreference` / `BasicComponent` |
| 开启按钮首屏可见 | 主页 Tab 只放状态卡 / 设备信息 / 日志 / 底部开启按钮，无需滚动即可点击 |
| 设置项独立 Tab | 自动开启 / 后台保活 / 深色模式 / 诊断 / 电池白名单 / 自启动 / 关于 |
| 深色模式三选项 | `OverlaySpinnerPreference`：跟随系统 / 深色 / 浅色，实时切换并同步状态栏/导航栏图标颜色 |
| 关于页（渐变） | 紫色渐变背景 + 渐变应用图标 + 名称/版本 + 作者（95CHN / Deepseek-4.1 flash）+ `BasicComponent` 链接（GitHub 仓库 / GitHub 主页 / B 站）+ 版本信息，点击跳转浏览器 |
| 控制中心磁贴：点击开启 | `TileService.onClick` 拉起前台服务执行开启；状态实时同步 |
| 磁贴长按进入应用 | 声明 `QS_TILE_PREFERENCES` intent-filter（标准 Android 机制；MIUI 默认长按进入编辑模式，见限制说明） |
| 常驻通知点击回首页 | `PendingIntent` → `MainActivity` |
| 轻量化 / 后台保活 | 核心逻辑轻量 Java；前台服务 `specialUse` + 电池白名单；`START_STICKY` |
| 检测插线自动开启 | 事件驱动（非轮询）：`USB_STATE` 广播 + 注册时 sticky 立即取当前状态 |
| 被杀/失败后手动兜底 | 按钮、磁贴、诊断均可重新触发；失败 Toast + 日志 |
| 底部日志框 | 200 条环形日志，级别着色，命令/错误/耗时完整展示 |
| 图标贴合 HyperOS | 蓝渐变 + 高光 + 白色 USB 符号 + 数据流线，含 monochrome 单色层 |

## 技术栈

| 层 | 技术 |
| --- | --- |
| UI | Jetpack Compose + Miuix 0.9.4（`top.yukonga.miuix.kmp:miuix-ui / miuix-preference / miuix-icons`） |
| 构建 | Gradle 9.7.1 + AGP 9.1.0（内置 Kotlin）+ `org.jetbrains.kotlin.plugin.compose` 2.4.20 |
| 编译目标 | compileSdk 37（`android-37`）、minSdk 26、targetSdk 34 |
| 核心逻辑 | Java（无第三方依赖）：前台服务、USB 监听、root 命令引擎、磁贴、日志 |
| 签名 | 自签名 keystore `sign/usbtether.p12`（本地保留，不提交） |

## 技术原理

### 为什么需要 Root
普通 App 没有 `TETHER_PRIVILEGED` 权限，无法调用 `TetheringManager.startTethering(TETHERING_USB)`。
本机由 **KernelSU** 提供临时 root，App 被授权后可执行 `su`。

### 开启策略（`TetherCore`，按顺序）
1. **幂等检查**：`ip -4 -br addr show rndis0` 已有 IPv4 → 视为已开启，直接成功（不打扰系统）。
2. **主路径**：`su 2000 -c "CLASSPATH=<apk> /system/bin/app_process / com.usbtether.pro.TetherCli enable"`
   - `TetherCli` 以 **shell(uid=2000)** 身份在 `app_process` 中运行，反射构造 shell Context，
     调用 `TetheringManager.startTethering(TETHERING_USB)`（shell 持有 TETHER_PRIVILEGED）。
   - 实测：`CTX=com.android.shell / IFACES=[rndis0] / RESULT=already-active`。
3. **兜底**：`svc usb setFunctions rndis,adb`，让系统重新枚举 USB 并自愈。
4. 结果写入日志；失败弹 Toast；每次执行带超时与重试，单线程串行防重入。

### 状态检测（不轮询）
- **USB 连接**：动态注册 `android.hardware.usb.action.USB_STATE`（sticky 广播），插拔事件驱动。
- **共享状态**：root 执行 `ip -4 -br addr show rndis0`，有 IPv4 即生效。
- 只在「插拔事件 / 用户点击 / 打开界面 / 下拉控制中心」时检测，无定时器。

### 主题切换
`Prefs.themeMode`（0=跟随系统 / 1=深色 / 2=浅色）→ `MiuixTheme(darkColorScheme()/lightColorScheme())`
即时重组；`SideEffect` 中同步 `WindowInsetsController` 系统栏图标明暗，保证任意主题下状态栏可读。

## 项目结构

```
usbtether/
├── build.gradle.kts           # AGP + Compose + Miuix 配置
├── settings.gradle.kts
├── gradle.properties          # 含本机代理配置
├── AndroidManifest.xml
├── src/com/usbtether/pro/
│   ├── MainActivity.kt        # Miuix Compose 界面（主页 / 设置 / 关于 三 Tab）
│   ├── App.java               # Application 初始化
│   ├── TetherService.java     # 前台服务：USB 监听 / 自动开启 / 通知
│   ├── TetherTileService.java # 控制中心磁贴
│   ├── BootReceiver.java      # 开机 / 更新广播
│   ├── TetherCore.java        # 执行引擎：命令、检测、开启策略、日志
│   ├── TetherCli.java         # app_process 入口：反射调用 TetheringManager
│   ├── UsbState.java          # USB / 共享状态缓存
│   ├── LogStore.java          # 运行日志（环形 + 持久化）
│   └── Prefs.java             # 轻量配置（含 theme_mode）
├── res/                       # 图标、values（Compose 主题由 Miuix 提供）
├── docs/                      # 截图、图标预览、测试教程
├── tools/render_icon.py       # 图标效果预览渲染脚本
└── legacy_backup/             # 上一轮方案的脚本备份
```

## 构建

本机工具链（已就绪）：

| 组件 | 路径 / 版本 |
| --- | --- |
| JDK | `C:\toolchain\jdk\jdk-17.0.21.1+2`（JDK 17） |
| Gradle | `C:\toolchain\gradle\gradle-9.7.1` |
| Android SDK | `C:\toolchain\sdk`（platform android-37 等由 AGP 自动安装） |
| 代理 | `127.0.0.1:7897`（已写入 `gradle.properties`） |

```powershell
cd C:\Users\95CHN\.dsh\dsh_orb\usbtether
$env:JAVA_HOME = "C:\toolchain\jdk\jdk-17.0.21.1+2"
C:\toolchain\gradle\gradle-9.7.1\bin\gradle.bat assembleRelease
# 产物：build/outputs/apk/release/usbtether-release.apk
```

## 部署与首次配置

```powershell
adb install -r build/outputs/apk/release/usbtether-release.apk
```

首次使用（一次性）：

1. **KernelSU 授权**：KernelSU → 超级用户 → 允许「USB 网络共享」（`com.usbtether.pro`）。
   > KernelSU 的 SELinux 策略会阻止未授权 App 执行 `su`（`EACCES`），因此必须先手动授权一次。
2. **MIUI 自启动**：应用信息 → 自启动 → 打开（保证开机/后台保活）。
3. 电池白名单已自动加入（`deviceidle whitelist`），可在应用内「电池白名单」复查。

## 已知限制

- **长按磁贴**：Android 标准机制为 `QS_TILE_PREFERENCES`，但 MIUI/HyperOS 控制中心长按磁贴默认进入编辑模式，
  可能不会打开应用。可改用「点击常驻通知」或桌面图标进入应用。
- **开机自启**：Android 15+ 限制 `BOOT_COMPLETED` 启动前台服务，且 MIUI 有独立自启动开关。
  如开机后未自动开启，打开一次应用或点一下磁贴即可恢复。
- **Miuix 版本**：0.9.4（实验性库，API 可能随版本演进）；升级时需同步 Kotlin/Compose 版本。
- **临时 root**：重启后 root 可能丢失（取决于 KernelSU 临时方案）；**必须软重启**，不要强制断电/进 recovery。

## 安全注意

> ⚠️ 当前电脑网络由手机 USB 共享提供。**严禁断开 USB 数据线或关闭 USB 网络共享**，否则电脑会断网。
> 手机重启务必使用软重启（正常重启 / `adb reboot`），防止 KernelSU root 权限丢失。

## 版本

- **v1.3.0**：底部 NavigationBar 三 Tab（主页 / 设置 / 关于）；设置页新增「深色模式」三选项
  （跟随系统 / 深色 / 浅色，即时生效并同步系统栏图标）；新增渐变「关于」页
  （应用图标 + 名称/版本 + 作者 + GitHub/B 站链接，`BasicComponent` 可点击跳转）；修复强制主题下
  状态卡与关于页的取色/状态栏对比度；启用 edge-to-edge 全屏渐变。
- **v1.2.0**：底部 `NavigationBar` 双 Tab 重构 —— 主页只保留状态卡 / 设备属性 / 日志 / 底部开启按钮
  （主按钮不再需要滚动到底），设置项移入独立「设置」Tab。
- **v1.1.0**：Miuix 原生 Compose UI 重构（TopAppBar / 状态卡 / 信息卡 / Preference 设置卡 / 日志卡 / 主按钮），
  构建切换为 Gradle + AGP 9.1 + compileSdk 37。
- **v1.0.0**：首个版本，自绘 MIUIX 风格 View 界面。

## 上一轮遗留清理

旧方案（`/data/adb/service.d/usbtether-watch.sh` + `/data/local/tmp/usbtether/TetherCtl.dex` 守护）
会与新 App 的插线守护冲突（两个守护抢调 `startTethering`），已备份到 `legacy_backup/` 并从设备删除自启动脚本。
