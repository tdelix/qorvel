package io.github.zimbrel.qorvel.ui.guide

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.menu_remove_recent
import io.github.zimbrel.qorvel.resources.organize_recent_removed
import io.github.zimbrel.qorvel.resources.organize_undo_action
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.keys.KeyAim
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import io.github.zimbrel.qorvel.ui.live.ListEdits
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.rules.TestRule

/** The channels watched last in the guide: one leaves them from the sheet of what it shows. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class GuideRecentTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val scope = CoroutineScope(SupervisorJob() + loop)
    private val sample = SampleGuide(recent = listOf(5, 1, 3))
    private val list = MutableStateFlow(sample.list)
    private val source = sample.source().let { GuideSource({ list }, it.windows, it.programme, it.now, it.clock) }
    private val written = mutableListOf<OrganizeGesture<Channel>>()
    private val edits = ListEdits(scope) { written += it; CompletableDeferred(GestureEnd.Done) }
    private val held = HeldGuide().also { it.show(OrderContainer.Recent.encode()) }
    private var width = 360
    private var hasKeys = false
    private val scene by lazy {
        ImageComposeScene(width, 740, density = Density(1f), coroutineContext = loop) {
            CompositionLocalProvider(LocalKeyAim provides KeyAim().also { it.isOn = hasKeys }) {
                UiAppTheme { GuideScreen(source, held, ListGrouping.COUNTRY, null, { _, _ -> }, { _, _, _ -> }, gaps = {}, edits = edits) }
            }
        }
    }
    private val hands = Hands(loop) { scene }
    private val take = OrganizeGesture.RemoveFromRecent(setOf(sample.channel(1)))

    @AfterTest
    fun stop() {
        scene.close()
        scope.cancel()
    }

    private fun choose(isDescribedBeside: Boolean) =
        held.touched(Airing(sample.channel(1), ListedProgramme(sample.now, sample.now + 1.hours, "A")), isDescribedBeside)

    @Test
    fun oneIsTakenOutFromItsSheetWhichGoesAndThatIsTakenBack() = hands.run {
        until(SampleGuide.NAMES[1])
        choose(isDescribedBeside = false)
        until(Res.string.menu_remove_recent)
        touch(Res.string.menu_remove_recent)
        assertEquals(listOf<OrganizeGesture<Channel>>(take), written.toList())
        assertEquals(GuidePanel.NONE to null, held.panel to held.chosen)
        until(Res.string.organize_recent_removed, providerName(SampleGuide.NAMES[1]))
        touch(Res.string.organize_undo_action)
        assertEquals(OrganizeGesture.Undo(take), written.last())
    }

    @Test
    fun besideAWideGridToo() = hands.run {
        width = 1280
        until(SampleGuide.NAMES[1])
        assertFalse(shows(Res.string.menu_remove_recent), "nothing is chosen")
        choose(isDescribedBeside = true)
        until(Res.string.menu_remove_recent)
        touch(Res.string.menu_remove_recent)
        assertEquals(listOf<OrganizeGesture<Channel>>(take), written.toList())
        assertNull(held.chosen)
    }

    @Test
    fun inAGroupOfItsOwnItIsNotOffered() = hands.run {
        held.show(Country("FR").encode())
        until(SampleGuide.NAMES[1])
        choose(isDescribedBeside = false)
        until(Res.string.guide_close)
        assertFalse(shows(Res.string.menu_remove_recent))
    }

    @Test
    fun theKeysGoToTheLineThatTakesItsPlace() = hands.run {
        hasKeys = true
        until(SampleGuide.NAMES[1])
        choose(isDescribedBeside = false)
        until(Res.string.menu_remove_recent)
        touch(Res.string.menu_remove_recent)
        list.value = SampleGuide(recent = listOf(5, 3)).list
        frames(20)
        assertEquals(sample.channel(3), held.channelAimed)
    }
}
