package io.github.watchlink.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.watchlink.xposed.WatchFaceFileCatalog
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class SavedWatchFaceItem(
    val id: String,
    val fileName: String,
    val displayTitle: String,
    val version: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val documentUri: Uri?,
    val localFile: File?,
    val preview: Bitmap?,
)

internal class WatchFaceLibraryState(
    val loading: Boolean,
    val items: List<SavedWatchFaceItem>,
    val confirmDeleteId: String?,
    val previewItem: SavedWatchFaceItem?,
    val onRefresh: () -> Unit,
    val onShare: (SavedWatchFaceItem) -> Unit,
    val onDeleteClick: (SavedWatchFaceItem) -> Unit,
    val onOpenPreview: (SavedWatchFaceItem) -> Unit,
    val onDismissPreview: () -> Unit,
) {
    val totalSizeBytes: Long
        get() = items.sumOf { it.sizeBytes.coerceAtLeast(0L) }
}

/**
 * Lightweight in-process LRU cache for parsed .hwt metadata and sampled thumbnails.
 * Keyed by document/path identity + size + lastModified so unchanged files avoid repeated ZIP I/O.
 */
private object WatchFacePreviewCache {
    private const val MAX_ENTRIES = 64

    data class Entry(
        val metadata: WatchFaceFileCatalog.HwtMetadata,
        val thumbnail: Bitmap?,
    )

    private val lock = Any()
    private val map = object : LinkedHashMap<String, Entry>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
            size > MAX_ENTRIES
    }

    fun keyOf(id: String, sizeBytes: Long, lastModified: Long): String = "$id|$sizeBytes|$lastModified"

    fun get(key: String): Entry? = synchronized(lock) { map[key] }

    fun put(key: String, entry: Entry) {
        synchronized(lock) { map[key] = entry }
    }

    fun removePrefix(idPrefix: String) {
        synchronized(lock) {
            val iter = map.keys.iterator()
            while (iter.hasNext()) {
                if (iter.next().startsWith("$idPrefix|")) iter.remove()
            }
        }
    }
}

@Composable
internal fun rememberWatchFaceLibraryState(treeUri: String): WatchFaceLibraryState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refreshTick by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var items by remember { mutableStateOf<List<SavedWatchFaceItem>>(emptyList()) }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }
    var previewItem by remember { mutableStateOf<SavedWatchFaceItem?>(null) }

    LaunchedEffect(treeUri, refreshTick) {
        loading = true
        confirmDeleteId = null
        items = withContext(Dispatchers.IO) {
            loadSavedWatchFaces(context, treeUri)
        }
        previewItem = previewItem?.let { current -> items.find { it.id == current.id } }
        loading = false
    }

    val handleDelete: (SavedWatchFaceItem) -> Unit = { item ->
        if (confirmDeleteId == item.id) {
            confirmDeleteId = null
            scope.launch {
                val deleted = withContext(Dispatchers.IO) { deleteWatchFace(context, item) }
                if (deleted) {
                    WatchFacePreviewCache.removePrefix(item.id)
                    if (previewItem?.id == item.id) previewItem = null
                    refreshTick++
                }
            }
        } else {
            confirmDeleteId = item.id
        }
    }

    previewItem?.let { current ->
        WatchFacePreviewDialog(
            item = current,
            confirmingDelete = confirmDeleteId == current.id,
            onShare = { shareWatchFace(context, current) },
            onDeleteClick = { handleDelete(current) },
            onDismiss = {
                confirmDeleteId = null
                previewItem = null
            },
        )
    }

    return WatchFaceLibraryState(
        loading = loading,
        items = items,
        confirmDeleteId = confirmDeleteId,
        previewItem = previewItem,
        onRefresh = { refreshTick++ },
        onShare = { item -> shareWatchFace(context, item) },
        onDeleteClick = handleDelete,
        onOpenPreview = { item ->
            confirmDeleteId = null
            previewItem = item
        },
        onDismissPreview = {
            confirmDeleteId = null
            previewItem = null
        },
    )
}

/**
 * Watch-face auto-save, designer-channel local install, and lazy-rendered saved .hwt library page.
 * Adapts to the active COUI or Miuix interface style via shared InterfaceComponents.
 */
