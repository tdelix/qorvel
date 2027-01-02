package io.github.zimbrel.qorvel.ui.profiles

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.pin_create
import io.github.zimbrel.qorvel.resources.profiles_add
import io.github.zimbrel.qorvel.resources.profiles_add_child
import io.github.zimbrel.qorvel.resources.profiles_adults_show
import io.github.zimbrel.qorvel.resources.profiles_title
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.profiles.ProfileCreation
import io.github.zimbrel.qorvel.tv.profiles.ProfilesSource
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.Viewer
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import org.junit.Rule
import org.junit.rules.TestRule

/** What the screen asks while it still reads the profiles. Fictive names only. */
@OptIn(ExperimentalComposeUiApi::class)
class ProfilesScreenTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val ann = ViewerProfile("1", "Ann", null)
    private val kim = ViewerProfile("2", "Kim", null, hasPin = true)
    private val read = MutableStateFlow<List<ViewerProfile>?>(null)
    private val asked = mutableListOf<String>()
    private val yes = CompletableDeferred(true)
    private val source = ProfilesSource(
        read.filterNotNull(), { _, _, _ -> CompletableDeferred(ProfileCreation.MADE) }, { _, _, _ -> yes }, { _, _ -> yes },
        { id -> asked += id; PinSource({ PinAttempt.Wrong(Duration.ZERO) }, { Duration.ZERO }) }, { _, _ -> CompletableDeferred(null) }, { _, _, _ -> yes }, { _, _ -> yes }, { _, _, _ -> yes },
    )
    private val loop = SceneLoop()
    private val scene by lazy {
        ImageComposeScene(400, 700, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { ProfilesScreen(Viewer(ann), source, ProfileChanges({ _, _ -> yes }, { _, _ -> yes }, {}), {}) }
        }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() = scene.close()

    /** Who has a PIN decides what is asked: nothing is offered before it is known, else an adult would be told to make its first one without that of the other. */
    @Test
    fun nothingIsOfferedBeforeTheProfilesAreRead() = hands.run {
        until(Res.string.profiles_title)
        listOf(Res.string.profiles_add, Res.string.profiles_add_child, Res.string.profiles_adults_show).forEach { assertFalse(shows(it), said(it)) }
        read.value = listOf(ann, kim)
        until(Res.string.profiles_adults_show)
        touch(Res.string.profiles_adults_show)
        assertFalse(shows(Res.string.pin_create))
        assertEquals(listOf(kim.id), asked)
    }
}
