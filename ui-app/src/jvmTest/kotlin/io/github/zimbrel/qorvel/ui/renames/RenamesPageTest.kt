package io.github.zimbrel.qorvel.ui.renames

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.RenameProposal
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.refresh.SameChannelReason
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.renames_ask_message
import io.github.zimbrel.qorvel.resources.renames_none
import io.github.zimbrel.qorvel.resources.renames_refuse
import io.github.zimbrel.qorvel.resources.renames_refused
import io.github.zimbrel.qorvel.resources.renames_take
import io.github.zimbrel.qorvel.resources.renames_taken
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.ListEdits
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.rules.TestRule

/** What a provider probably renamed: nothing changes before the answer. Fictive names only. */
@OptIn(ExperimentalComposeUiApi::class)
class RenamesPageTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val scope = CoroutineScope(SupervisorJob() + loop)
    private val channel = RenameProposal(Channel("s", "1"), "Aurora", Channel("s", "2"), "Aurora One", setOf(SameChannelReason.STREAM))
    private val group = RenameProposal(ProviderGroup("s", "a"), "Sport", ProviderGroup("s", "b"), "Sports", setOf(SameChannelReason.NAME))
    private val renames = MutableStateFlow<List<RenameProposal>?>(null)
    private val written = mutableListOf<OrganizeGesture<Channel>>()
    private val editing = ListEditing(flowOf(emptyList()), ListEdits(scope) { gesture ->
        written += gesture
        val gone = (gesture as? OrganizeGesture.TakeRenamed)?.gone ?: (gesture as? OrganizeGesture.RefuseRenamed)?.gone
        renames.value = renames.value?.filter { it.gone != gone }
        CompletableDeferred(GestureEnd.Done)
    })
    private val scene by lazy {
        ImageComposeScene(400, 700, density = Density(1f), coroutineContext = loop) { UiAppTheme { RenamesPage(renames.collectAsState().value, editing, onClose = {}) } }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() {
        scene.close()
        scope.cancel()
    }

    private fun Hands.open(name: String) {
        until(name)
        touch(nodes().first { name in it.says() }.says())
        until(Res.string.renames_ask_message)
    }

    @Test
    fun oneIsTakenOnceItIsConfirmedAndTheOtherRefused() = hands.run {
        renames.value = listOf(channel, group)
        open("Aurora")
        touch(Res.string.ask_cancel)
        assertEquals(emptyList(), written.toList())
        open("Aurora")
        touch(Res.string.renames_take)
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.TakeRenamed(channel.gone, channel.new)), written.toList())
        until(Res.string.renames_taken, providerName("Aurora One"), providerName("Aurora"))
        open("Sports")
        touch(Res.string.renames_refuse)
        assertEquals(OrganizeGesture.RefuseRenamed(group.gone, group.new), written.last())
        until(Res.string.renames_refused, providerName("Sports"), providerName("Sport"))
        until(Res.string.renames_none)
    }

    @Test
    fun thatThereIsNoneIsSaidOnceItIsKnown() = hands.run {
        frames(10)
        assertFalse(shows(Res.string.renames_none))
        renames.value = emptyList()
        until(Res.string.renames_none)
    }
}
