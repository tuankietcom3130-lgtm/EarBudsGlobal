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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import dev.hyperears.integration.EarbudAdapterRegistry
import dev.hyperears.settings.ModuleSettings
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationBarDefaults
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.AuthenticityCheck
import top.yukonga.miuix.kmp.icon.symbol.Bluetooth
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Power
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.toImageVector

internal val topTitles = listOf("EarBuds Global", "Cài đặt", "Giới thiệu")
private val navigationLabels = listOf("Trang chủ", "Cài đặt", "Giới thiệu")
private const val REPOSITORY = "https://github.com/tuankietcom3130-lgtm/EarBudsGlobal"

internal data class IntegrationOptions(
    val presentation: ConnectionPresentation = ConnectionPresentation.BOTH,
    val focus: Boolean = true,
    val retainCase: Boolean = true,
)

private fun ConnectionPresentation.label(): String = when (this) {
    ConnectionPresentation.SMART -> "Thông minh"
    ConnectionPresentation.POPUP -> "Chỉ popup"
    ConnectionPresentation.ISLAND -> "Chỉ HyperIsland"
    ConnectionPresentation.BOTH -> "Popup và HyperIsland"
    ConnectionPresentation.OFF -> "Tắt"
}

@Composable
internal fun EarbudsNavigation(
    page: Int,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    onScopeMenu: () -> Unit,
    onSelect: (Int) -> Unit,
) {
    val items = remember {
        listOf(MiuixIcons.Symbol.HomeScreen, MiuixIcons.Symbol.Settings, MiuixIcons.Symbol.Info)
            .mapIndexed { index, symbol ->
                GlassNavigationItem(symbol.toImageVector(), label = navigationLabels[index])
            }
    }
    GlassNavigationBar(
        items = items,
        selectedIndex = page,
        onSelect = onSelect,
        backdrop = backdrop,
        modifier = modifier.padding(horizontal = 20.dp),
        trailingAction = if (page == 0) {
            {
                GlassIconButton(
                    onClick = onScopeMenu,
                    backdrop = backdrop,
                    size = GlassNavigationBarDefaults.Height,
                ) {
                    Symbol(MiuixIcons.Symbol.Power, "Nạp lại phạm vi mô-đun",
                        tint = MiuixTheme.colorScheme.onBackground)
                }
            }
        } else null,
    )
}

@Composable
internal fun IntegrationStatus(responding: Set<ScopeTarget>, moduleScope: Set<String>?) {
    val selected = moduleScope?.let { scope -> ScopeTarget.entries.count { it.packageName in scope } }
    val miLink = ScopeTarget.MiLink in responding
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StatusCard(
            title = "Mô-đun LSPosed",
            detail = if (selected == null) "Chưa xác nhận" else "Đã bật · " + selected + "/3 phạm vi",
            ready = selected != null,
            icon = MiuixIcons.Symbol.AuthenticityCheck,
            modifier = Modifier.weight(1f),
        )
        StatusCard(
            title = "MiLink",
            detail = if (miLink) "Đã phản hồi" else "Mở Trung tâm thiết bị",
            ready = miLink,
            icon = MiuixIcons.Symbol.Bluetooth,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StatusCard(
    title: String,
    detail: String,
    ready: Boolean,
    icon: VariableSymbol,
    modifier: Modifier,
) {
    val dark = isSystemInDarkTheme()
    val accent = if (ready) {
        if (dark) Color(0xFF82DBAC) else Color(0xFF146942)
    } else {
        if (dark) Color(0xFFF2CD74) else Color(0xFF805910)
    }
    val background = if (ready) {
        if (dark) Color(0xFF19352C) else Color(0xFFE0F5E9)
    } else {
        if (dark) Color(0xFF39301D) else Color(0xFFFFF1D5)
    }
    Card(
        modifier = modifier,
        insideMargin = PaddingValues(horizontal = 13.dp, vertical = 14.dp),
        colors = CardDefaults.defaultColors(color = background),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Symbol(icon, null, Modifier.size(23.dp), tint = accent)
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, fontSize = 12.sp, color = accent)
        }
    }
}

@Composable
internal fun ScopeMenu(
    show: Boolean,
    backdrop: Backdrop,
    busy: Boolean,
    dismiss: () -> Unit,
    restart: (List<ScopeTarget>) -> Unit,
) {
    var selected by remember(show) { mutableStateOf(emptySet<ScopeTarget>()) }
    GlassDialog(
        backdrop = backdrop,
        show = show,
        title = "Nạp lại phạm vi",
        summary = "Chọn tiến trình cần nạp lại. Bluetooth có thể gián đoạn trong chốc lát.",
        onDismissRequest = dismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ScopeTarget.entries.forEach { target ->
                ToggleRow(target.label, target.packageName, target in selected) { enabled ->
                    selected = if (enabled) selected + target else selected - target
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton("Hủy", dismiss, Modifier.weight(1f))
                TextButton(
                    "Nạp lại", modifier = Modifier.weight(1f), enabled = selected.isNotEmpty() && !busy,
                    onClick = {
                        val targets = ScopeTarget.entries.filter { it in selected }
                        dismiss()
                        restart(targets)
                    },
                )
            }
        }
    }
}

