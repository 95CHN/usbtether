# USB 网络共享 · HyperOS

为小米 14（`houji` / HyperOS 3.0 / Android 16）做的超轻量 **USB 网络共享**工具。
单位宿舍没有宽带？手机插上电脑，自动把手机的移动网络共享给电脑，电脑即上网。

- **APK 仅 57 KB**：纯 Java + Framework API，无 AndroidX / Kotlin / 第三方依赖
- **MIUIX 风格界面**：HyperOS 大标题、卡片、胶囊按钮、MIUI 蓝渐变，自动跟随深/浅色
- **控制中心磁贴** + **常驻通知**
- **事件驱动**：动态监听 USB 插拔广播，不做无意义轮询
- **HyperOS 风格自适应图标**：圆角方形 / 圆形 / 单色主题图标

![图标预览](docs/icon_preview.png)

## 界面

| 深色 | 浅色 |
| --- | --- |
| ![深色](docs/screenshots/界面-深色.png) | ![浅色](docs/screenshots/界面-浅色.png) |

| 应用图标（HyperOS） | 失败/状态 Toast |
| --- | --- |
| ![图标](docs/screenshots/应用图标.png) | ![Toast](docs/screenshots/Toast提示.png) |

## 功能对照

| 需求 | 实现 |
| --- | --- |
| 插上电脑自动开启 USB 网络共享 | 前台服务动态注册 `USB_STATE` sticky 广播，`connected && configured` 即触发开启 |
| MIUIX 外观 / 符合设计原则 | 自绘 HyperOS 风格：大标题、圆角卡片、渐变胶囊按钮、系统 MIUI 开关、深色自适应 |
| 控制中心磁贴：点击开启 | `TileService.onClick` 拉起前台服务执行开启；状态实时同步 |
| 磁贴长按进入应用 | 声明 `QS_TILE_PREFERENCES` intent-filter（标准 Android 机制；MIUI 默认长按进入编辑模式，见限制说明） |
| 常驻通知点击回首页 | `PendingIntent` → `MainActivity` |
| 轻量化 / 后台保活 | 57 KB APK、单进程、前台服务 `specialUse` + 电池白名单；`START_STICKY` |
| 检测插线自动开启 | 事件驱动（非轮询）：`USB_STATE` 广播 + 注册时 sticky 立即取当前状态 |
| 被杀/失败后手动兜底 | 按钮、磁贴、诊断均可重新触发；失败 Toast + 日志 |
| 底部日志框 | 200 条环形日志，级别着色，命令/错误/耗时完整展示 |
| 失败可见 | Toast 提示 + 日志详情 + `诊断` 按钮采集完整系统状态 |
| 图标贴合 HyperOS | 蓝渐变 + 高光 + 白色 USB 符号 + 数据流线，含 monochrome 单色层 |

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
3. **兜底**：`svc usb setFunctions rndis,adb`，让系统重新枚举 USB 并自愈（HyperOS 上 rndis composition 会联动 tethering）。
4. 结果写入日志；失败弹 Toast；每次执行带超时与重试，单线程串行防重入。

### 状态检测（不轮询）
- **USB 连接**：动态注册 `android.hardware.usb.action.USB_STATE`（sticky 广播），插拔事件驱动；
  注册时立即取得当前 `connected/configured` 状态。
- **共享状态**：root 执行 `ip -4 -br addr show rndis0`，有 IPv4 即生效。
- 只在「插拔事件 / 用户点击 / 打开界面 / 下拉控制中心」时检测，无定时器。

### 保活
- 前台服务（`specialUse` 类型）+ 常驻通知；`START_STICKY`；电池优化白名单（已自动加入）。
- `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` 尝试拉起服务（受 Android 15+ 与 MIUI 自启动策略影响）。

## 项目结构

