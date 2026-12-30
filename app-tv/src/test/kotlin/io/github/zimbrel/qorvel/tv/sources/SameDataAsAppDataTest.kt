package io.github.zimbrel.qorvel.tv.sources

import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.ui.AppData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Clock

/**
 * The TV's graph and the data of the phone and desktop apps, both over the same local provider and the same source: they ask the
 * provider the same things and keep the same list. What proves the TV did not change when its bricks moved.
 */
@RunWith(RobolectricTestRunner::class)
class SameDataAsAppDataTest {
    @get:Rule
    val app = SourceTestApp()

    @get:Rule
    val folder = TemporaryFolder()

    private val key = AesGcmCipher.sessionKey()

    private fun appData() = AppData(
        openDriver = { DriverFactory(ApplicationProvider.getApplicationContext(), "app-data.db").createDriver() },
        deviceKey = object : DeviceKey {
            override fun existing(): VaultCipher = key
            override fun create(): VaultCipher = key
        },
        okHttp = OkHttpClient(),
        cacheFolder = Path(folder.newFolder("lists").path),
        ioDispatcher = Dispatchers.IO.limitedParallelism(1),
        clock = Clock.System,
        appVersion = "1.0",
        storageMayPass = { false },
        inFront = MutableStateFlow(true),
        mayUpdate = MutableStateFlow(true),
    )

    @Test
    fun theSameM3uSourceIsAskedTheSameAndKeptTheSame() = runBlocking {
        app.serveList("/list.m3u", "Alpha", "Beta", "Gamma")
        val address = app.address("/list.m3u")

        val graph = app.start()
        val tvId = graph.sources.await().add("List", null, SourceSecrets.M3u(address))
        graph.importer.await().import(tvId)
        val tvAsked = app.routes()
        val tvProfile = graph.profile.value ?: graph.database.await().let { graph.profile.value!! }
        graph.effectiveLists.await().compute(tvProfile.id)

        val data = appData()
        try {
            val dataId = data.sources.await().add("List", null, SourceSecrets.M3u(address))
            data.importer.await().import(dataId)
            val dataAsked = app.routes()
            data.effectiveLists.await().compute(data.profileId())

            assertEquals(listOf("/list.m3u"), tvAsked)
            assertEquals(tvAsked, dataAsked)
            val tvNames = graph.channels.await().names(tvId).map { it.name }
            assertEquals(listOf("Alpha", "Beta", "Gamma"), tvNames)
            assertEquals(tvNames, data.channels.await().names(dataId).map { it.name })
            assertEquals(
                graph.channels.await().groups(tvId).map { it.key to it.order },
                data.channels.await().groups(dataId).map { it.key to it.order },
            )
            val tvList = graph.effectiveLists.await().read(tvProfile.id, ListGrouping.PROVIDER)!!
            val dataList = data.effectiveLists.await().read(data.profileId(), ListGrouping.PROVIDER)!!
            assertEquals(tvList.groups.map { it.name to it.channels.map { c -> tvList.channels.getValue(c).name } },
                dataList.groups.map { it.name to it.channels.map { c -> dataList.channels.getValue(c).name } })
            assertTrue(tvList.groups.isNotEmpty())
        } finally {
            data.close()
        }
    }
}
