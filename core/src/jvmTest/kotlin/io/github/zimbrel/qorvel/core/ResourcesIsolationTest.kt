package io.github.zimbrel.qorvel.core

import kotlin.test.Test
import kotlin.test.assertFailsWith

/** `core` has no interface: the translated texts live in module :resources, which only the apps take. */
class ResourcesIsolationTest {

    @Test
    fun composeResourcesAreNotOnTheClasspathOfCore() {
        assertFailsWith<ClassNotFoundException> { Class.forName("org.jetbrains.compose.resources.StringResource") }
    }
}
