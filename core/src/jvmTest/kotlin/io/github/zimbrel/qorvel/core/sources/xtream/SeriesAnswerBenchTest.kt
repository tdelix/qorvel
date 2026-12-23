package io.github.zimbrel.qorvel.core.sources.xtream

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test

/** Not to be committed: what the answer of a long series holds in memory. The texts hold a character out of Latin-1: 16 bits each, as on Android 7. */
class SeriesAnswerBenchTest {
    private fun used(): Long {
        repeat(4) { System.gc(); Thread.sleep(60) }
        return Runtime.getRuntime().run { totalMemory() - freeMemory() }
    }

    private fun answer(episodes: Int, summary: Int) = buildString {
        append("{\"episodes\":{\"1\":[")
        repeat(episodes) {
            if (it > 0) append(',')
            append("{\"id\":\"${100_000 + it}\",\"episode_num\":$it,\"title\":\"Fictive Series … S01E$it\",\"container_extension\":\"mkv\",\"season\":1,")
            append("\"info\":{\"duration_secs\":2400,\"movie_image\":\"http://posters.fictive.example/images/episodes/$it.jpg\"")
            if (summary > 0) append(",\"plot\":\"…${"p".repeat(summary)}\"")
            append("}}")
        }
        append("]}}")
    }

    @Test
    fun whatAnAnswerHolds() {
        for ((episodes, summary) in listOf(500 to 300, 3_000 to 300, 14_000 to 300, 3_000 to 0, 36_000 to 0)) {
            val bytes = answer(episodes, summary).encodeToByteArray()
            val before = used()
            var text: String? = bytes.decodeToString()
            val withText = used()
            val tree: JsonElement = Json.parseToJsonElement(text!!)
            val withTree = used()
            text = null
            val read = xtreamEpisodes(tree.jsonObject["episodes"])
            val withRead = used()
            println(
                "BENCH answer episodes=$episodes summary=$summary bytesKb=${bytes.size / 1024} textKb=${(withText - before) / 1024} treeKb=${(withTree - withText) / 1024} " +
                    "episodesKb=${(withRead - withTree + (withText - before)) / 1024} read=${read.size}",
            )
            check(tree.jsonObject.isNotEmpty())
        }
    }
}
