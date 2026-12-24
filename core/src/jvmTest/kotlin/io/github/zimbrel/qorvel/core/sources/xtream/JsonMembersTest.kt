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

    /** What is left of [text] once the texts of the members named `x` are cut at [most] bytes, and the size of each. */
    private fun cut(text: String, most: Int): Pair<String, List<Int>> = runBlocking {
        val bytes = mutableListOf<Byte>()
        val sizes = mutableListOf<Int>()
        val rule = object : JsonMembers.Rule {
            override fun keeps(name: String, depth: Int) = true
            override fun longest(name: String, depth: Int) = most.takeIf { name == "x" }
            override fun onBounded(size: Int) {
                sizes += size
            }
        }
        val members = JsonMembers(rule) { bytes += it }
        text.encodeToByteArray().forEach { members.accept(it) }
        bytes.toByteArray().decodeToString() to sizes
    }

    @Test
    fun aTextIsCutBetweenTwoCharacters() {
        for ((text, expected) in listOf(
            "abc" to "abc", "abcd" to "abc", "" to "",
            // Of two, three and four bytes.
            "abéd" to "abé", "ab\u20acd" to "ab\u20ac", "ab\ud83d\ude00d" to "ab\ud83d\ude00",
            // Escapes, as they are written.
            "ab\\\"d" to "ab\\\"", "ab\\\\d" to "ab\\\\", "ab\\u00e9d" to "ab\\u00e9", "abc\\\"d" to "abc",
        )) assertEquals("""{"x":"$expected","a":"$text"}""" to listOf(expected.encodeToByteArray().size), cut("""{"x":"$text","a":"$text"}""", 3), text)
    }

    @Test
    fun onlyTheTextsOfTheMemberAreCut() {
        assertEquals("""{"x":12345,"a":["12345",{"x":"123","b":"12345"}],"x":{"b":"12345"}}""" to listOf(3), cut("""{"x":12345,"a":["12345",{"x":"12345","b":"12345"}],"x":{"b":"12345"}}""", 3))
    }

    @Test
    fun aMemberIsToldWithTheBracketsItIsWithin() = runBlocking {
        val told = mutableListOf<Pair<String, Int>>()
        val members = JsonMembers({ name, depth -> told += name to depth; true }) {}
        """{"a":[{"b":{"c":1}}],"d":2}""".encodeToByteArray().forEach { members.accept(it) }
        assertEquals(listOf("a" to 1, "b" to 3, "c" to 4, "d" to 1), told)
    }
}