```
usbtether/
├── AndroidManifest.xml
├── build.ps1                  # 手工构建链（aapt2 + javac + d8 + zipalign + apksigner）
├── usbtether-release.apk      # 已签名产物
├── sign/usbtether.p12         # 自签名 keystore（本地保留，不入库）
├── src/com/usbtether/pro/
│   ├── App.java               # Application 初始化
│   ├── MainActivity.java      # MIUIX 主界面
│   ├── TetherService.java     # 前台服务：USB 监听 / 自动开启 / 通知
│   ├── TetherTileService.java # 控制中心磁贴
│   ├── BootReceiver.java      # 开机 / 更新广播
│   ├── TetherCore.java        # 执行引擎：命令、检测、开启策略、日志
│   ├── TetherCli.java         # app_process 入口：反射调用 TetheringManager
│   ├── UsbState.java          # USB / 共享状态缓存
│   ├── LogStore.java          # 运行日志（环形 + 持久化）
│   └── Prefs.java             # 轻量配置
├── res/                       # 布局、drawable、values、自适应图标
├── docs/                      # 图标预览、截图、测试教程
└── tools/render_icon.py       # 图标效果预览渲染脚本
```

## 构建

本机工具链（已就绪）：

| 组件 | 路径 |
| --- | --- |
| JDK 17 | `C:\toolchain\jdk\jdk-17.0.21.1+2` |
| build-tools 34.0.0 | `C:\toolchain\sdk\build-tools\34.0.0` |
| Android 34 platform | `C:\toolchain\sdk\platforms\android-34\android.jar` |
| Python 3.14 + Pillow | `C:\Python314\python.exe` |

无需 Gradle / Android Studio：

```powershell
cd C:\Users\95CHN\.dsh\dsh_orb\usbtether
pwsh -NoProfile -File .\build.ps1 -Clean
```

构建流程：`aapt2 compile` → `aapt2 link`（生成 R.java）→ `javac --release 8` → `d8` → 组装 APK →
`zipalign -p 4` → `apksigner`（PKCS12 自签名）→ 验证。

## 部署与首次配置

```powershell
adb install -r -g usbtether-release.apk
```

首次使用（一次性）：

1. **KernelSU 授权**：KernelSU → 超级用户 → 允许「USB 网络共享」（`com.usbtether.pro`）。
   > KernelSU 的 SELinux 策略会阻止未授权 App 执行 `su`（`EACCES`），因此必须先手动授权一次。
2. **MIUI 自启动**：应用信息 → 自启动 → 打开（保证开机/后台保活）。
3. 电池白名单已自动加入（`deviceidle whitelist`），可在应用内「电池白名单」按钮复查。

## 已知限制

- **长按磁贴**：Android 标准机制为 `QS_TILE_PREFERENCES`，但 MIUI/HyperOS 控制中心长按磁贴默认进入编辑模式，
  可能不会打开应用。可改用「点击常驻通知」或桌面图标进入应用。
- **开机自启**：Android 15+ 限制 `BOOT_COMPLETED` 启动前台服务，且 MIUI 有独立自启动开关。
  如开机后未自动开启，打开一次应用或点一下磁贴即可恢复。
- **从关闭到开启**：依赖系统 `TetheringManager.startTethering`，如被系统拒绝会走兜底并显示原因；
  日志会记录完整命令输出，便于排查。
- **临时 root**：重启后 root 可能丢失（取决于 KernelSU 临时方案）；**必须软重启**，不要强制断电/进 recovery。

## 安全注意

> ⚠️ 当前电脑网络由手机 USB 共享提供。**严禁断开 USB 数据线或关闭 USB 网络共享**，否则电脑会断网。
> 手机重启务必使用软重启（正常重启 / `adb reboot`），防止 KernelSU root 权限丢失。

## 上一轮遗留清理

旧方案（`/data/adb/service.d/usbtether-watch.sh` + `/data/local/tmp/usbtether/TetherCtl.dex` 守护）
会与新 App 的插线守护冲突（两个守护抢调 `startTethering`），已备份到 `legacy_backup/` 并从设备删除自启动脚本。

