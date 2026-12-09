package io.github.watchlink.ui

import io.github.watchlink.wifi.RootWifiConfigReader
import io.github.watchlink.wifi.WifiNetworkRecord
import io.github.watchlink.wifi.WifiSyncWire
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import org.junit.Assert.*
import org.junit.Test

class WifiBulkSessionTest {
    @Test fun missingReplyStopsTheBatchBeforeSubmittingAnotherNetwork() {
        for (status in listOf("ACK_TIMEOUT", "ACK_PENDING")) {
            val records = listOf("first", "second").map { WifiNetworkRecord(it, "", 0, "", false, 0) }
            val submitted = mutableListOf<String>()
            val session = WifiBulkSession(CoroutineScope(Dispatchers.Unconfined),
                { RootWifiConfigReader.Result(RootWifiConfigReader.Status.OK, records) },
                { record, _ ->
                    submitted += record.ssid()
                    WifiSyncWire.SyncResult(true, status, -1)
                }, {})
            session.loadSavedWifiViaRoot()
            session.selectWifiPreset("ALL")
            session.startBulkWifiSync()
            assertFalse(session.state.syncing)
            assertEquals(listOf("first"), submitted)
            assertEquals(0, session.state.successCount)
            session.close()
        }
    }

    @Test fun pageExitDiscardsLateReadEvenAfterOpeningAnotherPage() {
        lateinit var pending: Continuation<RootWifiConfigReader.Result>
        val result = RootWifiConfigReader.Result(RootWifiConfigReader.Status.OK,
            listOf(WifiNetworkRecord("fixture", "test-value", 2, "", false, 0)))
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val old = WifiBulkSession(scope, { suspendCoroutine { pending = it } }, { _, _ -> error("unused") }, {})
        val next = WifiBulkSession(scope, { result }, { _, _ -> error("unused") }, {})

        old.loadSavedWifiViaRoot()
        assertTrue(old.state.loading)
        old.close()
        next.loadSavedWifiViaRoot()
        pending.resume(result)

        assertEquals(WifiBulkUiState(), old.state)
        assertEquals(1, next.state.items.size)
        next.close()
        assertEquals(WifiBulkUiState(), next.state)
    }
}
