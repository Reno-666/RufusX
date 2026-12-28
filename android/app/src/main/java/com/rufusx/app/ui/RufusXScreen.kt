package com.rufusx.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FactCheck
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Scanner
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rufusx.app.data.RescueCatalog
import com.rufusx.app.data.RescueGroup
import com.rufusx.app.ui.theme.RufusXColors
import com.rufusx.app.usb.AndroidFlashMode
import com.rufusx.app.usb.IsoInspector
import com.rufusx.app.usb.WindowsExperienceConfig
import java.util.Locale

private enum class DestructiveConfirm { NONE, FLASH, FORMAT, WIPE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RufusXScreen(
    state: RufusXUiState,
    snackbarHostState: SnackbarHostState,
    onRefreshUsb: () -> Unit,
    onRequestUsbPermission: () -> Unit,
    onSelectUsb: (Int) -> Unit,
    onPickIso: () -> Unit,
    onSelectFlashMode: (AndroidFlashMode) -> Unit,
    onUpdateWue: ((WindowsExperienceConfig) -> WindowsExperienceConfig) -> Unit,
    onToggleVerify: (Boolean) -> Unit,
    onComputeChecksum: () -> Unit,
    onStartFlash: () -> Unit,
    onCancelTask: () -> Unit,
    onFormatLabelChange: (String) -> Unit,
    onFormatFat32: () -> Unit,
    onWipeMbr: () -> Unit,
    onScanBadBlocks: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    var currentTab by rememberSaveable { mutableIntStateOf(0) }
    var confirmAction by rememberSaveable { mutableStateOf(DestructiveConfirm.NONE) }
    var showLogDialog by rememberSaveable { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(6.dp).size(20.dp)
                            )
                        }
                        Text("RufusX", fontWeight = FontWeight.Bold)
                        Surface(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                "v1.2",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                actions = {
                    IconButton(onClick = onRefreshUsb, enabled = !state.isBusy) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Làm mới USB OTG")
                    }
                    IconButton(onClick = { showLogDialog = true }) {
                        Icon(Icons.Rounded.Terminal, contentDescription = "Mở nhật ký kỹ thuật")
                    }
                    IconButton(onClick = onToggleTheme) {
                        Icon(
                            imageVector = if (state.darkMode) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                            contentDescription = "Chuyển giao diện Sáng/Tối"
                        )
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(
                    selected = currentTab == 0,
                    onClick = { currentTab = 0 },
                    icon = { Icon(Icons.Rounded.Usb, contentDescription = null) },
                    label = { Text("Ghi ISO") }
                )
                NavigationBarItem(
                    selected = currentTab == 1,
                    onClick = { currentTab = 1 },
                    icon = { Icon(Icons.Rounded.Build, contentDescription = null) },
                    label = { Text("Công cụ USB") }
                )
                NavigationBarItem(
                    selected = currentTab == 2,
                    onClick = { currentTab = 2 },
                    icon = { Icon(Icons.Rounded.HealthAndSafety, contentDescription = null) },
                    label = { Text("Kho ISO (${RescueCatalog.items.size})") }
                )
            }
        }
    ) { innerPadding ->
        AnimatedContent(
            targetState = currentTab,
            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
            label = "TabTransition"
        ) { tab ->
            when (tab) {
                0 -> FlashIsoTab(
                    modifier = Modifier.padding(innerPadding),
                    state = state,
                    onRequestUsbPermission = onRequestUsbPermission,
                    onSelectUsb = onSelectUsb,
                    onPickIso = onPickIso,
                    onSelectFlashMode = onSelectFlashMode,
                    onUpdateWue = onUpdateWue,
                    onToggleVerify = onToggleVerify,
                    onComputeChecksum = onComputeChecksum,
                    onRequestFlash = { confirmAction = DestructiveConfirm.FLASH },
                    onCancelTask = onCancelTask,
                    onCopyHash = { hash -> clipboard.setText(AnnotatedString(hash)) }
                )
                1 -> UsbToolsTab(
                    modifier = Modifier.padding(innerPadding),
                    state = state,
                    onFormatLabelChange = onFormatLabelChange,
                    onRequestFormat = { confirmAction = DestructiveConfirm.FORMAT },
                    onRequestWipe = { confirmAction = DestructiveConfirm.WIPE },
                    onScanBadBlocks = {
                        currentTab = 0
                        onScanBadBlocks()
                    }
                )
                else -> RescueCatalogTab(
                    modifier = Modifier.padding(innerPadding),
                    onOpenUrl = onOpenUrl
                )
            }
        }
    }

    if (confirmAction != DestructiveConfirm.NONE) {
        val usb = state.activeUsb
        val (title, body, confirmLabel, action) = when (confirmAction) {
            DestructiveConfirm.FLASH -> Quad(
                "Xóa sạch USB và ghi ISO?",
                "Thiết bị đích: ${usb?.title ?: "USB"}\n" +
                    "Dung lượng: ${usb?.blockInfo?.let { IsoInspector.formatBytes(it.totalBytes) } ?: "?"}\n" +
                    "Tệp nguồn: ${state.selectedImage?.filename ?: ""}\n" +
                    "Chế độ: ${if (state.flashMode == AndroidFlashMode.WINDOWS_UEFI_EXFAT) "Windows UEFI:NTFS" else "DD / Raw"}\n\n" +
                    "Toàn bộ dữ liệu trên USB OTG sẽ bị ghi đè vĩnh viễn.",
                "Xóa & Ghi USB",
                onStartFlash
            )
            DestructiveConfirm.FORMAT -> Quad(
                "Định dạng nhanh FAT32?",
                "Thiết bị: ${usb?.title ?: "USB"}\nNhãn mới: ${state.formatLabel}\n\nToàn bộ phân vùng và tệp cũ trên USB sẽ bị xóa sạch.",
                "Định dạng FAT32",
                onFormatFat32
            )
            DestructiveConfirm.WIPE -> Quad(
                "Xóa sạch bảng phân vùng MBR/GPT?",
                "Thiết bị: ${usb?.title ?: "USB"}\n\nGhi 0 vào 2 MiB đầu USB để xóa sạch cấu trúc phân vùng lỗi. Mọi dữ liệu sẽ mất.",
                "Xóa sạch MBR/GPT",
                onWipeMbr
            )
            DestructiveConfirm.NONE -> Quad("", "", "", {})
        }

        AlertDialog(
            onDismissRequest = { confirmAction = DestructiveConfirm.NONE },
            icon = { Icon(Icons.Rounded.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(title, fontWeight = FontWeight.Bold) },
            text = { Text(body) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmAction = DestructiveConfirm.NONE
                        action()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text(confirmLabel) }
            },
            dismissButton = {
                TextButton(onClick = { confirmAction = DestructiveConfirm.NONE }) { Text("Hủy bỏ") }
            }
        )
    }

    if (showLogDialog) {
        val fullLogs = state.logs.joinToString("\n").ifBlank { "Chưa có nhật ký nào." }
        AlertDialog(
            onDismissRequest = { showLogDialog = false },
            title = { Text("Nhật ký kỹ thuật RufusX") },
            text = {
                Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(fullLogs, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(fullLogs))
                    showLogDialog = false
                }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Sao chép")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogDialog = false }) { Text("Đóng") }
            }
        )
    }
}

