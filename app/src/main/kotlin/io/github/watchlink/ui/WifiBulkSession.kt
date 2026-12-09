package io.github.watchlink.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.watchlink.wifi.RootWifiConfigReader
import io.github.watchlink.wifi.WifiNetworkRecord
import io.github.watchlink.wifi.WifiSyncWire
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One instance per visible Wi-Fi page. Credentials and pending work belong to that page. */
internal class WifiBulkSession(
    private val scope: CoroutineScope,
    private val readNetworks: suspend () -> RootWifiConfigReader.Result,
    private val syncOneWifi: suspend (WifiNetworkRecord, Boolean) -> WifiSyncWire.SyncResult,
    private val queryHosts: suspend () -> Unit,
) {
    var state by mutableStateOf(WifiBulkUiState())
        private set
    private var loadJob: Job? = null
    private var bulkSyncJob: Job? = null
    private var closed = false

    fun loadSavedWifiViaRoot() {
        if (closed || state.loading || state.syncing) return
        state = state.copy(loading = true, loadError = null, summaryMessage = null)
        loadJob = scope.launch {
            val result = readNetworks()
            ensureActive()
            val items = result.networks().map { record ->
                WifiBulkItem(key = record.selectionKey(), record = record, selected = false)
            }
            val error = when (result.status()) {
                RootWifiConfigReader.Status.OK -> null
                RootWifiConfigReader.Status.EMPTY -> "未在系统配置中找到已保存的 Wi-Fi 网络。"
                RootWifiConfigReader.Status.ROOT_DENIED -> "Root 授权被拒绝或不可用。请临时授予 WatchLink Root 权限后再试（同步完成后可随时收回）。"
                RootWifiConfigReader.Status.FILE_UNAVAILABLE -> "未读取到系统 Wi-Fi 配置文件（/data/misc/apexdata/com.android.wifi/WifiConfigStore.xml）。"
                RootWifiConfigReader.Status.PARSE_ERROR -> "系统 Wi-Fi 配置文件解析失败。"
                RootWifiConfigReader.Status.TIMEOUT -> "读取系统 Wi-Fi 配置超时，请重试。"
            }
            state = state.copy(
                loading = false,
                loadError = error,
                items = items,
                completedCount = 0,
                totalCount = 0,
                successCount = 0,
                summaryMessage = null,
            )
        }
    }

    fun toggleWifiSelection(key: String) {
        if (state.syncing) return
        val updated = state.items.map { item ->
            if (item.key == key && item.record.isSupportedByWatch()) item.copy(selected = !item.selected)
            else item
        }
        state = state.copy(items = updated, summaryMessage = null)
    }

    fun selectWifiPreset(mode: String) {
        if (state.syncing) return
        val updated = state.items.map { item ->
            val supported = item.record.isSupportedByWatch()
            val selected = when (mode) {
                "ALL" -> supported
                "ENCRYPTED" -> supported && !item.record.isOpen()
                else -> false
            }
            item.copy(selected = selected)
        }
        state = state.copy(items = updated, summaryMessage = null)
    }

    fun toggleWifiForceResend(force: Boolean) {
        if (state.syncing) return
        state = state.copy(forceResend = force)
    }

    fun startBulkWifiSync() {
        val current = state
        if (closed || current.loading || current.syncing) return
        val targets = current.items.filter { it.selected && it.record.isSupportedByWatch() }
        if (targets.isEmpty()) return
        val force = current.forceResend
        val resetItems = current.items.map { item ->
            if (item.selected && item.record.isSupportedByWatch()) item.copy(status = "PENDING")
            else item
        }
        state = state.copy(
            items = resetItems,
            syncing = true,
            completedCount = 0,
            totalCount = targets.size,
            successCount = 0,
            summaryMessage = null,
        )
        bulkSyncJob = scope.launch {
            var completed = 0
            var succeeded = 0
            var abortedReason: String? = null
            try {
                for ((index, target) in targets.withIndex()) {
                    updateBulkItemStatus(target.key, "SENDING")
                    val res = syncOneWifi(target.record, force)
                    ensureActive()
                    updateBulkItemStatus(target.key, res.status())
                    completed++
                    if (res.succeeded()) succeeded++
                    state = state.copy(
                        completedCount = completed,
                        successCount = succeeded,
                    )
                    if (!res.reachable() || res.status() in setOf("WATCH_DISCONNECTED", "UNSUPPORTED_WATCH", "DIRECT_UNAVAILABLE", "ACK_PENDING", "ACK_TIMEOUT")) {
                        abortedReason = when (res.status()) {
                            "WATCH_DISCONNECTED" -> "手表已断开连接，批量同步已暂停。"
                            "UNSUPPORTED_WATCH" -> "当前手表未声明 Wi-Fi 同步能力，已停止。"
                            "DIRECT_UNAVAILABLE" -> "运动健康直发通道未就绪，请更新或重启运动健康。"
                            "ACK_TIMEOUT", "ACK_PENDING" -> "上一项尚无回执，批量同步已暂停。收到回执或手表重新连接后可重试。"
                            else -> "运动健康 :PhoneService 未应答，批量同步已暂停。"
                        }
                        break
                    }
                    if (index + 1 < targets.size) {
                        delay(250L)
                    }
                }
            } finally {
                if (isActive && !closed) {
                    val summary = abortedReason ?: "已完成 $completed / ${targets.size}（成功或已同步 $succeeded 个）。"
                    state = state.copy(syncing = false, summaryMessage = summary)
                    queryHosts()
                }
            }
        }
    }

    private fun updateBulkItemStatus(key: String, status: String) {
        val updated = state.items.map { item ->
            if (item.key == key) item.copy(status = status) else item
        }
        state = state.copy(items = updated)
    }

    fun cancelBulkWifiSync() {
        bulkSyncJob?.cancel()
        bulkSyncJob = null
        state = state.copy(syncing = false, summaryMessage = "已手动停止批量同步。")
    }

    fun close() {
        closed = true
        loadJob?.cancel()
        loadJob = null
        bulkSyncJob?.cancel()
        bulkSyncJob = null
        state = WifiBulkUiState()
    }
}