internal fun LazyListScope.watchFacePage(
    state: WatchLinkUiState,
    library: WatchFaceLibraryState,
    onForceTrialEnable: (Boolean) -> Unit,
    onDumpEnable: (Boolean) -> Unit,
    onAutoInstallEnable: (Boolean) -> Unit,
    onFastInstallEnable: (Boolean) -> Unit,
    onNotifyEnable: (Boolean) -> Unit,
    onDumpDir: (String) -> Unit,
) {
    val canSave = state.canToggleWatchFace
    val dir = state.effectiveWatchFaceDumpDir
    val dumpOn = state.effectiveWatchFaceDumpEnabled
    val autoInstallOn = state.effectiveWatchFaceAutoInstallEnabled
    val fastInstallOn = state.effectiveWatchFaceFastInstallEnabled
    val remoteReady = state.scope?.remotePrefsSupported() == true

    item("watchface-status") {
        Card(Modifier.fillMaxWidth()) {
            val statusTitle = when {
                !remoteReady && !state.watchFaceSaving -> "远程配置暂不可用"
                dumpOn && autoInstallOn && fastInstallOn -> "极速自动保存与安装已就绪"
                dumpOn && autoInstallOn -> "自动保存与本地安装已就绪"
                dumpOn -> "仅自动保存模式已开启"
                else -> "表盘试用保存未开启"
            }
            val statusSummary = when {
                !remoteReady && !state.watchFaceSaving ->
                    "请在 LSPosed 中启用 WatchLink 并勾选华为运动健康"
                dumpOn && autoInstallOn && fastInstallOn ->
                    "捕获后跳过首遍试用传输，直接装入本地槽位 000000001"
                dumpOn && autoInstallOn ->
                    "试用时自动解密保存 .hwt，并通过开发者通道装入本地槽位 000000001"
                dumpOn ->
                    "试用时仅保存解密后的 .hwt 到本地目录，不覆盖手表当前表盘"
                else ->
                    "开启后可在试用表盘时自动转存 .hwt 并安装为永久本地表盘"
            }
            val (pillText, pillColors) = when {
                !remoteReady && !state.watchFaceSaving -> "待配置" to WatchLinkPalette.warningPillColors()
                dumpOn && autoInstallOn && fastInstallOn -> "极速直装" to WatchLinkPalette.experimentalPillColors()
                dumpOn && autoInstallOn -> "自动安装" to WatchLinkPalette.activePillColors()
                dumpOn -> "仅保存" to WatchLinkPalette.infoPillColors()
                else -> "未开启" to WatchLinkPalette.neutralPillColors()
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FeatureIconBadge(
                    icon = WatchLinkIcons.WatchFace,
                    tint = WatchLinkPalette.accentFor(WatchLinkPage.WATCH_FACE),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = statusTitle,
                            color = InterfaceColors.onSurface,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        StatusPill(
                            text = pillText,
                            background = pillColors.first,
                            contentColor = pillColors.second,
                        )
                    }
                    Text(
                        text = statusSummary,
                        color = InterfaceColors.onSurfaceVariantSummary,
                        fontSize = 12.5.sp,
                    )
                }
            }
            HorizontalDivider()
            BasicComponent(
                title = "当前保存目录",
                summary = if (dir.isBlank()) {
                    "默认目录（Android/data/com.huawei.health/files/WatchLink）"
                } else {
                    watchFaceFolderLabel(dir)
                },
            )
        }
    }

    item("watchface-main-title") { SectionTitle("自动保存与本地安装") }
    item("watchface-main-card") {
        Card(Modifier.fillMaxWidth()) {
            SwitchRow(
                title = "自动保存试用表盘",
                summary = "点击试用时自动解密并保存 .hwt 文件（修改后即时生效，无需重启运动健康）",
                checked = dumpOn,
                enabled = canSave,
                onCheckedChange = onDumpEnable,
            )
            ExpandableSection(visible = dumpOn) {
                Column(Modifier.fillMaxWidth()) {
                    HorizontalDivider()
                    SwitchRow(
                        title = "试用后自动本地安装",
                        summary = "通过「表盘市场 → 我的 → 添加表盘」开发者通道自动装入固定槽位 000000001（需表盘设计师账号；关闭则仅保存文件）",
                        checked = autoInstallOn,
                        enabled = canSave,
                        onCheckedChange = onAutoInstallEnable,
                    )
                    HorizontalDivider()
                    SwitchRow(
                        title = "保存与安装状态提示",
                        summary = "在保存完成、推送安装与安装成功/失败时显示轻量提示，无需抓取日志",
                        checked = state.effectiveWatchFaceNotifyEnabled,
                        enabled = canSave,
                        onCheckedChange = onNotifyEnable,
                    )
                    ExpandableSection(visible = autoInstallOn) {
                        Column(Modifier.fillMaxWidth()) {
                            HorizontalDivider()
                            TaggedSwitchRow(
                                title = "极速直装",
                                tag = "实验",
                                tagColors = WatchLinkPalette.experimentalPillColors(),
                                summary = "捕获表盘后跳过第一遍试用蓝牙传输，直接推送到本地槽位，速度更快、更省电；如遇异常请关闭恢复标准模式",
                                checked = fastInstallOn,
                                enabled = canSave,
                                onCheckedChange = onFastInstallEnable,
                            )
                        }
                    }
                }
            }
            HorizontalDivider()
            WatchFaceDumpDirRow(
                uri = dir,
                enabled = canSave,
                onSelect = onDumpDir,
            )
        }
    }

    item("watchface-library-title") { SectionTitle("已保存表盘库") }
    item("watchface-library-header") {
        Card(Modifier.fillMaxWidth()) {
            val headerSummary = when {
                dir.isBlank() -> "请先在上方选择内部存储保存目录，即可在此直接浏览、预览、分享或管理已保存的 .hwt 表盘"
                library.loading -> "正在扫描已保存的表盘文件..."
                library.items.isEmpty() -> "当前目录暂无 .hwt 表盘文件，在运动健康试用表盘后会自动出现在此处"
                else -> "共 ${library.items.size} 个表盘 · 合计 ${formatSize(library.totalSizeBytes)}（轻触缩略图可查看大图）"
            }
            BasicComponent(
                title = "本地 .hwt 列表",
                summary = headerSummary,
                endActions = {
                    if (dir.isNotBlank()) {
                        TextButton(
                            text = "刷新",
                            onClick = library.onRefresh,
                            enabled = !library.loading,
                        )
                    }
                },
            )
        }
    }

    items(
        items = library.items,
        key = { it.id },
    ) { item ->
        Card(Modifier.fillMaxWidth()) {
            SavedWatchFaceRow(
                item = item,
                confirmingDelete = library.confirmDeleteId == item.id,
                onPreviewClick = { library.onOpenPreview(item) },
                onShare = { library.onShare(item) },
                onDeleteClick = { library.onDeleteClick(item) },
            )
        }
    }

    item("watchface-advanced-title") { SectionTitle("高级与兼容选项") }
    item("watchface-advanced-card") {
        WatchFaceAdvancedCard(
            forceTrialEnabled = state.effectiveWatchFaceForceTrialEnabled,
            canSave = canSave,
            onForceTrialEnable = onForceTrialEnable,
        )
    }

    item("watchface-guide-card") {
        WatchFaceGuideCard()
    }
}

