// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds

import android.Manifest
import android.os.SystemClock
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import dev.hyperears.HyperEarsApplication
import dev.hyperears.bridge.EarBudsDashboardBridge
import dev.hyperears.integration.NoiseMode
import dev.hyperears.settings.HeadsetConnectionPresentation
import dev.hyperears.settings.ModuleSettings
import dev.hyperears.ui.dashboard.DeviceSessionSnapshot
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

class MainActivity : ComponentActivity() {
    private var ui by mutableStateOf(Dashboard())
    private var enrolling: String? by mutableStateOf(null)
    private var pending: PendingMode? by mutableStateOf(null)
    private var notice: String? by mutableStateOf(null)
    private var scopeNotice: String? by mutableStateOf(null)
    private var checkedRoot: Boolean? by mutableStateOf(null)
    private var scopeBusy by mutableStateOf(false)
    private var showScopeMenu by mutableStateOf(false)
    private var refreshing by mutableStateOf(false)
    private var resumed by mutableStateOf(false)
    private var moduleScope by mutableStateOf<Set<String>?>(null)
    private var responding by mutableStateOf(emptySet<ScopeTarget>())
    private var options by mutableStateOf(IntegrationOptions())
    private val lastBatteryRequests = mutableMapOf<String, Long>()
    private val handler = Handler(Looper.getMainLooper())
    private val expireCommand = Runnable {
        pending = null
        notice = "Tai nghe chưa xác nhận chế độ. Thử lại khi đã đeo cả hai tai."
    }
    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = refresh()
    }
    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) notice = "Cần quyền Thiết bị ở gần để xem tai nghe đã ghép nối."
        refresh()
    }

    private var multiBrandDevices by mutableStateOf(emptyList<DeviceSessionSnapshot>())
    private var multiBrandSettings by mutableStateOf(ModuleSettings())
    private val multiBrand by lazy {
        EarBudsDashboardBridge(
            application as HyperEarsApplication,
            onDevices = { multiBrandDevices = it },
            onSettings = { multiBrandSettings = it },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch {
            ModuleStatus.service.collectLatest { refreshModuleScope() }
        }
        setContent {
            MiuixTheme(colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                var page by rememberSaveable { mutableStateOf(0) }
                val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
                val scroll = key(page) { MiuixScrollBehavior() }
                LaunchedEffect(page, resumed) {
                    if (page != 0 || !resumed) return@LaunchedEffect
                    while (true) {
                        requestRecentBattery()
                        delay(20_000)
                    }
                }
                Scaffold(
                    modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
                    bottomBar = {
                        EarbudsNavigation(page, backdrop, onScopeMenu = { showScopeMenu = true }, onSelect = { page = it })
                    },
                    topBar = {
                        GlassTopAppBar(
                            title = topTitles[page],
                            scrollBehavior = scroll,
                            backdrop = backdrop,
                        )
                    },
                ) { insets ->
                    Box(Modifier.fillMaxSize().layerBackdrop(backdrop)
                        .padding(top = insets.calculateTopPadding())) {
                        when (page) {
                            0 -> PullToRefresh(
                                isRefreshing = refreshing,
                                onRefresh = ::refreshDevices,
                                modifier = Modifier.fillMaxSize(),
                                topAppBarScrollBehavior = scroll,
                                refreshTexts = listOf(
                                    "Kéo xuống để làm mới", "Thả để làm mới", "Đang làm mới", "Đã làm mới",
                                ),
                            ) {
                                EarbudsDashboard(
                                    ui, enrolling, pending, scopeNotice ?: notice, responding, moduleScope,
                                    requestPermission = {
                                        bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                    },
                                    openBluetooth = ::openBluetooth,
                                    verify = ::verify,
                                    changeMode = ::changeMode,
                                    openSettings = ::openSettings,
                                    multiBrandDevices = multiBrandDevices,
                                    refreshMultiBrand = multiBrand::refresh,
                                    changeMultiBrandMode = multiBrand::setNoiseMode,
                                    openMultiBrandSettings = { if (!multiBrand.openSettings(it)) openBluetooth() },
                                )
                            }
                            1 -> AppSettings(
                                options, ::setOption, ::setConnectionPresentation, checkedRoot, scopeBusy, responding,
                                scopeNotice, backdrop, ::handleScopes, multiBrandSettings, ::updateMultiBrandSettings,
                            )
                            2 -> AboutEarbuds(
                                version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(),
                                openLink = ::openLink,
                            )
                        }
                        ScopeMenu(
                            show = showScopeMenu,
                            backdrop = backdrop,
                            busy = scopeBusy,
                            dismiss = { showScopeMenu = false },
                            restart = ::handleScopes,
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(DashboardBridge.stateUri(), true, observer)
        multiBrand.start()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        refresh()
        if (android.os.Build.VERSION.SDK_INT >= 35) handler.post {
            if (resumed) updateMultiBrandSettings {
                it.copy(headsetConnectionPresentation = options.presentation.forMultiBrand(),
                    headsetDetailNotification = options.focus,
                    batteryPresentation = it.batteryPresentation.copy(retainCase = options.retainCase))
            }
        }
        lifecycleScope.launch { refreshModuleScope() }
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }

    override fun onStop() {
        contentResolver.unregisterContentObserver(observer)
        multiBrand.stop()
        handler.removeCallbacks(expireCommand)
        pending = null
        super.onStop()
    }

    @Suppress("DEPRECATION")
    private fun refresh() {
        val state = DashboardBridge.dashboard(this)
        val replies = state?.getBundle("responding")
        responding = ScopeTarget.entries.filter { replies?.getBoolean(it.packageName) == true }.toSet()
        val config = DashboardBridge.options(this)
        options = IntegrationOptions(
            presentation = config?.getString("connectionPresentation")
                ?.let { name -> ConnectionPresentation.entries.firstOrNull { it.name == name } }
                ?: ConnectionPresentation.BOTH,
            focus = config?.getBoolean("focus", true) ?: true,
            retainCase = config?.getBoolean("retainCase", true) ?: true,
        )
        val allowed = checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (!allowed) {
            ui = Dashboard()
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        val registration = DashboardBridge.registrations(this)
        val addresses = registration?.getStringArrayList("addresses").orEmpty().toSet()
        val sessions = state?.getParcelableArrayList<Bundle>("devices").orEmpty()
            .associateBy { it.getString("address") }
        val devices = try {
            if (adapter?.isEnabled == true) adapter.bondedDevices.map { device ->
                val snapshot = sessions[device.address]
                Earbud(device, device.name ?: "Tai nghe Bluetooth", device.address in addresses, snapshot)
            }.sortedWith(compareByDescending<Earbud> { it.snapshot != null }
                .thenByDescending { it.verified }.thenBy { it.name })
            else emptyList()
        } catch (_: SecurityException) {
            ui = Dashboard()
            return
        }
        ui = Dashboard(allowed, devices)
        pending?.let { waiting ->
            val snapshot = sessions[waiting.address]
            if (snapshot == null || waiting.session != snapshot.getLong("session")) {
                handler.removeCallbacks(expireCommand)
                pending = null
            } else if (snapshot.getLong("ancResultAt") > waiting.previousResult) {
                handler.removeCallbacks(expireCommand)
                pending = null
                if (snapshot.getInt("mode", -1) != waiting.mode) {
                    notice = "Tai nghe giữ chế độ cũ. Kiểm tra tai nghe đã đeo và thử lại."
                }
            }
        }
    }

    private fun verify(earbud: Earbud) {
        if (enrolling != null) return
        enrolling = earbud.device.address
        notice = null
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    DashboardBridge.verifyAndRegister(applicationContext, earbud.device)
                }
                notice = "Đã xác minh " + earbud.name + ". Đóng rồi mở hộp để nạp phiên HyperOS."
            } catch (_: IOException) {
                notice = "Chưa xác minh được " + earbud.name + ". Kết nối tai nghe rồi thử lại."
            } catch (_: SecurityException) {
                notice = "Cấp quyền Thiết bị ở gần rồi thử lại."
            } finally {
                enrolling = null
                refresh()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun changeMode(earbud: Earbud, mode: Int) {
        val snapshot = earbud.snapshot ?: return
        val action = snapshot.getParcelableArray("actions")?.getOrNull(mode + 1) as? PendingIntent
        if (pending != null || snapshot.getInt("mode", -1) == mode) return
        notice = null
        if (send(action)) {
            pending = PendingMode(earbud.device.address, snapshot.getLong("session"),
                snapshot.getLong("ancResultAt"), mode)
            handler.postDelayed(expireCommand, 7000)
        }
    }

    private fun send(intent: PendingIntent?): Boolean {
        if (intent == null) {
            notice = "Kết nối lại tai nghe để cập nhật phiên HyperOS."
            return false
        }
        return try {
            intent.send()
            true
        } catch (_: PendingIntent.CanceledException) {
            notice = "Phiên đã hết hạn. Kết nối lại tai nghe."
            refresh()
            false
        }
    }

    private fun openSettings(earbud: Earbud) {
        try {
            startActivity(DashboardBridge.settings(earbud.device))
        } catch (_: android.content.ActivityNotFoundException) {
            openBluetooth()
        } catch (_: SecurityException) {
            openBluetooth()
        }
    }

    private fun refreshDevices() {
        if (refreshing) return
        refreshing = true
        lifecycleScope.launch {
            try {
                refresh()
                refreshModuleScope()
                requestRecentBattery()
                multiBrand.refresh()
            } finally {
                refreshing = false
            }
        }
    }

    private suspend fun refreshModuleScope() {
        moduleScope = withContext(Dispatchers.IO) { ModuleStatus.scope() }
    }

    private fun requestRecentBattery() {
        if (pending != null || !resumed) return
        val now = SystemClock.elapsedRealtime()
        lastBatteryRequests.keys.retainAll(ui.devices.map { it.device.address }.toSet())
        for (earbud in ui.devices) {
            val snapshot = earbud.snapshot ?: continue
            val sampled = maxOf(snapshot.getLong("batteryAt"), lastBatteryRequests[earbud.device.address] ?: 0L)
            if (sampled > 0 && now - sampled < 15_000) continue
            val request = earbud.batteryRequest ?: continue
            try {
                request.send()
                lastBatteryRequests[earbud.device.address] = now
            } catch (_: PendingIntent.CanceledException) {
                // The disconnect will invalidate this session.
            }
        }
    }

    private fun setOption(key: String, value: Boolean) {
        if (!DashboardBridge.setOption(this, key, value)) {
            scopeNotice = "Chưa lưu được cài đặt."
        } else if (android.os.Build.VERSION.SDK_INT >= 35 && !multiBrand.updateSettings {
            when (key) {
                "focus" -> it.copy(headsetDetailNotification = value)
                "retainCase" -> it.copy(batteryPresentation = it.batteryPresentation.copy(retainCase = value))
                else -> it
            }
        }) {
            scopeNotice = "Chưa đồng bộ được cài đặt cho tai nghe đa hãng."
        }
        refresh()
    }

    private fun setConnectionPresentation(mode: ConnectionPresentation) {
        if (!DashboardBridge.setConnectionPresentation(this, mode.name)) {
            scopeNotice = "Chưa lưu được kiểu hiển thị kết nối."
        } else if (android.os.Build.VERSION.SDK_INT >= 35 && !multiBrand.updateSettings {
            it.copy(headsetConnectionPresentation = mode.forMultiBrand())
        }) {
            scopeNotice = "Chưa đồng bộ được kiểu hiển thị cho tai nghe đa hãng."
        }
        refresh()
    }

    private fun updateMultiBrandSettings(transform: (ModuleSettings) -> ModuleSettings): Boolean {
        val saved = multiBrand.updateSettings(transform)
        if (!saved) scopeNotice = "Chưa lưu được cài đặt cho tai nghe đa hãng."
        return saved
    }

    private fun ConnectionPresentation.forMultiBrand() = when (this) {
        ConnectionPresentation.SMART, ConnectionPresentation.BOTH -> HeadsetConnectionPresentation.SMART
        ConnectionPresentation.POPUP -> HeadsetConnectionPresentation.BATTERY_POPUP
        ConnectionPresentation.ISLAND -> HeadsetConnectionPresentation.SYSTEM_HINT
        ConnectionPresentation.OFF -> HeadsetConnectionPresentation.OFF
    }

    private fun handleScopes(targets: List<ScopeTarget>) {
        if (scopeBusy) return
        scopeBusy = true
        scopeNotice = null
        lifecycleScope.launch {
            try {
                checkedRoot = withContext(Dispatchers.IO) { ScopeRestart.hasRoot() }
                if (checkedRoot != true) {
                    scopeNotice = "Chưa có quyền root. Cấp quyền cho EarBuds Global trong trình quản lý root."
                    return@launch
                }
                if (targets.isEmpty()) return@launch
                val failed = withContext(Dispatchers.IO) {
                    targets.filter { target ->
                        DashboardBridge.resetReady(applicationContext, target.packageName)
                        !ScopeRestart.restart(target)
                    }
                }
                if (failed.isNotEmpty()) {
                    scopeNotice = "Chưa nạp lại được " + failed.joinToString { it.label } + "."
                }
                refresh()
            } finally {
                scopeBusy = false
            }
        }
    }

    private fun openLink(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        } catch (_: android.content.ActivityNotFoundException) {
            scopeNotice = "Máy chưa có trình duyệt để mở liên kết."
        }
    }

    private fun openBluetooth() = startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
}

private data class Dashboard(val allowed: Boolean = false, val devices: List<Earbud> = emptyList())

private data class Earbud(
    val device: BluetoothDevice,
    val name: String,
    val verified: Boolean,
    val snapshot: Bundle?,
) {
    @Suppress("DEPRECATION")
    val batteryRequest get() = snapshot?.getParcelable<PendingIntent>("batteryRequest")
}

private data class PendingMode(val address: String, val session: Long, val previousResult: Long, val mode: Int)

@Composable
private fun EarbudsDashboard(
    dashboard: Dashboard,
    enrolling: String?,
    pending: PendingMode?,
    notice: String?,
    responding: Set<ScopeTarget>,
    moduleScope: Set<String>?,
    requestPermission: () -> Unit,
    openBluetooth: () -> Unit,
    verify: (Earbud) -> Unit,
    changeMode: (Earbud, Int) -> Unit,
    openSettings: (Earbud) -> Unit,
    multiBrandDevices: List<DeviceSessionSnapshot>,
    refreshMultiBrand: (DeviceSessionSnapshot) -> Unit,
    changeMultiBrandMode: (DeviceSessionSnapshot, NoiseMode) -> Unit,
    openMultiBrandSettings: (DeviceSessionSnapshot) -> Unit,
) {
    val legacyAddresses = dashboard.devices.filter { it.verified }.map { it.device.address.uppercase() }.toSet()
    val activeDevices = multiBrandDevices.filter { it.state.address?.uppercase() !in legacyAddresses }
    val activeAddresses = activeDevices.mapNotNull { it.state.address?.uppercase() }.toSet()
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { IntegrationStatus(responding, moduleScope) }
        if (notice != null) item { Card(insideMargin = PaddingValues(16.dp)) { Text(notice) } }
        if (activeDevices.isNotEmpty()) {
            item { SmallTitle("Tai nghe đang kết nối", insideMargin = PaddingValues(horizontal = 10.dp)) }
            items(activeDevices, key = { "multi:" + it.state.address }) { session ->
                MultiBrandCard(
                    session,
                    refresh = { refreshMultiBrand(session) },
                    changeMode = { changeMultiBrandMode(session, it) },
                    openSettings = { openMultiBrandSettings(session) },
                )
            }
        }
        if (!dashboard.allowed) {
            item {
                Card(insideMargin = PaddingValues(16.dp)) {
                    Text("Cho phép truy cập thiết bị ở gần để chọn tai nghe đã ghép nối.")
                    TextButton("Cấp quyền Bluetooth", requestPermission)
                }
            }
        } else if (dashboard.devices.isEmpty() && activeDevices.isEmpty()) {
            item {
                Card(insideMargin = PaddingValues(16.dp)) {
                    Text("Bật Bluetooth và ghép nối tai nghe trước.")
                    TextButton("Mở Bluetooth", openBluetooth)
                }
            }
        } else {
            val verified = dashboard.devices.filter { it.verified }
            val available = dashboard.devices.filterNot {
                it.verified || it.device.address.uppercase() in activeAddresses
            }
            if (verified.isNotEmpty()) item { SmallTitle("Tai nghe của bạn", insideMargin = PaddingValues(horizontal = 10.dp)) }
            items(verified, key = { it.device.address }) { earbud ->
                DeviceCard(
                    earbud,
                    pending,
                    changeMode = { changeMode(earbud, it) },
                    openSettings = { openSettings(earbud) },
                )
            }
            if (available.isNotEmpty()) item { SmallTitle("Thiết bị đã ghép nối", insideMargin = PaddingValues(horizontal = 10.dp)) }
            items(available, key = { it.device.address }) { earbud ->
                Card(insideMargin = PaddingValues(16.dp)) {
                    Text(earbud.name, fontWeight = FontWeight.SemiBold)
                    TextButton(
                        text = if (enrolling == earbud.device.address) "Đang xác minh…" else "Xác minh tai nghe",
                        enabled = enrolling == null,
                        onClick = { verify(earbud) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceCard(
    earbud: Earbud,
    pending: PendingMode?,
    changeMode: (Int) -> Unit,
    openSettings: () -> Unit,
) {
    val snapshot = earbud.snapshot
    val mode = snapshot?.getInt("mode", -1) ?: -1
    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(earbud.name, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (snapshot == null) "REDMI Buds 8 Lite · Chờ kết nối"
                    else "REDMI Buds 8 Lite · Đã kết nối",
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Image(
                painter = painterResource(R.drawable.redmi_buds_8_lite),
                contentDescription = "Hộp sạc REDMI Buds 8 Lite mở nắp",
                modifier = Modifier.fillMaxWidth().height(176.dp),
                contentScale = ContentScale.Fit,
            )
            if (snapshot != null) {
                EarbudControls(
                    battery = snapshot.getIntArray("battery"),
                    retained = snapshot.getIntArray("batteryRetained"),
                    mode = mode,
                    switching = pending?.address == earbud.device.address,
                    commandEnabled = pending == null,
                    changeMode = changeMode,
                )
            }
            TextButton("Cài đặt Xiaomi và EQ", openSettings, Modifier.fillMaxWidth())
        }
    }
}


