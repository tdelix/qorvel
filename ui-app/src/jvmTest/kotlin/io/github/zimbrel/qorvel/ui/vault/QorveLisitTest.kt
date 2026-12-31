package io.github.zimbrel.qorvel.ui.vault

import io.github.zimbrel.qorvel.tv.vault.CodeShowing
import io.github.zimbrel.qorvel.tv.vault.DevicesPage
import io.github.zimbrel.qorvel.tv.vault.FakeHouseholdDevices
import io.github.zimbrel.qorvel.tv.vault.FakeQrToRead
import io.github.zimbrel.qorvel.tv.vault.StorageGoal
import io.github.zimbrel.qorvel.tv.vault.StorageStep
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.comes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** What the page of the vault holds once the app is left: whoever comes back may be somebody else. Its words and its codes open nothing. */
class QorveLisitTest {
    private val loop = SceneLoop()
    private val scope = CoroutineScope(loop)
    private val storages = FakeStorages()
    private val visit = QorveLisit("fictive", scope, MutableStateFlow(true), { Duration.ZERO }, null, { _, _ -> FakeHouseholdDevices() }, showsCode = true) { _, _ -> null }

    @AfterTest
    fun stop() = visit.close()

    private fun until(isThere: () -> Boolean) = assertTrue(comes({ loop.run() }) { isThere() })

    private fun open() {
        scope.launch { visit.open({ storages }, { null }, { FakeRestores() }) }
        until { visit.flow != null && visit.importing != null }
    }

    @Test
    fun theOtherDeviceIsToldAtOnceThatNobodyLooksAtTheCodeAnyMore() {
        val code = FakeQrToRead()
        storages.toShow += CodeShowing.Shown(code)
        open()
        visit.flow!!.start(StorageGoal.JOIN, null)
        until { visit.flow!!.step == StorageStep.SHOWN && visit.flow!!.shown != null }
        assertFalse(code.isGivenUp)
        visit.left()
        until { code.isGivenUp }
    }

    @Test
    fun whetherADeviceLeavesIsAskedAnew() {
        open()
        val listed = visit.listed!!
        listed.look(FakeHouseholdDevices.PHONE)
        assertEquals(DevicesPage.Removing(FakeHouseholdDevices.PHONE), listed.flow.page)
        visit.left()
        assertEquals(DevicesPage.List, listed.flow.page)
    }

    /** They stay for a moment as the app is left, for whoever reads them in another one. */
    @Test
    fun theWordsOfABackupAreForgottenWithTheOthers() {
        open()
        val importing = visit.importing!!
        assertTrue(importing.isImport)
        importing.show(isInPlace = false)
        importing.chooseFolder("elsewhere")
        until { !importing.files.isNullOrEmpty() && !importing.work.isBusy }
        importing.choose(importing.files!!.first())
        importing.choose(FakeStorages.WORDS.first())
        visit.left()
        assertTrue(importing.words.isStarted)
        visit.forget()
        assertFalse(importing.words.isStarted)
    }
}
