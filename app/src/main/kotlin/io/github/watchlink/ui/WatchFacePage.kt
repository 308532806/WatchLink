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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.watchlink.xposed.WatchFaceFileCatalog
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SavedWatchFaceItem(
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

/**
 * Watch-face auto-save, designer-channel local install, and saved .hwt library page.
 * Adapts to the active COUI or Miuix interface style via shared InterfaceComponents.
 */
internal fun LazyListScope.watchFacePage(
    state: WatchLinkUiState,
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
    val remoteReady = state.scope?.remotePrefsSupported() == true

    item("watchface-status") {
        Card(Modifier.fillMaxWidth()) {
            val statusTitle = when {
                !remoteReady && !state.watchFaceSaving -> "远程配置暂不可用"
                dumpOn && autoInstallOn -> "自动保存与本地安装已就绪"
                dumpOn -> "仅自动保存模式已开启"
                else -> "表盘试用保存未开启"
            }
            val statusSummary = when {
                !remoteReady && !state.watchFaceSaving ->
                    "请在 LSPosed 中启用 WatchLink 并勾选华为运动健康"
                dumpOn && autoInstallOn ->
                    "试用时自动解密保存 .hwt，并通过开发者通道装入本地槽位 000000001"
                dumpOn ->
                    "试用时仅保存解密后的 .hwt 到本地目录，不覆盖手表当前表盘"
                else ->
                    "开启后可在试用表盘时自动转存 .hwt 并安装为永久本地表盘"
            }
            BasicComponent(
                title = statusTitle,
                summary = statusSummary,
            )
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
                            SwitchRow(
                                title = "极速直装（实验）",
                                summary = "捕获表盘后跳过第一遍试用蓝牙传输，直接推送到本地槽位，速度更快、更省电；如遇异常请关闭恢复标准模式",
                                checked = state.effectiveWatchFaceFastInstallEnabled,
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
    item("watchface-library-card") {
        WatchFaceLibraryCard(treeUri = dir)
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
private fun WatchFaceLibraryCard(treeUri: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refreshTick by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var items by remember { mutableStateOf<List<SavedWatchFaceItem>>(emptyList()) }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(treeUri, refreshTick) {
        loading = true
        confirmDeleteId = null
        items = withContext(Dispatchers.IO) {
            loadSavedWatchFaces(context, treeUri)
        }
        loading = false
    }

    Card(Modifier.fillMaxWidth()) {
        val headerSummary = when {
            treeUri.isBlank() -> "请先在上方选择内部存储保存目录，即可在此直接浏览、分享或管理已保存的 .hwt 表盘"
            loading -> "正在扫描已保存的表盘文件..."
            items.isEmpty() -> "当前目录暂无 .hwt 表盘文件，在运动健康试用表盘后会自动出现在此处"
            else -> "共找到 ${items.size} 个本地表盘文件（按保存时间倒序）"
        }
        BasicComponent(
            title = "本地 .hwt 列表",
            summary = headerSummary,
            endActions = {
                if (treeUri.isNotBlank()) {
                    TextButton(
                        text = "刷新",
                        onClick = { refreshTick++ },
                        enabled = !loading,
                    )
                }
            },
        )
        items.forEach { item ->
            HorizontalDivider()
            SavedWatchFaceRow(
                item = item,
                confirmingDelete = confirmDeleteId == item.id,
                onShare = { shareWatchFace(context, item) },
                onDeleteClick = {
                    if (confirmDeleteId == item.id) {
                        confirmDeleteId = null
                        scope.launch {
                            val deleted = withContext(Dispatchers.IO) { deleteWatchFace(context, item) }
                            if (deleted) refreshTick++
                        }
                    } else {
                        confirmDeleteId = item.id
                    }
                },
            )
        }
    }
}

@Composable
private fun SavedWatchFaceRow(
    item: SavedWatchFaceItem,
    confirmingDelete: Boolean,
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
            modifier = Modifier.fillMaxWidth(),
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
                SavedWatchFaceActionChip(
                    label = "分享",
                    accentColor = InterfaceColors.primary,
                    onClick = onShare,
                )
            }
            SavedWatchFaceActionChip(
                label = if (confirmingDelete) "确认删除" else "删除",
                accentColor = if (confirmingDelete) InterfaceColors.error else InterfaceColors.onSurfaceVariantSummary,
                onClick = onDeleteClick,
            )
        }
    }
}

@Composable
private fun SavedWatchFaceActionChip(
    label: String,
    accentColor: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(InterfaceColors.surfaceContainerHighest)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = accentColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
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
                SwitchRow(
                    title = "强制启用试用",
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
        val preview = WatchFaceFileCatalog.readPreviewBytes(entry.file())?.let { decodeThumbnail(it) }
        SavedWatchFaceItem(
            id = entry.file().absolutePath,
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
                val (meta, preview) = readMetadataAndPreview(context, docUri)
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

private fun readMetadataAndPreview(
    context: Context,
    docUri: Uri,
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
    return meta to bestPreviewBytes?.let { decodeThumbnail(it) }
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

private fun decodeThumbnail(bytes: ByteArray): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 192 || bounds.outHeight / sample > 192) {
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