@Composable
private fun TaggedSwitchRow(
    title: String,
    tag: String,
    tagColors: Pair<androidx.compose.ui.graphics.Color, androidx.compose.ui.graphics.Color>,
    summary: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    color = if (enabled) InterfaceColors.onSurface else InterfaceColors.onSurface.copy(alpha = 0.45f),
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                StatusPill(
                    text = tag,
                    background = tagColors.first,
                    contentColor = tagColors.second,
                )
            }
            Text(
                text = summary,
                color = if (enabled) InterfaceColors.onSurfaceVariantSummary
                else InterfaceColors.onSurfaceVariantSummary.copy(alpha = 0.45f),
                fontSize = 12.5.sp,
            )
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun WatchFaceDumpDirRow(
    uri: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { selected ->
        if (selected != null) onSelect(selected.toString())
    }
    Column(Modifier.fillMaxWidth()) {
        BasicComponent(
            title = "保存位置",
            summary = if (uri.isBlank()) "未指定（使用运动健康默认外部目录）" else watchFaceFolderLabel(uri),
            enabled = enabled,
            onClick = if (enabled) { { launcher.launch(null) } } else null,
            endActions = {
                TextButton(
                    text = "选择",
                    onClick = { launcher.launch(null) },
                    enabled = enabled,
                )
            },
        )
        if (uri.isNotBlank()) {
            HorizontalDivider()
            BasicComponent(
                title = "恢复默认目录",
                summary = "清除自定义目录，改回 Android/data/com.huawei.health/files/WatchLink",
                enabled = enabled,
                onClick = if (enabled) { { onSelect("") } } else null,
                endActions = {
                    TextButton(
                        text = "恢复",
                        onClick = { onSelect("") },
                        enabled = enabled,
                    )
                },
            )
        }
    }
}

