package io.github.watchlink.ui

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Watch-face force-trial and HWT dump settings, using the same Miuix/COUI components as the
 * rest of WatchLink so the custom feature tracks the host module's visual language.
 */
internal fun LazyListScope.watchFacePage(
    state: WatchLinkUiState,
    onForceTrialEnable: (Boolean) -> Unit,
    onDumpEnable: (Boolean) -> Unit,
    onDumpDir: (String) -> Unit,
) {
    val canSave = state.canToggleWatchFace
    val dir = state.effectiveWatchFaceDumpDir
    item("watchface-overview") {
        Card(Modifier.fillMaxWidth()) {
            BasicComponent(
                title = "表盘试用与保存",
                summary = "在运动健康表盘市场强制显示试用入口，并将解密后的试用或安装表盘保存到自定义文件夹。修改后即时生效，无需重启运动健康。",
            )
            if (state.scope?.remotePrefsSupported() != true && !state.watchFaceSaving) {
                HorizontalDivider()
                BasicComponent(
                    title = "远程配置暂不可用",
                    summary = "请确认 LSPosed 已启用 WatchLink 并勾选华为运动健康",
                )
            }
        }
    }
    item("watchface-force-title") { SectionTitle("强制试用") }
    item("watchface-force-card") {
        Card(Modifier.fillMaxWidth()) {
            SwitchRow(
                title = "强制启用试用",
                summary = "强制表盘市场显示试用按钮并跳过试用限制，直接触发试用表盘流程。",
                checked = state.effectiveWatchFaceForceTrialEnabled,
                enabled = canSave,
                onCheckedChange = onForceTrialEnable,
            )
        }
    }
    item("watchface-dump-title") { SectionTitle("表盘保存") }
    item("watchface-dump-card") {
        Card(Modifier.fillMaxWidth()) {
            SwitchRow(
                title = "自动保存试用与安装表盘",
                summary = "下载完成或安装结束后，解密表盘文件并写入上方选择的文件夹。",
                checked = state.effectiveWatchFaceDumpEnabled,
                enabled = canSave,
                onCheckedChange = onDumpEnable,
            )
            HorizontalDivider()
            WatchFaceDumpDirRow(
                uri = dir,
                enabled = canSave,
                onSelect = onDumpDir,
            )
            if (state.effectiveWatchFaceDumpEnabled && dir.isBlank()) {
                HorizontalDivider()
                BasicComponent(
                    title = "尚未选择保存文件夹",
                    summary = "开启自动保存后请先点击“选择文件夹”，选择内部存储中的普通文件夹（例如 Download/WatchLink）。",
                )
            }
        }
    }
    item("watchface-tip") {
        Card(Modifier.fillMaxWidth()) {
            BasicComponent(
                title = "使用说明",
                summary = "1. 在运动健康表盘市场打开支持或标记为试用的表盘，点击试用；\n2. 强制试用开启时会自动完成试用流程；\n3. 自动保存开启后，表盘会以 .hwt 格式保存到所选文件夹；\n4. 请选择“内部存储”中的普通文件夹，避免选择系统受限目录。",
            )
        }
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
    BasicComponent(
        title = "保存位置",
        summary = watchFaceFolderLabel(uri),
        enabled = enabled,
        onClick = if (enabled) { { launcher.launch(null) } } else null,
        endActions = {
            TextButton(
                text = "选择文件夹",
                onClick = { launcher.launch(null) },
                enabled = enabled,
            )
        },
    )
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
