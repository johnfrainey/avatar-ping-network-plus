package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.ServerConfigEntity
import com.example.data.local.SourceOrigin
import com.example.data.local.isDirectConfig
import com.example.data.local.PreferencesRepository
import com.example.data.repository.VpnDataRepository
import com.example.data.repository.AddSourceResult
import com.example.data.remote.SubscriptionFetcher
import com.example.data.ping.TcpPingTester
import org.junit.Assert.assertTrue
import com.example.data.local.SubscriptionSourceEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SourceIsolationTest {
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun removingRemoteSourcePreservesLocalDuplicateAndItsId() = runBlocking {
        val dao = db.appDao()
        val remote = dao.insertSource(SubscriptionSourceEntity(name = "Remote", url = "https://example.org/remote", origin = SourceOrigin.REMOTE.name))
        val local = dao.insertSource(SubscriptionSourceEntity(name = "Local", url = "https://example.org/local", origin = SourceOrigin.LOCAL.name))
        val server = ServerConfigEntity(
            sourceId = remote, fingerprint = "same", protocol = "VLESS", remark = "Server",
            host = "example.org", port = 443, locationCode = "UNKNOWN",
            locationNameEn = "Unknown", locationNameFa = "نامشخص", flagEmoji = "",
            rawUri = "vless://id@example.org:443",
        )
        dao.replaceServersForSource(remote, listOf(server))
        dao.replaceServersForSource(local, listOf(server.copy(sourceId = local)))
        val localId = dao.getServersForSource(local).single().id
        dao.replaceServersForSource(local, listOf(server.copy(sourceId = local, remark = "Updated")))
        dao.deleteSourceById(remote)
        assertEquals(localId, dao.getServersForSource(local).single().id)
        assertEquals("Updated", dao.getServersForSource(local).single().remark)
    }

    @Test
    fun qrConfigIsStoredLocallyAndNeverRefetchedAsUrl() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dao = db.appDao()
        val repo = VpnDataRepository(dao, PreferencesRepository(context), SubscriptionFetcher(), TcpPingTester())
        val payload = "vless://aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee@example.test:443?type=tcp"
        val added = repo.importQr(payload) as AddSourceResult.Added
        val source = dao.getAllSources().single()
        assertTrue(source.isDirectConfig)
        assertEquals(1, source.serverCount)
        assertTrue(source.url.startsWith("local-config:"))
        assertEquals(payload, dao.getServersForSource(added.sourceId).single().rawUri)
        assertEquals(AddSourceResult.DuplicateUrl, repo.importQr(payload))
        assertTrue(repo.refreshSingleSource(added.sourceId))
        assertEquals(AddSourceResult.InvalidUrl, repo.importQr("http://example.test/insecure"))
    }
}
