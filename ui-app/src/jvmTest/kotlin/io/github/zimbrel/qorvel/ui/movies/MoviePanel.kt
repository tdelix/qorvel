package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.sources.SourceEntry
import java.util.concurrent.CopyOnWriteArrayList
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** A fictive Xtream panel, with a channel and a few movies, which tells what it was asked for. */
internal class MoviePanel : AutoCloseable {
    private val server = MockWebServer()

    /** The actions asked for, in their order. */
    val asked = CopyOnWriteArrayList<String>()

    /** What it answers to an action in place of its own answer, null for a failure. */
    val answers = mutableMapOf<String, String?>()

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val action = request.url.queryParameter("action") ?: "user"
                asked += action
                val body = if (action in answers) answers[action] else ANSWERS[action]
                return if (body == null) MockResponse(code = 500) else MockResponse(body = body)
            }
        }
        server.start()
    }

    val source = SourceEntry.Xtream(server.url("/").toString(), "fictive-user", "fictive-word")

    fun moviesAsked() = asked.filter { "vod" in it }

    override fun close() = server.close()

    private companion object {
        val ANSWERS = mapOf(
            "user" to """{"user_info":{"auth":1,"status":"Active","max_connections":"1"},"server_info":{}}""",
            "get_live_categories" to """[{"category_id":"1","category_name":"News"}]""",
            "get_live_streams" to """[{"stream_id":7,"name":"Gamma","category_id":"1"}]""",
            "get_vod_categories" to """[{"category_id":"21","category_name":"Action"},{"category_id":"22","category_name":"XXX"},{"category_id":"23","category_name":"Drama"}]""",
            "get_vod_streams" to """[
                {"stream_id":2001,"name":"|FR| Alpha Road","category_id":"21","container_extension":"mkv","stream_icon":"http://pictures.invalid/a.jpg"},
                {"stream_id":2002,"name":"Beta Road","category_id":"21","container_extension":"mp4"},
                {"stream_id":2003,"name":"Night","category_id":"22","container_extension":"mp4"},
                {"stream_id":2004,"name":"Gamma XXX Road","category_id":"23","container_extension":"mp4"},
                {"stream_id":2005,"name":"Delta","category_id":"23","container_extension":"mp4"},
                {"stream_id":2006,"name":"Epsilon","container_extension":"mp4"}]""",
            "get_vod_info" to """{"info":{"plot":"A fictive story.","duration_secs":6720,"releasedate":"2019-05-12"},"movie_data":{"stream_id":2001}}""",
        )
    }
}