@Composable
private fun SavedWatchFaceRow(
    item: SavedWatchFaceItem,
    confirmingDelete: Boolean,
    onPreviewClick: () -> Unit,
    onShare: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onPreviewClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (item.preview != null) {
                Image(
                    bitmap = item.preview.asImageBitmap(),
                    contentDescription = item.displayTitle,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp)),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(InterfaceColors.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "HWT",
                        color = InterfaceColors.onSurfaceVariantSummary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = item.displayTitle,
                    color = InterfaceColors.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
                val meta = buildString {
                    if (item.version.isNotBlank()) {
                        append("v")
                        append(item.version)
                        append(" · ")
                    }
                    append(formatSize(item.sizeBytes))
                }
                Text(
                    text = meta,
                    color = InterfaceColors.onSurfaceVariantSummary,
                    fontSize = 12.sp,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (item.documentUri != null) {
                ActionChip(
                    label = "分享",
                    accentColor = InterfaceColors.primary,
                    onClick = onShare,
                )
            }
            ActionChip(
                label = if (confirmingDelete) "确认删除" else "删除",
                accentColor = if (confirmingDelete) InterfaceColors.error else InterfaceColors.onSurfaceVariantSummary,
                onClick = onDeleteClick,
            )
        }
    }
}

@Composable
private fun WatchFacePreviewDialog(
    item: SavedWatchFaceItem,
    confirmingDelete: Boolean,
    onShare: () -> Unit,
    onDeleteClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var hdBitmap by remember(item.id) { mutableStateOf<Bitmap?>(item.preview) }

    LaunchedEffect(item.id) {
        val loaded = withContext(Dispatchers.IO) { loadHighResPreview(context, item) }
        if (loaded != null) hdBitmap = loaded
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val bmp = hdBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = item.displayTitle,
                        modifier = Modifier
                            .size(180.dp)
                            .clip(RoundedCornerShape(16.dp)),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(140.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(InterfaceColors.surfaceContainerHighest),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "暂无预览图",
                            color = InterfaceColors.onSurfaceVariantSummary,
                            fontSize = 13.sp,
                        )
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = item.displayTitle,
                        color = InterfaceColors.onSurface,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val meta = buildString {
                        if (item.version.isNotBlank()) {
                            append("v")
                            append(item.version)
                            append(" · ")
                        }
                        append(formatSize(item.sizeBytes))
                    }
                    Text(
                        text = meta,
                        color = InterfaceColors.onSurfaceVariantSummary,
                        fontSize = 12.5.sp,
                    )
                    if (item.fileName != item.displayTitle) {
                        Text(
                            text = item.fileName,
                            color = InterfaceColors.onSurfaceVariantSummary.copy(alpha = 0.8f),
                            fontSize = 11.5.sp,
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.documentUri != null) {
                        ActionChip(
                            label = "分享",
                            accentColor = InterfaceColors.primary,
                            onClick = onShare,
                        )
                    }
                    ActionChip(
                        label = if (confirmingDelete) "确认删除" else "删除",
                        accentColor = if (confirmingDelete) InterfaceColors.error else InterfaceColors.onSurfaceVariantSummary,
                        onClick = onDeleteClick,
                    )
                    ActionChip(
                        label = "关闭",
                        accentColor = InterfaceColors.onSurface,
                        onClick = onDismiss,
                    )
                }
            }
        }
    }
}

@Composable
private fun WatchFaceAdvancedCard(
    forceTrialEnabled: Boolean,
    canSave: Boolean,
    onForceTrialEnable: (Boolean) -> Unit,
) {
    var expanded by remember { mutableStateOf(forceTrialEnabled) }
    Card(Modifier.fillMaxWidth()) {
        BasicComponent(
            title = "强制启用试用（不推荐与自动安装同开）",
            summary = if (forceTrialEnabled) "当前已开启，可能导致部分表盘报 100014" else "默认关闭，点击展开兼容开关",
            onClick = { expanded = !expanded },
            endActions = {
                TextButton(
                    text = if (expanded) "收起" else "展开",
                    onClick = { expanded = !expanded },
                )
            },
        )
        ExpandableSection(visible = expanded) {
            Column(Modifier.fillMaxWidth()) {
                HorizontalDivider()
                TaggedSwitchRow(
                    title = "强制启用试用",
                    tag = "兼容",
                    tagColors = WatchLinkPalette.warningPillColors(),
                    summary = "强制表盘市场显示试用按钮并改写试用安装为普通安装。仅用于无试用按钮的特殊场景；与自动本地安装同时开启容易触发 100014 错误，日常建议关闭。",
                    checked = forceTrialEnabled,
                    enabled = canSave,
                    onCheckedChange = onForceTrialEnable,
                )
            }
        }
    }
}

