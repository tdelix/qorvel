package io.github.zimbrel.qorvel.tv

import android.database.sqlite.SQLiteDatabase
import androidx.compose.ui.test.ExperimentalTestApi
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/** Leaves the database of this version, as the app fills it. */
@OptIn(ExperimentalTestApi::class)
class MakeDatabaseTest : ProfilesAppTest() {
    @Test
    fun make() {
        graph = app.start()
        app.serveXtream()
        app.answer("/panel/player_api.php#get_live_categories", """[{"category_id":"1","category_name":"News"},{"category_id":"2","category_name":"Sport"},{"category_id":"3","category_name":"XXX"}]""")
        app.answer("/panel/player_api.php#get_live_streams", (1..1500).joinToString(",", """[{"stream_id":7,"name":"Gamma","category_id":"1","epg_channel_id":"g.1"}""" + ",", "]") {
            """{"stream_id":${1000 + it},"name":"Chaîne $it HD","category_id":"${1 + it % 3}","stream_icon":"http://images.invalid/$it.png","epg_channel_id":"g.$it"}"""
        })
        app.answer("/panel/player_api.php#get_vod_categories", """[{"category_id":"21","category_name":"Action"},{"category_id":"22","category_name":"Drame"}]""")
        app.answer("/panel/player_api.php#get_vod_streams", (1..3000).joinToString(",", "[", "]") {
            """{"stream_id":${20000 + it},"name":"FR - Fictive Film $it","category_id":"${21 + it % 2}","container_extension":"mkv","stream_icon":"http://images.invalid/f$it.jpg"}"""
        })
        val at = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC)
        val now = Instant.now()
        app.answer("/guide.xml", (1..200).joinToString("", "<tv>", "</tv>") { """<channel id="g.$it"><display-name>Chaîne $it</display-name></channel>""" }.removeSuffix("</tv>") +
            (1..200).joinToString("") { c -> (0..20).joinToString("") { """<programme channel="g.$c" start="${at.format(now.plusSeconds(3600L * it))} +0000" stop="${at.format(now.plusSeconds(3600L * (it + 1)))} +0000"><title>Émission $it</title><desc>Texte</desc></programme>""" } } + "</tv>")
        runBlocking {
            val resolved = SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD).resolve()
            val id = graph.sources.await().add("Fictive", resolved.addresses.single(), resolved.secrets)
            graph.importer.await().import(id)
            graph.guideImporter.await().import(graph.guides.await().add(app.address("/guide.xml")))
            source = id
        }
        show()
        compose.waitUntil(60_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag(io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG)).fetchSemanticsNodes().isNotEmpty() }
        // The movies as their screen has them read.
        toTheRail()
        press(Remote.DOWN)
        press(Remote.OK)
        await("Drame")
        compose.waitUntil(60_000) { SQLiteDatabase.openDatabase(app.database.path, null, SQLiteDatabase.OPEN_READONLY).use { db -> db.rawQuery("SELECT count(*) FROM movie", null).use { it.moveToFirst(); it.getInt(0) } } == 3000 }
        val child = child()
        runBlocking {
            val channels = graph.channelLists().filterNotNull().first().channels.keys.toList()
            for (profile in listOf(inUse(), child)) {
                val overlay = graph.overlayEditor.await().profile(profile)
                overlay.hide(Delivered(channels[9], "Hidden", null))
                graph.watched(profile, channels[1], 20.minutes).join()
                graph.keepMovieResume(profile, source, "20001", 1_500_000, 6_000_000)
                graph.keepMovieResume(profile, source, "20002", 600_000, null)
            }
            val pass = graph.createPin(inUse(), checkNotNull(Pin.of("4826"))).await()
            assertTrue(graph.capRating(inUse(), 12, pass).await())
        }
        app.stop()
        SQLiteDatabase.openDatabase(app.database.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
        }
        app.database.copyTo(File("build/outputs/made.db").also { it.parentFile?.mkdirs() }, overwrite = true)
    }
}
