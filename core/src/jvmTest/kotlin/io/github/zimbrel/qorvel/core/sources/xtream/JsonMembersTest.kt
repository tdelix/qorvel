package io.github.zimbrel.qorvel.core.sources.xtream

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class JsonMembersTest {

    /** What is left of [text] once the members named `x` are out. */
    private fun left(text: String): String = runBlocking {
        val bytes = mutableListOf<Byte>()
        val members = JsonMembers({ name, _ -> name != "x" }) { bytes += it }
        text.encodeToByteArray().forEach { members.accept(it) }
        bytes.toByteArray().decodeToString()
    }

    @Test
    fun theMembersRefusedAreLeftOutWhateverTheyHold() {
        for ((text, expected) in listOf(
            """{"x":1}""" to "{}",
            """{"x":1,"a":2}""" to """{"a":2}""",
            """{"a":1,"x":[1,{"b":2},"]"],"c":"é"}""" to """{"a":1,"c":"é"}""",
            """{ "a" : 1 , "x" : "\\\" ,}" , "c" : [ 1, 2 ] }""" to """{"a": 1 ,"c": [ 1, 2 ] }""",
            """[{"x":{"x":{}}},{"a":{"x":null,"b":true}}]""" to """[{},{"a":{"b":true}}]""",
            """{"a":"x","b":["x",{"x":1}]}""" to """{"a":"x","b":["x",{}]}""",
        )) assertEquals(expected, left(text), text)
    }

    /** Whoever reads it finds that it has no end. */
    @Test
    fun anUnfinishedTextStaysSo() {
        for ((text, expected) in listOf("""{"a":1,"x":"b""" to """{"a":1""", """{"x":[1}""" to "{", """{"a"""" to "{")) assertEquals(expected, left(text), text)
    }

    @Test
    fun aMemberIsToldWithTheBracketsItIsWithin() = runBlocking {
        val told = mutableListOf<Pair<String, Int>>()
        val members = JsonMembers({ name, depth -> told += name to depth; true }) {}
        """{"a":[{"b":{"c":1}}],"d":2}""".encodeToByteArray().forEach { members.accept(it) }
        assertEquals(listOf("a" to 1, "b" to 3, "c" to 4, "d" to 1), told)
    }
}