@Composable
private fun WatchFaceGuideCard() {
    var expanded by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        BasicComponent(
            title = "使用说明与注意事项",
            summary = "查看试用转存流程、设计师账号要求及槽位说明",
            onClick = { expanded = !expanded },
            endActions = {
                TextButton(
                    text = if (expanded) "收起" else "展开",
                    onClick = { expanded = !expanded },
                )
            },
        )
        ExpandableSection(visible = expanded) {
            Column(Modifier.fillMaxWidth()) {
                HorizontalDivider()
                BasicComponent(
                    title = "完整流程",
                    summary = "1. 在运动健康表盘市场打开支持试用的表盘并点击「试用」；\n" +
                        "2. 模块自动解密并以中文表盘名保存 .hwt 到指定目录；\n" +
                        "3. 试用成功后自动调用开发者本地安装入口装入固定槽位 000000001（每次替换上一个本地表盘）；\n" +
                        "4. 需华为账号具备表盘设计师资格；普通账号仍可正常保存 .hwt，但无法自动本地安装。",
                )
            }
        }
    }
}

private fun loadSavedWatchFaces(context: Context, treeUriString: String): List<SavedWatchFaceItem> {
    if (treeUriString.isBlank()) return emptyList()
    val fromSaf = loadFromSafTree(context, treeUriString)
    if (fromSaf.isNotEmpty()) return fromSaf

    val dir = WatchFaceFileCatalog.resolveTreeDirectory(treeUriString) ?: return emptyList()
    if (!dir.isDirectory || !dir.canRead()) return emptyList()
    return WatchFaceFileCatalog.listSavedWatchFaces(dir).map { entry ->
        val id = entry.file().absolutePath
        val cacheKey = WatchFacePreviewCache.keyOf(id, entry.sizeBytes(), entry.lastModifiedMillis())
        val cached = WatchFacePreviewCache.get(cacheKey)
        val preview = if (cached != null) {
            cached.thumbnail
        } else {
            val decoded = WatchFaceFileCatalog.readPreviewBytes(entry.file())?.let { decodeSampledBitmap(it, 192) }
            val meta = WatchFaceFileCatalog.HwtMetadata(entry.displayTitle(), entry.version(), "")
            WatchFacePreviewCache.put(cacheKey, WatchFacePreviewCache.Entry(meta, decoded))
            decoded
        }
        SavedWatchFaceItem(
            id = id,
            fileName = entry.fileName(),
            displayTitle = entry.displayTitle(),
            version = entry.version(),
            sizeBytes = entry.sizeBytes(),
            lastModified = entry.lastModifiedMillis(),
            documentUri = null,
            localFile = entry.file(),
            preview = preview,
        )
    }
}

private fun loadFromSafTree(context: Context, treeUriString: String): List<SavedWatchFaceItem> {
    val result = mutableListOf<SavedWatchFaceItem>()
    return runCatching {
        val treeUri = Uri.parse(treeUriString)
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                val fileName = if (nameIdx >= 0) cursor.getString(nameIdx) else continue
                if (fileName == null || !fileName.lowercase(Locale.ROOT).endsWith(".hwt")) continue
                val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                val modified = if (modIdx >= 0) cursor.getLong(modIdx) else 0L
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                val cacheKey = WatchFacePreviewCache.keyOf(docId, size, modified)
                val cached = WatchFacePreviewCache.get(cacheKey)
                val (meta, preview) = if (cached != null) {
                    cached.metadata to cached.thumbnail
                } else {
                    val parsed = readMetadataAndPreview(context, docUri, 192)
                    WatchFacePreviewCache.put(cacheKey, WatchFacePreviewCache.Entry(parsed.first, parsed.second))
                    parsed
                }
                val displayTitle = meta.title().ifBlank { fileName.removeSuffix(".hwt") }
                result += SavedWatchFaceItem(
                    id = docId,
                    fileName = fileName,
                    displayTitle = displayTitle,
                    version = meta.version(),
                    sizeBytes = size,
                    lastModified = modified,
                    documentUri = docUri,
                    localFile = null,
                    preview = preview,
                )
            }
        }
        result.sortedByDescending { it.lastModified }
    }.getOrDefault(emptyList())
}