@Composable
internal fun AppSettings(
    options: IntegrationOptions,
    setOption: (String, Boolean) -> Unit,
    setPresentation: (ConnectionPresentation) -> Unit,
    root: Boolean?,
    busy: Boolean,
    responding: Set<ScopeTarget>,
    notice: String?,
    backdrop: Backdrop,
    restart: (List<ScopeTarget>) -> Unit,
    multiBrandSettings: ModuleSettings,
    updateMultiBrand: ((ModuleSettings) -> ModuleSettings) -> Boolean,
) {
    var showAdapters by remember { mutableStateOf(false) }
    var chosenBrand by remember { mutableStateOf<String?>(null) }
    val adapterGroups = remember { EarbudAdapterRegistry.groups }
    var confirmation by remember { mutableStateOf<List<ScopeTarget>?>(null) }
    var choosePresentation by remember { mutableStateOf(false) }
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Section("Hiển thị hệ thống") {
                ActionRow("Hiển thị khi kết nối", options.presentation.label()) {
                    choosePresentation = true
                }
                ToggleRow("Thông báo pin Focus", "Hiện pin và nút điều khiển trong bảng thông báo.", options.focus) {
                    setOption("focus", it)
                }
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 35) item {
            Section("Tai nghe đa hãng") {
                ToggleRow("Tích hợp đa hãng", "Đọc pin và điều khiển các mẫu tương thích.",
                    !multiBrandSettings.modulePaused) { enabled ->
                    updateMultiBrand { it.copy(modulePaused = !enabled) }
                }
                ActionRow("Hãng và mẫu hỗ trợ", "Xem và bật hoặc tắt từng adapter.") {
                    chosenBrand = null
                    showAdapters = true
                }
            }
        }
        item {
            Section("Pin") {
                ToggleRow("Giữ pin hộp sạc", "Hiện mức pin hộp gần nhất của tai nghe khi hộp ngừng báo pin.", options.retainCase) {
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
                        ScopeTarget.PlatformBluetooth -> "Nạp lại Bluetooth Android cho adapter đa hãng. Tai nghe sẽ ngắt tạm thời."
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
    GlassDialog(
        backdrop = backdrop,
        show = showAdapters,
        title = adapterGroups.firstOrNull { it.id == chosenBrand }?.displayName ?: "Hãng và mẫu hỗ trợ",
        onDismissRequest = { showAdapters = false },
    ) {
        val group = adapterGroups.firstOrNull { it.id == chosenBrand }
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            if (group == null) {
                items(adapterGroups, key = { it.id }) { brand ->
                    ActionRow(brand.displayName, "${brand.adapters.size} adapter") { chosenBrand = brand.id }
                }
            } else {
                item { TextButton("Tất cả hãng", { chosenBrand = null }) }
                items(group.adapters, key = { it.id }) { adapter ->
                    if (adapter.id == "01013A01") {
                        Text(adapter.displayName, Modifier.padding(vertical = 12.dp))
                    } else {
                        ToggleRow(adapter.displayName, adapter.id, adapter.id !in multiBrandSettings.disabledAdapterIds) { enabled ->
                            updateMultiBrand {
                                it.copy(disabledAdapterIds = if (enabled) it.disabledAdapterIds - adapter.id
                                    else it.disabledAdapterIds + adapter.id)
                            }
                        }
                    }
                }
            }
        }
    }
    GlassDialog(
        backdrop = backdrop,
        show = choosePresentation,
        title = "Hiển thị khi kết nối",
        onDismissRequest = { choosePresentation = false },
    ) {
        ConnectionPresentation.entries.forEach { mode ->
            val detail = when (mode) {
                ConnectionPresentation.SMART -> "Popup ở màn hình chính, HyperIsland trong ứng dụng."
                ConnectionPresentation.POPUP -> "Hiện bảng pin khi tai nghe kết nối lại."
                ConnectionPresentation.ISLAND -> "Dùng thông báo kết nối gốc của Xiaomi."
                ConnectionPresentation.BOTH -> "Dùng cả hai kiểu trên Buds 8 Lite. Các mẫu khác dùng Thông minh."
                ConnectionPresentation.OFF -> "Tắt hai kiểu hiển thị kết nối của tai nghe này."
            }
            ActionRow(
                mode.label() + if (mode == options.presentation) "  ✓" else "",
                detail,
            ) {
                choosePresentation = false
                setPresentation(mode)
            }
        }
    }
    GlassDialog(
        backdrop = backdrop,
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
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 96.dp),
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
        GlassCard(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(vertical = 5.dp), content = content)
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
        Symbol(MiuixIcons.Symbol.ChevronForward, null, Modifier.size(18.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}
