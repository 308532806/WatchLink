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
                title = "表盘试用与本地安装",
                summary = "点击试用时自动转存解密后的 .hwt 表盘文件，试用成功后通过华为运动健康「表盘市场 → 我的 → 添加表盘」的开发者本地安装通道自动装为永久本地表盘。需华为账号具备表盘设计师（开发者）资格。修改后即时生效，无需重启运动健康。",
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
                summary = "强制表盘市场显示试用按钮并跳过试用限制，直接触发试用表盘流程。开启后会把试用安装改写为普通安装，部分表盘可能返回 100014 错误；使用自动本地安装时建议保持关闭。",
                checked = state.effectiveWatchFaceForceTrialEnabled,
                enabled = canSave,
                onCheckedChange = onForceTrialEnable,
            )
        }
    }
    item("watchface-dump-title") { SectionTitle("表盘保存与本地安装") }
    item("watchface-dump-card") {
        Card(Modifier.fillMaxWidth()) {
            SwitchRow(
                title = "自动保存并本地安装试用表盘",
                summary = "点击试用后自动保存解密后的 .hwt；试用成功后自动调用开发者本地安装入口，将其安装为永久本地表盘。",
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
                    summary = "未选择时默认保存到 运动健康 应用外部目录 Android/data/com.huawei.health/files/WatchLink；也可点击“选择文件夹”指定内部存储中的普通文件夹（例如 Download/WatchLink）。",
                )
            }
        }
    }
    item("watchface-tip") {
        Card(Modifier.fillMaxWidth()) {
            BasicComponent(
                title = "使用说明",
                summary = "1. 在运动健康表盘市场打开支持试用的表盘并点击试用；\n2. 模块自动保存解密后的 .hwt 到保存位置；\n3. 试用安装成功后自动通过「表盘市场 → 我的 → 添加表盘」的开发者通道安装为永久本地表盘（固定槽位 000000001，每次会替换上一个本地表盘）；\n4. 需当前华为账号具备表盘设计师（开发者）资格；普通账号仍会保存 .hwt，但无法自动本地安装；\n5. “强制启用试用”仅用于无试用按钮的场景，与自动本地安装同时开启可能导致部分表盘报 100014，建议保持关闭。",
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