private data class Quad(val a: String, val b: String, val c: String, val d: () -> Unit)

@Composable
private fun HeroStatusStrip(state: RufusXUiState) {
    val usbReady = state.activeUsb?.blockInfo != null
    val isoReady = state.selectedImage != null
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HeroMiniCard(
            modifier = Modifier.weight(1f),
            tag = "USB OTG",
            ready = usbReady,
            title = state.activeUsb?.title ?: "Chưa cắm USB",
            subtitle = state.activeUsb?.blockInfo?.let { IsoInspector.formatBytes(it.totalBytes) } ?: "Cắm qua cáp OTG"
        )
        HeroMiniCard(
            modifier = Modifier.weight(1f),
            tag = "TỆP ISO",
            ready = isoReady,
            title = state.selectedImage?.filename ?: "Chưa chọn ISO",
            subtitle = state.selectedImage?.let { IsoInspector.formatBytes(it.sizeBytes) } ?: "Chọn từ bộ nhớ"
        )
    }
}

@Composable
private fun HeroMiniCard(
    modifier: Modifier,
    tag: String,
    ready: Boolean,
    title: String,
    subtitle: String
) {
    val borderColor = if (ready) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
    else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, borderColor),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (ready) Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            Color.Transparent
                        )
                    ) else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent))
                )
                .padding(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    )
                    Text(tag, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlashIsoTab(
    modifier: Modifier,
    state: RufusXUiState,
    onRequestUsbPermission: () -> Unit,
    onSelectUsb: (Int) -> Unit,
    onPickIso: () -> Unit,
    onSelectFlashMode: (AndroidFlashMode) -> Unit,
    onUpdateWue: ((WindowsExperienceConfig) -> WindowsExperienceConfig) -> Unit,
    onToggleVerify: (Boolean) -> Unit,
    onComputeChecksum: () -> Unit,
    onRequestFlash: () -> Unit,
    onCancelTask: () -> Unit,
    onCopyHash: (String) -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        HeroStatusStrip(state)

        // Thẻ 1: Thiết bị USB OTG
        SectionCard(title = "1. Thiết bị USB OTG (Không cần Root)") {
            if (state.usbDevices.isEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Rounded.Usb, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "Chưa phát hiện USB OTG. Cắm USB qua đầu chuyển OTG vào điện thoại rồi chạm biểu tượng Làm mới ở góc trên.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                state.usbDevices.forEachIndexed { idx, dev ->
                    val selected = idx == state.selectedUsbIndex
                    Card(
                        onClick = { if (!state.isBusy) onSelectUsb(idx) },
                        colors = CardDefaults.cardColors(
                            containerColor = if (selected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.background
                        ),
                        border = BorderStroke(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = if (dev.blockInfo != null) Icons.Rounded.CheckCircle else Icons.Rounded.Usb,
                                contentDescription = null,
                                tint = if (dev.blockInfo != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(dev.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    dev.subtitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                val active = state.activeUsb
                if (active != null && !active.hasPermission) {
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = onRequestUsbPermission,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Rounded.Security, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Cấp quyền truy cập USB OTG")
                    }
                }
            }
        }

        // Thẻ 2: Chọn tệp ISO / IMG
        SectionCard(title = "2. Nguồn tệp ISO / IMG") {
            val img = state.selectedImage
            if (img == null) {
                Text(
                    "Hỗ trợ Windows 7/10/11 (kể cả Ghost Spectre), Linux (CachyOS, EndeavourOS, Debian, Ubuntu...), Android PC, Ventoy và .img.gz.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(img.filename, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AssistChip(onClick = {}, label = { Text(IsoInspector.formatBytes(img.sizeBytes)) })
                    if (img.isGzip) AssistChip(onClick = {}, label = { Text("GZIP Streaming") })
                    if (img.isWindowsIso) AssistChip(onClick = {}, label = { Text("Windows ISO") })
                    if (img.isAndroidIso) AssistChip(onClick = {}, label = { Text("Android-x86 / PC") })
                    if (img.isHybridMbr || img.isGpt) AssistChip(onClick = {}, label = { Text("Hybrid Bootable") })
                    if (img.isUdf) AssistChip(onClick = {}, label = { Text("UDF") })
                    if (img.isIso9660) AssistChip(onClick = {}, label = { Text("ISO-9660") })
                    if (img.volumeLabel.isNotBlank()) AssistChip(onClick = {}, label = { Text(img.volumeLabel) })
                }
                if (img.warnings.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(Icons.Rounded.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                            Text(
                                img.warnings.joinToString("\n"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onPickIso,
                    enabled = !state.isBusy,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (img == null) "Chọn tệp ISO" else "Đổi tệp ISO")
                }
                OutlinedButton(
                    onClick = onComputeChecksum,
                    enabled = !state.isBusy && img != null,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.FactCheck, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("SHA-256")
                }
            }

            if (state.lastSha256 != null) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("SHA-256:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(state.lastSha256, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium)
                    }
                    IconButton(onClick = { onCopyHash(state.lastSha256) }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Sao chép SHA-256")
                    }
                }
            }
        }

        // Thẻ 3: Chế độ ghi & Tiến độ
        SectionCard(title = "3. Chế độ ghi & Xác minh") {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.flashMode == AndroidFlashMode.DD_RAW,
                    onClick = { if (!state.isBusy) onSelectFlashMode(AndroidFlashMode.DD_RAW) },
                    label = { Text("DD / Raw (Linux · Android PC · Rescue)") }
                )
                FilterChip(
                    selected = state.flashMode == AndroidFlashMode.WINDOWS_UEFI_EXFAT,
                    onClick = { if (!state.isBusy) onSelectFlashMode(AndroidFlashMode.WINDOWS_UEFI_EXFAT) },
                    label = { Text("Windows UEFI:NTFS (Win 7/10/11)") }
                )
            }

            AnimatedVisibility(
                visible = state.flashMode == AndroidFlashMode.WINDOWS_UEFI_EXFAT,
                enter = fadeIn(tween(180)) + expandVertically(tween(200)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(160))
            ) {
                val wue = state.windowsExperience
                Column {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Tạo autounattend.xml (Rufus 4.16)", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "Tự bỏ qua TPM 2.0, Secure Boot, 4 GB RAM, Microsoft Account và khôi phục menu chuột phải cổ điển.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = wue.enabled,
                            onCheckedChange = { onUpdateWue { c -> c.copy(enabled = it) } },
                            enabled = !state.isBusy
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = state.flashMode == AndroidFlashMode.DD_RAW,
                enter = fadeIn(tween(180)) + expandVertically(tween(200)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(160))
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Xác minh SHA-256 sau khi ghi", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Đọc ngược lại dữ liệu từ USB để chắc chắn không lỗi bit khi cắm vào PC hỏng.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = state.verifyAfterWrite, onCheckedChange = onToggleVerify, enabled = !state.isBusy)
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            Text(state.stageText, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            if (state.isIndeterminate) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(999.dp))
                )
            } else {
                LinearProgressIndicator(
                    progress = { state.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(999.dp))
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = if (state.isIndeterminate) IsoInspector.formatBytes(state.writtenBytes)
                    else "${(state.progress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
                )
                Text(
                    text = String.format(Locale.US, "%.1f MB/s · ETA %s", state.speedMbps, formatEta(state.etaSeconds)),
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(12.dp))
            if (state.isBusy) {
                Button(
                    onClick = onCancelTask,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(54.dp)
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Dừng tác vụ", fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = onRequestFlash,
                    enabled = state.canFlash,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(54.dp)
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Bắt đầu ghi vào USB OTG", fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun UsbToolsTab(
    modifier: Modifier,
    state: RufusXUiState,
    onFormatLabelChange: (String) -> Unit,
    onRequestFormat: () -> Unit,
    onRequestWipe: () -> Unit,
    onScanBadBlocks: () -> Unit
) {
    val usbReady = !state.isBusy && state.activeUsb?.blockInfo != null
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionCard(title = "Cứu & Định dạng nhanh FAT32 (Không cần Root)") {
            Text(
                "Sau khi ghi ISO cứu hộ, USB thường bị báo sai dung lượng. Công cụ này tạo lại MBR + FAT32 sạch đầy dung lượng ngay trên điện thoại.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = state.formatLabel,
                onValueChange = onFormatLabelChange,
                label = { Text("Nhãn ổ đĩa FAT32 (tối đa 11 ký tự)") },
                singleLine = true,
                enabled = !state.isBusy,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onRequestFormat,
                enabled = usbReady,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Icon(Icons.Rounded.CleaningServices, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Định dạng nhanh FAT32")
            }
        }

        SectionCard(title = "Chẩn đoán & Xóa bảng phân vùng lỗi") {
            OutlinedButton(
                onClick = onScanBadBlocks,
                enabled = usbReady,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Icon(Icons.Rounded.Scanner, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Quét kiểm tra Bad Blocks (256 MB đầu — Chỉ đọc)")
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = onRequestWipe,
                enabled = usbReady,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Icon(Icons.Rounded.DeleteForever, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Xóa sạch MBR / GPT (Wipe 2 MiB đầu USB)")
            }
        }
    }
}

@Composable
private fun RescueCatalogTab(
    modifier: Modifier,
    onOpenUrl: (String) -> Unit
) {
    var selectedGroup by rememberSaveable { mutableStateOf(RescueGroup.ALL) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    val filtered = remember(selectedGroup, searchQuery) {
        val q = searchQuery.trim().lowercase()
        RescueCatalog.items.filter { item ->
            (selectedGroup == RescueGroup.ALL || item.group == selectedGroup) &&
                (q.isEmpty() ||
                    item.name.lowercase().contains(q) ||
                    item.category.lowercase().contains(q) ||
                    item.summary.lowercase().contains(q))
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Kho ISO Cứu Hộ & Hệ Điều Hành (${RescueCatalog.items.size})",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    "Windows (gốc & Ghost Spectre), CachyOS, EndeavourOS, Debian, công cụ cứu hộ và Android PC.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Tìm Ghost Spectre, CachyOS, Debian, Win 10...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Clear, contentDescription = "Xóa tìm kiếm")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(RescueGroup.entries) { grp ->
                        val cnt = if (grp == RescueGroup.ALL) RescueCatalog.items.size
                        else RescueCatalog.items.count { it.group == grp }
                        FilterChip(
                            selected = selectedGroup == grp,
                            onClick = { selectedGroup = grp },
                            label = { Text("${grp.label} ($cnt)") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            )
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                Text(
                    "Không tìm thấy bản ISO phù hợp.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp)
                )
            }
        }

        items(filtered, key = { it.id }) { item ->
            val groupTint = when (item.group) {
                RescueGroup.WINDOWS -> RufusXColors.InfoBlue
                RescueGroup.LINUX -> RufusXColors.AccentBright
                RescueGroup.RESCUE -> RufusXColors.WarningAmber
                RescueGroup.ANDROID -> RufusXColors.InfoCyan
                RescueGroup.ALL -> MaterialTheme.colorScheme.primary
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(item.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            item.sizeHint,
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = groupTint.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                item.category,
                                style = MaterialTheme.typography.labelMedium,
                                color = groupTint,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                        Text(
                            item.androidReadyNote,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        item.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = { onOpenUrl(item.downloadUrl) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Mở trang tải")
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            content()
        }
    }
}

private fun formatEta(seconds: Long): String {
    if (seconds < 0) return "--:--"
    val mins = seconds / 60
    val secs = seconds % 60
    val hrs = mins / 60
    return if (hrs > 0) String.format(Locale.US, "%02d:%02d:%02d", hrs, mins % 60, secs)
    else String.format(Locale.US, "%02d:%02d", mins, secs)
}
