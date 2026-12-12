package io.github.watchlink.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.watchlink.appearance.WatchImageProcessor
import io.github.watchlink.appearance.WatchImageProcessor.Mode
import io.github.watchlink.setup.ModuleScope
import kotlinx.coroutines.*
import kotlin.coroutines.resume

/** User-initiated work only; image edits never start a service or persist the selected source URI. */
@Composable
internal fun WatchImageSettings(remoteReady: Boolean, savedHash: String?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var uri by remember { mutableStateOf<Uri?>(null) }
    var source by remember { mutableStateOf<Bitmap?>(null) }
    var prepared by remember { mutableStateOf<Bitmap?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var stored by remember { mutableStateOf<Bitmap?>(null) }
    var mode by remember { mutableStateOf(Mode.ORIGINAL) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var dx by remember { mutableFloatStateOf(0f) }
    var dy by remember { mutableFloatStateOf(0f) }
    var loading by remember { mutableStateOf(false) }
    var rendering by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val busy = loading || rendering || preparing || saving
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { value -> if (value != null) uri = value }

    LaunchedEffect(savedHash, remoteReady) {
        if (remoteReady) {
            val bytes = suspendCancellableCoroutine<ByteArray?> { continuation ->
                ModuleScope.readWatchImage { if (continuation.isActive) continuation.resume(it) }
            }
            stored = withContext(Dispatchers.Default) { bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
        }
    }
    LaunchedEffect(uri) {
        val selected = uri ?: return@LaunchedEffect
        loading = true
        try {
            source = withContext(Dispatchers.IO) { WatchImageProcessor.decode(context, selected) }
            message = null
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = "图片无法读取，请选择不超过 20 MB 的普通图片" }
        finally { loading = false }
    }
    LaunchedEffect(source, mode) {
        prepared = null; preview = null; zoom = 1f; dx = 0f; dy = 0f
        val bitmap = source ?: return@LaunchedEffect
        preparing = true
        try { prepared = withContext(Dispatchers.Default) { WatchImageProcessor.prepare(bitmap, mode) }; message = null }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = "未找到可保留的前景，请切换为整表原图或选择背景更清晰的图片" }
        finally { preparing = false }
    }
    LaunchedEffect(prepared, mode, zoom, dx, dy) {
        val bitmap = prepared ?: return@LaunchedEffect
        rendering = true
        try {
            delay(60)
            preview = withContext(Dispatchers.Default) { WatchImageProcessor.render(bitmap, mode, zoom, dx, dy) }
        } finally { rendering = false }
    }
    Card(Modifier.fillMaxWidth()) {
        Text(
            text = "替换设备空间与 OPPO 健康中的手表展示图，只影响手机端显示",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            color = InterfaceColors.onSurfaceVariantSummary,
            fontSize = 14.sp,
        )
        val shown = if (source == null) stored else preview
        shown?.let { bitmap ->
            Image(bitmap.asImageBitmap(), "手表卡片图片预览",
                Modifier.fillMaxWidth().height(240.dp).background(InterfaceColors.surfaceContainerHighest)
                    .pointerInput(source, saving) {
                        if (source != null && !saving) detectDragGestures { change, drag ->
                            change.consume()
                            dx = (dx + drag.x / size.width * 2f).coerceIn(-1f, 1f)
                            dy = (dy + drag.y / size.height * 2f).coerceIn(-1f, 1f)
                        }
                    })
        }
        BasicComponent("选择图片", if (remoteReady) "从相册选择手表照片或表盘截图" else "请先启用模块并连接 LSPosed",
            enabled = remoteReady && !busy, onClick = { picker.launch("image/*") })
        if (source != null) {
            Column(Modifier.selectableGroup()) {
                listOf(Mode.ORIGINAL to "整表原图", Mode.CUTOUT to "整表抠图", Mode.ROUND_DIAL to "圆形表盘叠壳").forEach { (choice, label) ->
                    BasicComponent(label,
                        summary = when (choice) {
                            Mode.ORIGINAL -> "保留原有背景与透明度"
                            Mode.CUTOUT -> "移除与图片边缘相连的近似背景色"
                            Mode.ROUND_DIAL -> "居中裁成圆形，叠加简约表壳"
                        },
                        modifier = Modifier.selectable(mode == choice, enabled = !saving && !loading, role = Role.RadioButton, onClick = { mode = choice }),
                        endActions = { RadioIndicator(mode == choice) })
                }
            }
            BasicComponent("调整预览", "拖动图片调整位置，缩放至合适大小后应用")
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton("缩小", { zoom = (zoom - .1f).coerceAtLeast(.5f) }, enabled = !saving && prepared != null)
                TextButton("居中", { zoom = 1f; dx = 0f; dy = 0f }, enabled = !saving && prepared != null)
                TextButton("放大", { zoom = (zoom + .1f).coerceAtMost(2.5f) }, enabled = !saving && prepared != null)
            }
            BasicComponent("应用此图片", enabled = remoteReady && !busy && preview != null, onClick = {
                val bitmap = preview ?: return@BasicComponent
                saving = true
                scope.launch {
                    try {
                        val bytes = withContext(Dispatchers.Default) { WatchImageProcessor.encode(bitmap) }
                        val ok = suspendCancellableCoroutine<Boolean> { continuation ->
                            ModuleScope.writeWatchImage(bytes) { if (continuation.isActive) continuation.resume(it) }
                        }
                        if (ok) { stored = bitmap; source = null; uri = null }
                        message = if (ok) "已应用，下次刷新卡片时生效" else "图片未保存，请检查 LSPosed 连接后重试"
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { message = "图片处理失败，请更换图片后重试" }
                    finally { saving = false }
                }
            })
            BasicComponent("取消编辑", enabled = !saving, onClick = { source = null; uri = null; message = null })
        }
        if (!savedHash.isNullOrEmpty() || stored != null) BasicComponent("恢复官方图片", enabled = remoteReady && !busy, onClick = {
            saving = true
            scope.launch {
                try {
                    val ok = suspendCancellableCoroutine<Boolean> { continuation ->
                        ModuleScope.writeWatchImage(null) { if (continuation.isActive) continuation.resume(it) }
                    }
                    if (ok) { stored = null; source = null; uri = null }
                    message = if (ok) "已恢复官方图片，下次刷新卡片时生效" else "设置未保存，请检查 LSPosed 连接"
                } finally { saving = false }
            }
        })
        if (busy) BasicComponent(if (saving) "正在保存图片…" else "正在生成预览…")
        message?.let { BasicComponent(it) }
    }
}