private fun loadHighResPreview(context: Context, item: SavedWatchFaceItem): Bitmap? {
    item.documentUri?.let { uri ->
        return readMetadataAndPreview(context, uri, 512).second
    }
    item.localFile?.let { file ->
        return WatchFaceFileCatalog.readPreviewBytes(file)?.let { decodeSampledBitmap(it, 512) }
    }
    return null
}

private fun readMetadataAndPreview(
    context: Context,
    docUri: Uri,
    maxDimPx: Int,
): Pair<WatchFaceFileCatalog.HwtMetadata, Bitmap?> {
    var meta = WatchFaceFileCatalog.HwtMetadata.EMPTY
    var bestPreviewScore = -1
    var bestPreviewBytes: ByteArray? = null
    runCatching {
        context.contentResolver.openInputStream(docUri)?.use { raw ->
            ZipInputStream(raw).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val lower = entry.name.lowercase(Locale.ROOT)
                        if (lower == "description.xml" || lower.endsWith("/description.xml")) {
                            readStreamBounded(zip, 128 * 1024)?.let { bytes ->
                                meta = WatchFaceFileCatalog.parseDescriptionXml(bytes.toString(Charsets.UTF_8))
                            }
                        } else {
                            val score = previewEntryScore(lower)
                            if (score > bestPreviewScore) {
                                readStreamBounded(zip, 2 * 1024 * 1024)?.let { bytes ->
                                    bestPreviewScore = score
                                    bestPreviewBytes = bytes
                                }
                            }
                        }
                    }
                    entry = zip.nextEntry
                }
            }
        }
    }
    return meta to bestPreviewBytes?.let { decodeSampledBitmap(it, maxDimPx) }
}

private fun previewEntryScore(lower: String): Int {
    val isImg = lower.endsWith(".png") || lower.endsWith(".jpg") ||
        lower.endsWith(".jpeg") || lower.endsWith(".webp")
    if (!isImg) return -1
    return when {
        lower.contains("preview/preview_0") || lower.endsWith("preview_0.png") -> 100
        lower.contains("preview/icon_small") || lower.endsWith("icon_small.png") -> 90
        lower.contains("preview/") -> 80
        lower.contains("preview") -> 60
        else -> -1
    }
}

private fun readStreamBounded(stream: ZipInputStream, maxBytes: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(4096)
    var total = 0
    while (true) {
        val read = stream.read(buf)
        if (read == -1) break
        total += read
        if (total > maxBytes) return null
        out.write(buf, 0, read)
    }
    return out.toByteArray()
}

private fun decodeSampledBitmap(bytes: ByteArray, maxDimPx: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (bounds.outWidth / sample > maxDimPx || bounds.outHeight / sample > maxDimPx) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
}.getOrNull()

private fun shareWatchFace(context: Context, item: SavedWatchFaceItem) {
    val uri = item.documentUri ?: return
    runCatching {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, item.displayTitle)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "分享表盘：${item.displayTitle}").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}

private fun deleteWatchFace(context: Context, item: SavedWatchFaceItem): Boolean = runCatching {
    when {
        item.documentUri != null -> DocumentsContract.deleteDocument(context.contentResolver, item.documentUri)
        item.localFile != null -> item.localFile.delete()
        else -> false
    }
}.getOrDefault(false)

private fun formatSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.ROOT, "%.0f KB", kb)
    return String.format(Locale.ROOT, "%.2f MB", kb / 1024.0)
}

private fun watchFaceFolderLabel(uriString: String): String {
    if (uriString.isBlank()) return "未选择"
    return runCatching {
        val uri = Uri.parse(uriString)
        val docId = DocumentsContract.getTreeDocumentId(uri)
        val colon = docId.indexOf(':')
        if (colon <= 0) return@runCatching docId
        val volume = docId.substring(0, colon)
        val path = docId.substring(colon + 1)
        val root = if (volume.equals("primary", ignoreCase = true)) "内部存储" else volume
        if (path.isBlank()) root else "$root/$path"
    }.getOrDefault(uriString)
}
