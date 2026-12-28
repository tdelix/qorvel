package io.github.zimbrel.qorvel.tv.live

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A title too long for its line moves once, a while after it shows, to its end and back; drawn again as it goes, never composed. */
@Config(qualifiers = "fr-w960dp-h540dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class LiveBannerMarqueeTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val now = mutableStateOf(SAMPLE_TIME)
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()

    private fun show(title: String, open: Boolean = false) {
        compose.mainClock.autoAdvance = false
        activity.setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    Box(Modifier.fillMaxSize()) {
                        LiveBanner(LiveBannerContent(SAMPLE_CHANNEL, showsNumbers = true, SAMPLE_ON_AIR.copy(current = programme(-11, 19, title))), now, RenderLevel.LIGHT, open = open)
                    }
                }
            }
        }
        pass(0)
    }

    private fun pass(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun start(): Float = compose.onNode(hasText(LONG)).getUnclippedBoundsInRoot().left.value

    private fun composed() = Recomposer.runningRecomposers.value.sumOf { it.changeCount }

    @Test
    fun aLongTitleMovesOnceThenComesBackForGood() {
        show(LONG)
        val still = start()
        pass(1_900)
        assertEquals("before its time", still, start())
        pass(600)
        val moving = start()
        assertTrue("$moving from $still", moving < still)
        val before = composed()
        pass(500)
        assertTrue("on its way", start() < moving)
        assertEquals("composed as it moves", before, composed())
        pass(30_000)
        assertEquals("back at its start", still, start())
        pass(30_000)
        assertEquals("once", still, start())
    }

    @Test
    fun aTitleThatFitsDoesNotMove() {
        show(SHORT)
        val still = compose.onNode(hasText(SHORT)).getUnclippedBoundsInRoot().left
        pass(3_000)
        assertEquals(still, compose.onNode(hasText(SHORT)).getUnclippedBoundsInRoot().left)
    }

    /** Where the device has no animations, for whom movement troubles. */
    @Test
    fun withoutAnimationsNothingMoves() {
        Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        show(LONG)
        val still = start()
        pass(3_000)
        assertEquals(still, start())
    }

    /** Opened, the banner has room for the whole title. */
    @Test
    fun openedTheBannerDoesNotMoveIt() {
        show(LONG, open = true)
        val still = start()
        pass(3_000)
        assertEquals(still, start())
    }

    private companion object {
        const val LONG = "Les Grandes Expéditions polaires : l’hiver arctique raconté par ceux qui l’ont traversé, de la banquise aux fjords"
        const val SHORT = "Le Quiz du soir"
    }
}
