// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds

import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.FloatingNavigationBarDisplayMode
import top.yukonga.miuix.kmp.basic.FloatingNavigationBarItem
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

internal val topTitles = listOf("EarBuds Global", "Cài đặt", "Giới thiệu")
private val navigationLabels = listOf("Trang chủ", "Cài đặt", "Giới thiệu")
private val navigationIcons = listOf(R.drawable.nav_devices, R.drawable.nav_settings, R.drawable.nav_about)
private const val REPOSITORY = "https://github.com/tuankietcom3130-lgtm/EarBudsGlobal"

internal data class IntegrationOptions(
    val popup: Boolean = true,
    val focus: Boolean = true,
    val retainCase: Boolean = true,
)

@Composable
internal fun EarbudsNavigation(page: Int, onSelect: (Int) -> Unit) {
    FloatingNavigationBar(
        horizontalOutSidePadding = 28.dp,
        mode = FloatingNavigationBarDisplayMode.IconAndText,
    ) {
        navigationLabels.forEachIndexed { index, label ->
            FloatingNavigationBarItem(
                selected = page == index,
                onClick = { onSelect(index) },
                icon = ImageVector.vectorResource(navigationIcons[index]),
                label = label,
            )
        }
    }
}

@Composable
internal fun IntegrationStatus(responding: Set<ScopeTarget>, connected: Int) {
    val bluetooth = ScopeTarget.Bluetooth in responding
    val miLink = ScopeTarget.MiLink in responding
    val ready = bluetooth && miLink
    val dark = isSystemInDarkTheme()
    val background = when {
        ready && dark -> Color(0xFF1C3931)
        ready -> Color(0xFFE0F5E9)
        dark -> Color(0xFF38301B)
        else -> Color(0xFFFFF1D5)
    }
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors(color = background)) {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(
                text = when {
                    !bluetooth -> "Đang chờ Bluetooth Xiaomi"
                    !miLink -> "Đang chờ MiLink"
                    else -> "Tích hợp đang phản hồi"
                },
                fontSize = 21.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                when {
                    !bluetooth -> "Bật phạm vi Bluetooth Xiaomi trong LSPosed rồi nạp lại tiến trình."
                    !miLink -> "Bluetooth đã phản hồi. Mở Trung tâm thiết bị để nạp MiLink."
                    else -> "Bluetooth Xiaomi và MiLink đã phản hồi từ khi mở phiên mô-đun."
                },
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(connected.toString() + " tai nghe có phiên điều khiển", fontSize = 14.sp)
        }
    }
}

@Composable
internal fun AppSettings(
    options: IntegrationOptions,
    setOption: (String, Boolean) -> Unit,
    root: Boolean?,
    busy: Boolean,
    responding: Set<ScopeTarget>,
    notice: String?,
    restart: (List<ScopeTarget>) -> Unit,
) {
    var confirmation by remember { mutableStateOf<List<ScopeTarget>?>(null) }
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Section("Hiển thị hệ thống") {
                ToggleRow("Popup khi mở hộp", "Hiện popup pin lớn khi tai nghe kết nối lại.", options.popup) {
                    setOption("popup", it)
                }
                ToggleRow("Thông báo pin Focus", "Hiện pin và nút điều khiển trong bảng thông báo.", options.focus) {
                    setOption("focus", it)
                }
            }
        }
        item {
            Section("Pin") {
                ToggleRow("Giữ pin hộp sạc", "Dùng mức pin hộp đọc được gần nhất trong cùng phiên.", options.retainCase) {
                    setOption("retainCase", it)
                }
            }
        }
        item {
            Section("Quyền và phạm vi") {
                ActionRow("Kiểm tra quyền root", when (root) {
                    true -> "Đã xác nhận UID 0."
                    false -> "Chưa được cấp quyền."
                    null -> "Chạm để kiểm tra bằng trình quản lý root."
                }, enabled = !busy) { restart(emptyList()) }
                ScopeTarget.entries.forEach { target ->
                    InfoRow(target.label, target.packageName + "\n" +
                            if (target in responding) "Đã phản hồi mô-đun" else "Chưa nhận phản hồi")
                }
                InfoRow("Thiết lập phạm vi", "Bật ba ứng dụng trên trong LSPosed. Phản hồi xuất hiện khi tiến trình nạp mô-đun.")
            }
        }
        item {
            Section("Khởi động lại nhanh") {
                ActionRow("Nạp lại tất cả phạm vi", "Kết nối và điều khiển tai nghe có thể gián đoạn trong chốc lát.", !busy) {
                    confirmation = ScopeTarget.entries
                }
                ScopeTarget.entries.forEach { target ->
                    val hint = when (target) {
                        ScopeTarget.Bluetooth -> "Khởi động lại tiến trình Bluetooth Xiaomi và tiến trình popup."
                        ScopeTarget.MiLink -> "Dừng MiLink. Hệ thống sẽ nạp lại khi mở Trung tâm thiết bị."
                        ScopeTarget.Settings -> "Dừng Cài đặt. Hệ thống sẽ nạp lại khi m mở Cài đặt."
                    }
                    ActionRow("Nạp lại " + target.label, hint, !busy) { confirmation = listOf(target) }
                }
                if (busy) InfoRow("Đang xử lý", "Chờ trình quản lý root phản hồi.")
                if (notice != null) Text(notice, Modifier.padding(horizontal = 15.dp, vertical = 10.dp))
            }
        }
    }
    WindowDialog(
        show = confirmation != null,
        title = "Nạp lại phạm vi",
        summary = confirmation?.joinToString { it.label },
        onDismissRequest = { confirmation = null },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton("Hủy", { confirmation = null }, Modifier.weight(1f))
            TextButton("Nạp lại", {
                val targets = confirmation.orEmpty()
                confirmation = null
                if (targets.isNotEmpty()) restart(targets)
            }, Modifier.weight(1f))
        }
    }

}

@Composable
internal fun AboutEarbuds(version: String, openLink: (String) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Section("EarBuds Global") {
                InfoRow("Phiên bản " + version, "Tích hợp REDMI Buds 8 Lite với Bluetooth Xiaomi, Focus và MiLink.")
                InfoRow("Tương thích", "REDMI Buds 8 Lite Global. Đã phát triển trên HyperOS 4 (Dali).")
            }
        }
        item {
            Section("Mã nguồn") {
                ActionRow("EarBudsGlobal", "Xem dự án, lịch sử thay đổi và bản build.") { openLink(REPOSITORY) }
                ActionRow("Báo lỗi", "Gửi lỗi hoặc đề xuất hỗ trợ thiết bị.") { openLink(REPOSITORY + "/issues") }
                ActionRow("GitHub Actions", "Xem các bản thử nghiệm.") { openLink(REPOSITORY + "/actions") }
                ActionRow("Giấy phép GPL-3.0-only", "Xem giấy phép và ghi công trong mã nguồn.") {
                    openLink(REPOSITORY + "/blob/miuix-app/LICENSE")
                }
                ActionRow("HyperEars", "Tham khảo bố cục và cơ chế tích hợp MiLink.") {
                    openLink("https://github.com/silverpoetry/HyperEars")
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        SmallTitle(title)
        Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(vertical = 5.dp), content = content)
    }
}

@Composable
private fun InfoRow(title: String, detail: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Text(detail, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
private fun ToggleRow(title: String, detail: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        InfoRow(title, detail, Modifier.weight(1f))
        Switch(value, change)
    }
}

@Composable
private fun ActionRow(title: String, detail: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        InfoRow(title, detail, Modifier.weight(1f))
        Text("›", fontSize = 24.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}
