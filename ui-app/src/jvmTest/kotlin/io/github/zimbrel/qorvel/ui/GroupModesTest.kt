package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** How the profile looks at the groups is kept in the database, and read again as it was left. */
class GroupModesTest {
    private val support = TestAppData()
    private val data get() = support.data

    @AfterTest
    fun stop() = support.close()

    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    @Test
    fun theDefaultsAreByCountryOneLinePerChannelAndSimplifiedNames() = test {
        assertEquals(GroupMode.COUNTRY, data.groupMode())
        assertEquals(true, data.groupsVariants())
        assertEquals(true, data.simplifiesNames())
    }

    @Test
    fun whatIsChosenIsKept() = test {
        assertEquals(SettingEnd.DONE, data.chooseGroupMode(GroupMode.PROVIDER).await())
        assertEquals(SettingEnd.DONE, data.groupVariants(false).await())
        assertEquals(SettingEnd.DONE, data.simplifyNames(false).await())
        assertEquals(GroupMode.PROVIDER, data.groupMode())
        assertEquals(false, data.groupsVariants())
        assertEquals(false, data.simplifiesNames())
        assertEquals(SettingEnd.DONE, data.chooseGroupMode(GroupMode.GLOBAL).await())
        assertEquals(GroupMode.GLOBAL, data.groupMode())
    }
}
