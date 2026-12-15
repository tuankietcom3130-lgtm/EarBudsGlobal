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
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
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
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

class MainActivity : ComponentActivity() {
    private var ui by mutableStateOf(Dashboard())
    private var enrolling: String? by mutableStateOf(null)
    private var pending: PendingMode? by mutableStateOf(null)
    private var notice: String? by mutableStateOf(null)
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
                EarbudsDashboard(
                    ui, enrolling, pending, notice,
                    requestPermission = { bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT) },
                    openBluetooth = ::openBluetooth,
                    verify = ::verify,
                    changeMode = ::changeMode,
                    readBattery = { send(it.batteryRequest) },
                    openSettings = ::openSettings,
                )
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
        val allowed = checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (!allowed) {
            ui = Dashboard()
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        val addresses = DashboardBridge.registrations(this)?.getStringArrayList("addresses").orEmpty().toSet()
        val sessions = DashboardBridge.dashboard(this)?.getParcelableArrayList<Bundle>("devices").orEmpty()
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

    private fun openBluetooth() = startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
}

private data class Dashboard(val allowed: Boolean = false, val devices: List<Earbud> = emptyList())

private data class Earbud(val device: BluetoothDevice, val name: String, val verified: Boolean, val snapshot: Bundle?) {
    @Suppress("DEPRECATION")
    val batteryRequest get() = snapshot?.getParcelable("batteryRequest") as? PendingIntent
}

private data class PendingMode(val address: String, val session: Long, val previousResult: Long, val mode: Int)

@Composable
private fun EarbudsDashboard(
    dashboard: Dashboard,
    enrolling: String?,
    pending: PendingMode?,
    notice: String?,
    requestPermission: () -> Unit,
    openBluetooth: () -> Unit,
    verify: (Earbud) -> Unit,
    changeMode: (Earbud, Int) -> Unit,
    readBattery: (Earbud) -> Unit,
    openSettings: (Earbud) -> Unit,
) {
    Scaffold(topBar = { TopAppBar(title = "EarBuds Global") }) { insets ->
        LazyColumn(
            modifier = Modifier.fillMaxWidth().padding(insets),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (notice != null) item { Card { Text(notice) } }
            if (!dashboard.allowed) {
                item {
                    Card {
                        Text("Cho phép truy cập thiết bị ở gần để chọn tai nghe đã ghép nối.")
                        TextButton("Cấp quyền Bluetooth", requestPermission)
                    }
                }
            } else if (dashboard.devices.isEmpty()) {
                item {
                    Card {
                        Text("Bật Bluetooth và ghép nối tai nghe trước.")
                        TextButton("Mở Bluetooth", openBluetooth)
                    }
                }
            } else {
                val verified = dashboard.devices.filter { it.verified }
                val available = dashboard.devices.filterNot { it.verified }
                if (verified.isNotEmpty()) item { SmallTitle("Tai nghe của bạn") }
                items(verified, key = { it.device.address }) { earbud ->
                    DeviceCard(
                        earbud,
                        pending,
                        changeMode = { changeMode(earbud, it) },
                        readBattery = { readBattery(earbud) },
                        openSettings = { openSettings(earbud) },
                    )
                }
                if (available.isNotEmpty()) item { SmallTitle("Thiết bị đã ghép nối") }
                items(available, key = { it.device.address }) { earbud ->
                    Card {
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
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(earbud.name, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            if (snapshot == null) {
                Text("Đã xác minh · Đang chờ phiên Bluetooth")
            } else {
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
                            text = if (mode == value) "✓ " + label else label,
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
