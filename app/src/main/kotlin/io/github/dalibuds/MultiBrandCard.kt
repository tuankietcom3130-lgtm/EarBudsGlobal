// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hyperears.integration.BatteryReading
import dev.hyperears.integration.BatterySource
import dev.hyperears.integration.HeadsetFormFactor
import dev.hyperears.integration.NoiseMode
import dev.hyperears.integration.SystemProfileState
import dev.hyperears.ui.dashboard.DeviceSessionSnapshot
import dev.hyperears.ui.dashboard.DeviceSessionUiProjector
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun MultiBrandCard(
    session: DeviceSessionSnapshot,
    refresh: () -> Unit,
    changeMode: (NoiseMode) -> Unit,
    openSettings: () -> Unit,
) {
    val state = session.state
    val model = DeviceSessionUiProjector.project(session)
    val battery = state.battery
    val aggregate = battery.overall.available ||
        state.adapter?.batterySource == BatterySource.SYSTEM_AGGREGATE ||
        state.adapter?.formFactor == HeadsetFormFactor.HEADPHONES
    val readings = buildList {
        if (aggregate) {
            add("Pin" to (listOf(battery.overall, battery.left, battery.right).firstOrNull { it.available }
                ?: battery.overall).label())
        } else {
            add("Trái" to battery.left.label())
            add("Phải" to battery.right.label())
        }
        if (!aggregate || state.batteryForDisplay.case.available) {
            val cached = !battery.case.available && state.retainedCasePercent != null
            add(if (cached) "Hộp sạc gần nhất" to state.batteryForDisplay.case.label()
                else "Hộp sạc" to battery.case.label())
        }
    }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(state.deviceName ?: model.adapterName, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            val status = if (state.lifecycle.systemProfile == SystemProfileState.CONNECTED) "Đã kết nối" else "Chờ kết nối"
            Text("${model.adapterName} · $status", fontSize = 13.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            if (readings.any { it.second != "–" }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    readings.forEach { (label, percent) ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(label, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            Text(percent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            model.noiseControl?.let { control ->
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(control.supportedModes) { mode ->
                        TextButton(
                            text = mode.label() + if (mode == control.selectedMode) " ✓" else "",
                            enabled = control.enabled && mode != control.selectedMode,
                            onClick = { changeMode(mode) },
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton("Cài đặt tai nghe", openSettings, Modifier.weight(1f))
                TextButton("Làm mới pin", refresh, Modifier.weight(1f), enabled = state.connected)
            }
        }
    }
}

private fun BatteryReading.label(): String =
    percent?.let { "$it%" + if (charging) " ⚡" else "" } ?: "–"

private fun NoiseMode.label(): String = when (this) {
    NoiseMode.ANC -> "Chống ồn"
    NoiseMode.OFF -> "Tắt"
    NoiseMode.TRANSPARENCY -> "Xuyên âm"
    NoiseMode.WIND -> "Giảm tiếng gió"
}
