// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val labels = listOf("Trái", "Phải", "Hộp sạc")
private val normalBatteryIcons = intArrayOf(
    R.drawable.common_1, R.drawable.common_2, R.drawable.common_3, R.drawable.common_4,
    R.drawable.common_5, R.drawable.common_6, R.drawable.common_7, R.drawable.common_8,
    R.drawable.common_9, R.drawable.common_10,
)
private val chargingBatteryIcons = intArrayOf(
    R.drawable.charge_1, R.drawable.charge_2, R.drawable.charge_3, R.drawable.charge_4,
    R.drawable.charge_5, R.drawable.charge_6, R.drawable.charge_7, R.drawable.charge_8,
    R.drawable.charge_9, R.drawable.charge_10,
)

private data class AncMode(val value: Int, val label: String, val idle: Int, val active: Int)
private val modes = listOf(
    AncMode(2, "Xuyên âm", R.drawable.ic_transparent_off, R.drawable.ic_transparent_on),
    AncMode(1, "Chống ồn", R.drawable.ic_openanc_off, R.drawable.ic_openanc_on),
    AncMode(0, "Tắt", R.drawable.ic_closeanc_off, R.drawable.ic_closeanc_on),
)

@Composable
internal fun EarbudControls(
    battery: IntArray?,
    retained: IntArray?,
    mode: Int,
    switching: Boolean,
    commandEnabled: Boolean,
    changeMode: (Int) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val panelColors = CardDefaults.defaultColors(color = colors.background)
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(vertical = 13.dp), colors = panelColors) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            labels.forEachIndexed { index, label ->
                if (index > 0) {
                    Box(Modifier.width(1.dp).height(46.dp).background(colors.onBackground.copy(alpha = 0.08f)))
                }
                val raw = battery?.getOrNull(index) ?: -1
                val last = retained?.getOrNull(index) ?: -1
                val live = raw >= 0 && (raw and 127) <= 100
                val level = if (live) raw and 127 else last.takeIf { it in 0..100 }
                val charging = live && (raw and 128) != 0
                Column(Modifier.weight(1f).padding(start = 11.dp, end = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        if (level == null) "–" else level.toString() + "%" + if (live) "" else "*",
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                    if (level != null) {
                        val step = ((level - 1) / 10).coerceIn(0, 9)
                        Image(
                            painterResource(if (charging) chargingBatteryIcons[step] else normalBatteryIcons[step]),
                            contentDescription = if (charging) label + " đang sạc" else null,
                            modifier = Modifier.size(23.dp),
                        )
                    }
                }
            }
        }
        if (labels.indices.any { index ->
                (battery?.getOrNull(index) ?: -1) < 0 && (retained?.getOrNull(index) ?: -1) in 0..100
            }) {
            Text("* Mức pin ghi nhận gần nhất", Modifier.padding(start = 11.dp, top = 6.dp),
                color = colors.onSurfaceVariantSummary, fontSize = 12.sp)
        }
    }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(vertical = 10.dp), colors = panelColors) {
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceEvenly) {
            modes.forEach { item ->
                val selected = mode == item.value
                Column(
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                        .selectable(selected = selected, enabled = commandEnabled, role = Role.RadioButton) {
                            changeMode(item.value)
                        }
                        .padding(vertical = 3.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
                        Image(
                            painterResource(if (selected) item.active else item.idle),
                            contentDescription = null,
                            modifier = Modifier.size(if (selected) 54.dp else 44.dp),
                        )
                    }
                    Text(item.label, fontSize = 13.sp, textAlign = TextAlign.Center,
                        color = if (selected) colors.primary else colors.onBackground)
                }
            }
        }
        if (switching || mode == -1) {
            Text(if (switching) "Đang đổi chế độ…" else "Đang chờ trạng thái chống ồn",
                modifier = Modifier.padding(start = 11.dp, top = 5.dp),
                color = colors.onSurfaceVariantSummary, fontSize = 12.sp)
        }
    }
}
