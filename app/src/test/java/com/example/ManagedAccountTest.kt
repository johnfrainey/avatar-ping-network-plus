package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.MANAGED_SOURCE_URL
import com.example.data.local.PreferencesRepository
import com.example.data.local.SourceOrigin
import com.example.data.local.SubscriptionSourceEntity
import com.example.data.ping.TcpPingTester
import com.example.data.remote.AccountApi
import com.example.data.remote.AccountApiException
import com.example.data.remote.SubscriptionFetcher
import com.example.data.repository.AddSourceResult
import com.example.data.repository.VpnDataRepository
import com.example.ui.viewmodel.AccountUiState
import com.example.ui.viewmodel.codeEntry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ManagedAccountTest {
    private val gib = 1024L * 1024 * 1024
    private val personal = "vless://aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee@example.test:443?type=tcp"
    private val managed = "vless://11111111-2222-3333-4444-555555555555@example.test:443?type=tcp"

    @Test fun receivedCodeEntryWorksWithoutAnAcknowledgmentButDoesNotSignIn() {
        val initial = AccountUiState(loading = false)
        val opened = initial.codeEntry(" Tester@Example.Test ")
        assertTrue(opened.awaitingCode)
        assertEquals("tester@example.test", opened.email)
        assertFalse(opened.signedIn)
        assertNull(opened.summary)
        assertFalse(opened.loading)
        val invalid = initial.codeEntry("not-an-email")
        assertFalse(invalid.awaitingCode)
        assertEquals("invalid_email", invalid.error)
        assertEquals(AccountUiState(), AccountUiState().codeEntry("tester@example.test"))
        val signedIn = initial.copy(signedIn = true)
        assertEquals(signedIn, signedIn.codeEntry("tester@example.test"))
    }

    @Test fun quotaAndPaymentAvailabilityComeFromServer() {
        val json = JSONObject().put("email", "user@example.test").put("status", "active")
            .put("initial_grant_bytes", 5 * gib).put("quota_bytes", 10 * gib)
            .put("used_bytes", 3 * gib).put("remaining_bytes", 7 * gib).put("payments_enabled", true)
        val summary = AccountApi.parseSummary(json)
        assertEquals(7 * gib, summary.remaining ?: -1L)
        assertTrue(summary.paymentsEnabled)
        json.put("remaining_bytes", 8 * gib)
        assertThrows(AccountApiException::class.java) { AccountApi.parseSummary(json) }
        json.put("status", "not_provisioned")
        assertNull(AccountApi.parseSummary(json).remaining)
    }

    @Test fun combinedSnapshotValidatesQuotaAndDisallowsInactiveConfigs() {
        val summary = JSONObject().put("email", "user@example.test").put("status", "active")
            .put("initial_grant_bytes", 5 * gib).put("quota_bytes", 5 * gib)
            .put("used_bytes", 0).put("remaining_bytes", 5 * gib).put("payments_enabled", true)
        val json = JSONObject().put("summary", summary).put("configs", JSONArray().put(managed))
        val snapshot = AccountApi.parseSnapshot(json)
        assertEquals(5 * gib, snapshot.summary.remaining ?: -1L)
        assertEquals(listOf(managed), snapshot.configs)
        summary.put("status", "disabled")
        assertThrows(AccountApiException::class.java) { AccountApi.parseSnapshot(json) }
        json.put("configs", JSONArray())
        assertTrue(AccountApi.parseSnapshot(json).configs.isEmpty())
    }

    @Test fun invoiceParserRejectsUntrustedOrMismatchedInvoiceFields() {
        val valid = JSONObject().put("id", "a".repeat(48)).put("asset", "TRX")
            .put("network", "TRON").put("destination", "T".repeat(34))
            .put("amount", "12.345678").put("plan_gib", 50)
            .put("price_usd", "1.00").put("expires_at", 2000000000L)
            .put("state", "awaiting")
        val invoice = AccountApi.parseInvoice(valid)
        assertEquals("TRX", invoice.asset)
        assertEquals(50, invoice.planGib)
        assertEquals("awaiting", invoice.state)
        valid.put("network", "Dogecoin")
        assertThrows(AccountApiException::class.java) { AccountApi.parseInvoice(valid) }
        valid.put("network", "TRON").put("amount", "0.1")
        assertThrows(AccountApiException::class.java) { AccountApi.parseInvoice(valid) }
        valid.put("asset", "DOGE").put("network", "Dogecoin")
            .put("destination", "D".repeat(34)).put("amount", "21.40488502")
        assertEquals("DOGE", AccountApi.parseInvoice(valid).asset)
        valid.put("amount", "21.404885")
        assertThrows(AccountApiException::class.java) { AccountApi.parseInvoice(valid) }
    }

    @Test fun managedSourcesRequireValidationAndNeverAlterLocalQr() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.appDao()
            fun repository() = VpnDataRepository(dao, PreferencesRepository(context),
                SubscriptionFetcher(), TcpPingTester(), managedMode = true)
            val repo = repository()
            val local = repo.importQr(personal) as AddSourceResult.Added
            val old = dao.insertSource(SubscriptionSourceEntity(
                name = "Old shared", url = "https://example.test/old", origin = SourceOrigin.REMOTE.name))
            repo.prepareManagedMode()
            assertNull(dao.getSourceById(old))
            assertEquals(1, repo.replaceManagedConfigs(listOf(managed)))
            val source = requireNotNull(dao.getSourceByUrl(MANAGED_SOURCE_URL))
            val server = dao.getServersForSource(source.id).single()
            assertNotNull(repo.getConnectableServer(server.id))
            assertEquals(2, repo.enabledServersFlow.first().size)
            // A cold process cannot connect using stale managed credentials.
            assertNull(repository().getConnectableServer(server.id))
            repo.disableManagedConfigs()
            repo.toggleSourceEnabled(source.id, true)
            assertNull(repo.getConnectableServer(server.id))
            assertEquals(1, repo.replaceManagedConfigs(listOf(managed)))
            assertEquals(server.id, dao.getServersForSource(source.id).single().id)
            repo.clearManagedConfigs()
            assertNull(dao.getSourceByUrl(MANAGED_SOURCE_URL))
            val localServer = dao.getServersForSource(local.sourceId).single()
            assertEquals(personal, localServer.rawUri)
            assertNotNull(repo.getConnectableServer(localServer.id))
        } finally { db.close() }
    }
}
