package com.usbtether.pro

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.WindowInsetsController
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/**
 * Miuix 风格主界面（Jetpack Compose）。
 *
 * 底部 NavigationBar 三个 Tab：
 *  - 主页：状态卡 / 设备信息 / 运行日志 / 开启按钮
 *  - 设置：插线自动开启 / 后台保活 / 深色模式 / 诊断 / 电池白名单 / 自启动 / 关于
 *  - 关于：渐变背景 + 应用图标 / 作者 / 链接 / 版本
 */
class MainActivity : ComponentActivity() {

    private var service: TetherService? = null
    private var bound = false

    private val snapshotState = mutableStateOf(initialSnapshot())
    private val logsState = mutableStateOf<List<LogStore.Entry>>(emptyList())
    private val rootStateValue = mutableStateOf(0)
    private val busyState = mutableStateOf(false)
    private val autoEnableState = mutableStateOf(true)
    private val keepAliveState = mutableStateOf(true)
    private val themeModeState = mutableStateOf(0)

    private val appVersion: String by lazy {
        try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "1.3.0"
        } catch (t: Throwable) {
            "1.3.0"
        }
    }

    private val serviceListener = object : TetherService.Listener {
        override fun onStateChanged(s: TetherService.Snapshot) {
            runOnUiThread {
                snapshotState.value = s
                busyState.value = s.busy
            }
        }

        override fun onResult(ok: Boolean, already: Boolean, message: String) {
            runOnUiThread {
                val text = when {
                    ok && already -> "USB 网络共享已经是开启状态"
                    ok -> "USB 网络共享已开启"
                    else -> "开启失败：$message"
                }
                Toast.makeText(this@MainActivity, text, Toast.LENGTH_LONG).show()
            }
        }
    }

    private val logListener = LogStore.Listener {
        runOnUiThread {
            logsState.value = LogStore.get().snapshot()
            rootStateValue.value = TetherCore.rootState()
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val local = binder as? TetherService.LocalBinder ?: return
            service = local.service()
            bound = true
            service?.addListener(serviceListener)
            service?.snapshot?.let { snapshotState.value = it }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            bound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Prefs.init(this)
        LogStore.init(this)
        autoEnableState.value = Prefs.autoEnable()
        keepAliveState.value = Prefs.keepAlive()
        themeModeState.value = Prefs.themeMode()
        logsState.value = LogStore.get().snapshot()
        TetherService.start(this)
        TetherCore.warmUpRoot()

        setContent {
            AppTheme {
                LaunchedEffect(Unit) {
                    repeat(8) {
                        rootStateValue.value = TetherCore.rootState()
                        delay(500)
                    }
                }
                MainScreen(
                    snapshot = snapshotState.value,
                    logs = logsState.value,
                    rootState = rootStateValue.value,
                    busy = busyState.value,
                    autoEnable = autoEnableState.value,
                    keepAlive = keepAliveState.value,
                    themeMode = themeModeState.value,
                    versionName = appVersion,
                    onEnable = ::enableTether,
                    onRefresh = ::refreshStatus,
                    onClearLog = { LogStore.get().clear() },
                    onDiagnose = {
                        TetherCore.diagnoseAsync(this@MainActivity) { _, _, _ ->
                            runOnUiThread {
                                Toast.makeText(this@MainActivity, "诊断完成，详见日志", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onBattery = ::openBatteryWhitelist,
                    onAutoStart = ::openAutoStartSettings,
                    onOpenUrl = ::openUrl,
                    onThemeModeChange = { mode ->
                        themeModeState.value = mode
                        Prefs.setThemeMode(mode)
                        LogStore.get().info(
                            "深色模式：" + when (mode) {
                                1 -> "深色"
                                2 -> "浅色"
                                else -> "跟随系统"
                            },
                        )
                    },
                    onAutoEnableChange = { checked ->
                        autoEnableState.value = checked
                        Prefs.setAutoEnable(checked)
                        LogStore.get().info(if (checked) "已开启：插线自动开启" else "已关闭：插线自动开启")
                        if (checked && UsbState.hostConnected() && !UsbState.tetherActive()) {
                            TetherService.requestEnable(this, "开启自动开关")
                        }
                    },
                    onKeepAliveChange = { checked ->
                        keepAliveState.value = checked
                        Prefs.setKeepAlive(checked)
                        LogStore.get().info(if (checked) "已开启后台保活" else "已关闭后台保活")
                        if (checked) {
                            TetherService.start(this)
                        } else {
                            stopService(Intent(this, TetherService::class.java))
                        }
                    },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        LogStore.get().register(logListener)
        try {
            bindService(Intent(this, TetherService::class.java), connection, Context.BIND_AUTO_CREATE)
        } catch (t: Throwable) {
            LogStore.get().warn("绑定服务失败：${t.message}")
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onStop() {
        LogStore.get().unregister(logListener)
        if (bound) {
            try {
                service?.removeListener(serviceListener)
                unbindService(connection)
            } catch (ignored: Throwable) {
            }
            bound = false
            service = null
        }
        super.onStop()
    }

    // ------------------------------------------------------------------ 操作

    private fun enableTether() {
        if (UsbState.tetherActive()) {
            Toast.makeText(this, "USB 网络共享已经是开启状态", Toast.LENGTH_SHORT).show()
            refreshStatus()
            return
        }
        if (TetherCore.isBusy()) {
            Toast.makeText(this, "正在执行中，请稍候…", Toast.LENGTH_SHORT).show()
            return
        }
        val svc = service
        if (svc != null) {
            svc.enable("主界面按钮")
        } else {
            TetherService.requestEnable(this, "主界面按钮")
        }
    }

    private fun refreshStatus() {
        service?.refreshState()
        TetherCore.detectTetherStateAsync { on, ip ->
            runOnUiThread {
                val s = TetherService.Snapshot()
                s.serviceRunning = true
                s.tetherOn = on
                s.ipv4 = ip
                s.usbConnected = UsbState.connected()
                s.usbConfigured = UsbState.configured()
                s.busy = TetherCore.isBusy()
                snapshotState.value = s
                busyState.value = s.busy
                rootStateValue.value = TetherCore.rootState()
            }
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (t: Throwable) {
            Toast.makeText(this, "无法打开浏览器", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openBatteryWhitelist() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName"),
                ),
            )
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (t2: Throwable) {
                Toast.makeText(this, "无法打开电池优化设置", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openAutoStartSettings() {
        try {
            startActivity(
                Intent().setComponent(
                    ComponentName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity",
                    ),
                ),
            )
        } catch (t: Throwable) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName"),
                    ),
                )
            } catch (t2: Throwable) {
                Toast.makeText(this, "当前系统没有可用的自启动设置页", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // -------------------------------------------------------------------- UI

    /** 应用实际生效的深色状态（跟随系统 / 强制深色 / 强制浅色）。 */
    @Composable
    private fun isAppDark(): Boolean {
        return when (themeModeState.value) {
            1 -> true
            2 -> false
            else -> isSystemInDarkTheme()
        }
    }

    @Composable
    private fun AppTheme(content: @Composable () -> Unit) {
        val mode = themeModeState.value
        val dark = when (mode) {
            1 -> true
            2 -> false
            else -> isSystemInDarkTheme()
        }
        SideEffect {
            val light = !dark
            if (Build.VERSION.SDK_INT >= 30) {
                window.insetsController?.setSystemBarsAppearance(
                    if (light) {
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    } else {
                        0
                    },
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                )
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = if (light) {
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                        View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                } else {
                    0
                }
            }
        }
        MiuixTheme(
            colors = if (dark) darkColorScheme() else lightColorScheme(),
            content = content,
        )
    }

    @Composable
    private fun MainScreen(
        snapshot: TetherService.Snapshot,
        logs: List<LogStore.Entry>,
        rootState: Int,
        busy: Boolean,
        autoEnable: Boolean,
        keepAlive: Boolean,
        themeMode: Int,
        versionName: String,
        onEnable: () -> Unit,
        onRefresh: () -> Unit,
        onClearLog: () -> Unit,
        onDiagnose: () -> Unit,
        onBattery: () -> Unit,
        onAutoStart: () -> Unit,
        onOpenUrl: (String) -> Unit,
        onThemeModeChange: (Int) -> Unit,
        onAutoEnableChange: (Boolean) -> Unit,
        onKeepAliveChange: (Boolean) -> Unit,
    ) {
        val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
        var selectedTab by remember { mutableIntStateOf(0) }
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                if (selectedTab != 2) {
                    TopAppBar(
                        title = when (selectedTab) {
                            0 -> "USB 网络共享"
                            else -> "设置"
                        },
                        scrollBehavior = scrollBehavior,
                    )
                }
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = Icons.Rounded.Home,
                        label = "主页",
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = Icons.Rounded.Settings,
                        label = "设置",
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = Icons.Rounded.Info,
                        label = "关于",
                    )
                }
            },
        ) { padding ->
            val contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 12.dp,
            )
            when (selectedTab) {
                0 -> LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "status") { StatusCard(snapshot, onRefresh) }
                    item(key = "info") { InfoCard(snapshot, rootState) }
                    item(key = "logs") { LogCard(logs, 168.dp, onClearLog) }
                    item(key = "action") { EnableButton(busy, onEnable) }
                }

                1 -> LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "settings") {
                        SettingsCard(
                            autoEnable = autoEnable,
                            keepAlive = keepAlive,
                            themeMode = themeMode,
                            onAutoEnableChange = onAutoEnableChange,
                            onKeepAliveChange = onKeepAliveChange,
                            onThemeModeChange = onThemeModeChange,
                            onDiagnose = onDiagnose,
                            onBattery = onBattery,
                            onAutoStart = onAutoStart,
                            onAbout = { selectedTab = 2 },
                        )
                    }
                }

                else -> AboutTab(
                    versionName = versionName,
                    onOpenUrl = onOpenUrl,
                )
            }
        }
    }

    @Composable
    private fun StatusCard(snapshot: TetherService.Snapshot, onClick: () -> Unit) {
        val dark = isAppDark()
        val tetherOn = snapshot.tetherOn
        val background = when {
            tetherOn && dark -> Color(0xFF1A3825)
            tetherOn -> Color(0xFFDFFAE4)
            else -> MiuixTheme.colorScheme.errorContainer
        }
        val icon = if (tetherOn) Icons.Rounded.CheckCircle else Icons.Rounded.Warning
        val tint = when {
            tetherOn && dark -> Color(0xFF4ADE80)
            tetherOn -> Color(0xFF2FBF6E)
            dark -> Color(0xFFFF6B6B)
            else -> Color(0xFFF72727)
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.defaultColors(color = background),
            onClick = onClick,
            showIndication = true,
            pressFeedbackType = PressFeedbackType.Tilt,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 110.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 27.dp, y = 31.dp)
                        .size(110.dp),
                )
                Column(
                    modifier = Modifier.padding(start = 16.dp, top = 14.dp, end = 120.dp, bottom = 14.dp),
                ) {
                    Text(
                        text = if (tetherOn) "共享已开启" else "共享未开启",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = when {
                            tetherOn -> "rndis0 · ${snapshot.ipv4 ?: "—"} · 电脑可以上网"
                            snapshot.usbConnected && snapshot.usbConfigured -> "USB 已连接电脑，点击或下拉开启"
                            else -> "未检测到 USB 连接电脑"
                        },
                        fontSize = 15.sp,
                    )
                }
            }
        }
    }

    @Composable
    private fun InfoCard(snapshot: TetherService.Snapshot, rootState: Int) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            insideMargin = PaddingValues(16.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                InfoItem("USB 连接", if (snapshot.usbConnected && snapshot.usbConfigured) "已连接电脑" else "未连接")
                InfoItem("共享地址", snapshot.ipv4 ?: "未分配")
                InfoItem(
                    "Root 权限",
                    when (rootState) {
                        1 -> "已授权（KernelSU）"
                        -1 -> "不可用"
                        else -> "检测中…"
                    },
                )
            }
        }
    }

    @Composable
    private fun InfoItem(title: String, value: String) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = title,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Text(
                text = value,
                modifier = Modifier.padding(top = 2.dp),
                fontSize = 14.sp,
                color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.68f),
            )
        }
    }

    @Composable
    private fun SettingsCard(
        autoEnable: Boolean,
        keepAlive: Boolean,
        themeMode: Int,
        onAutoEnableChange: (Boolean) -> Unit,
        onKeepAliveChange: (Boolean) -> Unit,
        onThemeModeChange: (Int) -> Unit,
        onDiagnose: () -> Unit,
        onBattery: () -> Unit,
        onAutoStart: () -> Unit,
        onAbout: () -> Unit,
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            SwitchPreference(
                checked = autoEnable,
                onCheckedChange = onAutoEnableChange,
                title = "插线自动开启",
                summary = "检测到 USB 连接电脑时自动开启共享",
            )
            SwitchPreference(
                checked = keepAlive,
                onCheckedChange = onKeepAliveChange,
                title = "后台保活",
                summary = "前台服务常驻，及时响应插线事件",
            )
            OverlaySpinnerPreference(
                title = "深色模式",
                items = listOf(
                    DropdownItem(icon = null, title = "跟随系统"),
                    DropdownItem(icon = null, title = "深色"),
                    DropdownItem(icon = null, title = "浅色"),
                ),
                selectedIndex = themeMode,
                summary = when (themeMode) {
                    1 -> "深色"
                    2 -> "浅色"
                    else -> "跟随系统"
                },
                showValue = true,
                onSelectedIndexChange = onThemeModeChange,
            )
            ArrowPreference(
                title = "诊断信息",
                summary = "采集 USB / Root / 共享状态到日志",
                onClick = onDiagnose,
            )
            ArrowPreference(
                title = "电池白名单",
                summary = "避免系统在后台冻结本应用",
                onClick = onBattery,
            )
            ArrowPreference(
                title = "自启动设置",
                summary = "MIUI 自启动管理，保证开机自动恢复",
                onClick = onAutoStart,
            )
            ArrowPreference(
                title = "关于",
                summary = "作者、链接与版本信息",
                onClick = onAbout,
            )
        }
    }

    @Composable
    private fun LogCard(logs: List<LogStore.Entry>, height: Dp, onClear: () -> Unit) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            insideMargin = PaddingValues(16.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "运行日志",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(text = "清空", onClick = onClear)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(height)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0B1220))
                        .padding(12.dp),
                ) {
                    if (logs.isEmpty()) {
                        Text(
                            text = "暂无日志，点击下方按钮开始。",
                            fontSize = 12.sp,
                            color = Color(0xFF6B7280),
                        )
                    } else {
                        val listState = rememberLazyListState()
                        LaunchedEffect(logs.size) {
                            if (logs.isNotEmpty()) {
                                listState.scrollToItem(logs.lastIndex)
                            }
                        }
                        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                            items(logs) { entry -> LogLine(entry) }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun LogLine(entry: LogStore.Entry) {
        val color = when (entry.level) {
            LogStore.Level.OK -> Color(0xFF5FD68A)
            LogStore.Level.WARN -> Color(0xFFFFC94D)
            LogStore.Level.ERR -> Color(0xFFFF6B6B)
            else -> Color(0xFFD1D5DB)
        }
        Text(
            text = entry.formatted(),
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
    }

    @Composable
    private fun EnableButton(busy: Boolean, onClick: () -> Unit) {
        TextButton(
            text = if (busy) "正在执行…" else "开启 USB 网络共享",
            onClick = onClick,
            enabled = !busy,
            colors = ButtonDefaults.textButtonColorsPrimary(),
            modifier = Modifier.fillMaxWidth(),
        )
    }

    // ---------------------------------------------------------------- 关于页

    @Composable
    private fun AboutTab(
        versionName: String,
        onOpenUrl: (String) -> Unit,
    ) {
        val dark = isAppDark()
        val gradient = if (dark) {
            Brush.verticalGradient(
                listOf(Color(0xFF1E1B4B), Color(0xFF4C1D95), Color(0xFF2E1065)),
            )
        } else {
            Brush.verticalGradient(
                listOf(Color(0xFFEEF2FF), Color(0xFFE9D5FF), Color(0xFFDDD6FE)),
            )
        }
        val onGradient = if (dark) Color.White else Color(0xFF1E1B4B)
        val onGradientSecondary = if (dark) Color.White.copy(alpha = 0.72f) else Color(0xFF4C1D95)
        val cardColor = if (dark) Color(0xFF1B1B1E).copy(alpha = 0.55f) else Color.White.copy(alpha = 0.72f)
        val endIconTint = onGradient.copy(alpha = 0.45f)
        val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(gradient),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = statusBarTop + 40.dp,
                    bottom = 24.dp,
                ),
            ) {
                item(key = "hero") {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(112.dp)
                                .clip(RoundedCornerShape(26.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF62A6FF), Color(0xFF3E7BFF), Color(0xFF2A4FDE)),
                                    ),
                                ),
                        ) {
                            Image(
                                painter = painterResource(R.drawable.ic_launcher_foreground),
                                contentDescription = "应用图标",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Fit,
                            )
                        }
                        Spacer(modifier = Modifier.height(18.dp))
                        Text(
                            text = "USB 网络共享",
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            color = onGradient,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "v$versionName",
                            fontSize = 15.sp,
                            color = onGradientSecondary,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "HyperOS 风格 · Miuix 原生界面",
                            fontSize = 13.sp,
                            color = onGradientSecondary.copy(alpha = 0.8f),
                        )
                    }
                }
                item(key = "authors-title") { SmallTitle("作者") }
                item(key = "authors") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.defaultColors(color = cardColor),
                    ) {
                        BasicComponent(
                            title = "95CHN",
                            summary = "作者 · 维护者",
                            startAction = { Icon(Icons.Rounded.Person, null, tint = onGradient) },
                        )
                        BasicComponent(
                            title = "Deepseek-4.1 flash",
                            summary = "AI 协作开发",
                            startAction = { Icon(Icons.Rounded.AutoAwesome, null, tint = onGradient) },
                        )
                    }
                }
                item(key = "links-title") { SmallTitle("链接") }
                item(key = "links") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.defaultColors(color = cardColor),
                    ) {
                        BasicComponent(
                            title = "GitHub 仓库",
                            summary = "github.com/95CHN/usbtether",
                            startAction = { Icon(Icons.Rounded.Code, null, tint = onGradient) },
                            endActions = {
                                Icon(Icons.Rounded.ChevronRight, null, tint = endIconTint)
                            },
                            onClick = { onOpenUrl("https://github.com/95CHN/usbtether") },
                        )
                        BasicComponent(
                            title = "GitHub 个人主页",
                            summary = "github.com/95CHN",
                            startAction = { Icon(Icons.Rounded.Person, null, tint = onGradient) },
                            endActions = {
                                Icon(Icons.Rounded.ChevronRight, null, tint = endIconTint)
                            },
                            onClick = { onOpenUrl("https://github.com/95CHN") },
                        )
                        BasicComponent(
                            title = "B 站主页",
                            summary = "space.bilibili.com/11705045",
                            startAction = { Icon(Icons.Rounded.PlayArrow, null, tint = onGradient) },
                            endActions = {
                                Icon(Icons.Rounded.ChevronRight, null, tint = endIconTint)
                            },
                            onClick = { onOpenUrl("https://space.bilibili.com/11705045") },
                        )
                    }
                }
                item(key = "version-title") { SmallTitle("版本") }
                item(key = "version") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.defaultColors(color = cardColor),
                    ) {
                        BasicComponent(
                            title = "版本",
                            summary = versionName,
                            startAction = { Icon(Icons.Rounded.Info, null, tint = onGradient) },
                        )
                        BasicComponent(
                            title = "构建",
                            summary = "Miuix 0.9.4 · Jetpack Compose",
                            startAction = { Icon(Icons.Rounded.Build, null, tint = onGradient) },
                        )
                    }
                }
            }
        }
    }

    companion object {
        private fun initialSnapshot(): TetherService.Snapshot {
            val s = TetherService.Snapshot()
            s.serviceRunning = true
            s.tetherOn = UsbState.tetherActive()
            s.ipv4 = UsbState.tetherIp()
            s.usbConnected = UsbState.connected()
            s.usbConfigured = UsbState.configured()
            return s
        }
    }
}
