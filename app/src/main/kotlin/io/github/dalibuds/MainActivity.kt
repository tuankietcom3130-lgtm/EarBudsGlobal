// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds

import android.Manifest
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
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
    private var responding by mutableStateOf(emptySet<ScopeTarget>())
    private var options by mutableStateOf(IntegrationOptions())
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MiuixTheme(colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                var page by rememberSaveable { mutableStateOf(0) }
                val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
                Box(Modifier.fillMaxSize()) {
                    key(page) {
                        val scroll = MiuixScrollBehavior()
                        Scaffold(
                            modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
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
                                    0 -> EarbudsDashboard(
                                        ui, enrolling, pending, notice, responding,
                                        requestPermission = {
                                            bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                        },
                                        openBluetooth = ::openBluetooth,
                                        verify = ::verify,
                                        changeMode = ::changeMode,
                                        readBattery = { send(it.batteryRequest) },
                                        openSettings = ::openSettings,
                                    )
                                    1 -> AppSettings(
                                        options, ::setOption, checkedRoot, scopeBusy, responding,
                                        scopeNotice, backdrop, ::handleScopes,
                                    )
                                    2 -> AboutEarbuds(
                                        version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(),
                                        openLink = ::openLink,
                                    )
                                }
                            }
                        }
                    }
                    EarbudsNavigation(page, backdrop, Modifier.align(Alignment.BottomCenter),
                        onRefresh = ::refreshDevices, onSelect = { page = it })
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(DashboardBridge.stateUri(), true, observer)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onStop() {
        contentResolver.unregisterContentObserver(observer)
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
            popup = config?.getBoolean("popup", true) ?: true,
            focus = config?.getBoolean("focus", true) ?: true,
            retainCase = config?.getBoolean("retainCase", true) ?: true,
        )
        val allowed = checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (!allowed) {
            ui = Dashboard()
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        val addresses = DashboardBridge.registrations(this)?.getStringArrayList("addresses").orEmpty().toSet()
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
        refresh()
        ui.devices.mapNotNull { it.batteryRequest }.forEach { send(it) }
    }

    private fun setOption(key: String, value: Boolean) {
        if (!DashboardBridge.setOption(this, key, value)) scopeNotice = "Chưa lưu được cài đặt."
        refresh()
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
                scopeNotice = if (failed.isEmpty()) {
                    "Đã gửi lệnh. Mở lại Trung tâm thiết bị hoặc Cài đặt để hệ thống nạp các tiến trình tương ứng."
                } else {
                    "Lệnh chưa thành công với " + failed.joinToString { it.label } + "."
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

private data class Earbud(val device: BluetoothDevice, val name: String, val verified: Boolean, val snapshot: Bundle?) {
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
    requestPermission: () -> Unit,
    openBluetooth: () -> Unit,
    verify: (Earbud) -> Unit,
    changeMode: (Earbud, Int) -> Unit,
    readBattery: (Earbud) -> Unit,
    openSettings: (Earbud) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { IntegrationStatus(responding, dashboard.devices.count { it.snapshot != null }) }
        if (notice != null) item { Card(insideMargin = PaddingValues(16.dp)) { Text(notice) } }
        if (!dashboard.allowed) {
            item {
                Card(insideMargin = PaddingValues(16.dp)) {
                    Text("Cho phép truy cập thiết bị ở gần để chọn tai nghe đã ghép nối.")
                    TextButton("Cấp quyền Bluetooth", requestPermission)
                }
            }
        } else if (dashboard.devices.isEmpty()) {
            item {
                Card(insideMargin = PaddingValues(16.dp)) {
                    Text("Bật Bluetooth và ghép nối tai nghe trước.")
                    TextButton("Mở Bluetooth", openBluetooth)
                }
            }
        } else {
            val verified = dashboard.devices.filter { it.verified }
            val available = dashboard.devices.filterNot { it.verified }
            if (verified.isNotEmpty()) item { SmallTitle("Tai nghe của bạn", insideMargin = PaddingValues(horizontal = 10.dp)) }
            items(verified, key = { it.device.address }) { earbud ->
                DeviceCard(
                    earbud,
                    pending,
                    changeMode = { changeMode(earbud, it) },
                    readBattery = { readBattery(earbud) },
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
    readBattery: () -> Unit,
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
                contentDescription = "REDMI Buds 8 Lite với hộp sạc mở",
                modifier = Modifier.fillMaxWidth().aspectRatio(2f).clip(RoundedCornerShape(16.dp)),
                contentScale = ContentScale.Crop,
            )
            if (snapshot != null) {
                val battery = snapshot.getIntArray("battery")
                val retained = snapshot.getIntArray("batteryRetained")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Tai trái", "Tai phải", "Hộp sạc").forEachIndexed { index, label ->
                        val raw = battery?.getOrNull(index) ?: -1
                        val last = retained?.getOrNull(index) ?: -1
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(label, fontSize = 13.sp)
                            Text(batteryLabel(raw, last), fontSize = 19.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                if ((0..2).any { (battery?.getOrNull(it) ?: -1) < 0 && (retained?.getOrNull(it) ?: -1) >= 0 }) {
                    Text("* Mức pin ghi nhận gần nhất", fontSize = 13.sp)
                }
                if (pending?.address == earbud.device.address) {
                    Text("Đang đổi chế độ…", fontSize = 13.sp)
                } else if (mode == -1) {
                    Text("Đang chờ trạng thái kiểm soát tiếng ồn", fontSize = 13.sp)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(2 to "Xuyên âm", 1 to "Chống ồn", 0 to "Tắt").forEach { (value, label) ->
                        TextButton(
                            text = label,
                            modifier = Modifier.weight(1f),
                            insideMargin = PaddingValues(3.dp),
                            colors = if (mode == value) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors(),
                            enabled = pending == null,
                            onClick = { changeMode(value) },
                        )
                    }
                }
                TextButton("Cập nhật pin", readBattery, Modifier.fillMaxWidth())
            }
            TextButton("Cài đặt Xiaomi và EQ", openSettings, Modifier.fillMaxWidth())
        }
    }
}

private fun batteryLabel(raw: Int, retained: Int): String = when {
    raw >= 0 -> (raw and 127).toString() + if ((raw and 128) != 0) "% ⚡" else "%"
    retained >= 0 -> retained.toString() + "%*"
    else -> "–"
}
