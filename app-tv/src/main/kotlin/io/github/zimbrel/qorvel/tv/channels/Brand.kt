package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.brand_name
import io.github.zimbrel.qorvel.resources.brand_sign
import io.github.zimbrel.qorvel.tv.R
import org.jetbrains.compose.resources.painterResource

/** Test tag of the sign shown alone, beside a title. */
internal const val BRAND_SIGN_TAG = "brand-sign"

/** Test tag of the header's sign and name. */
internal const val BRAND_TAG = "brand"

/**
 * The sign and the name of the app, at the top of a screen, laid out as on the TV home banner. Both keep their
 * own colours whatever the accent and the background chosen, and the name is drawn, not set in a font: it does
 * not grow with the size of the texts. Read aloud as the app's name, in one piece. From right to left only its
 * place changes: a logo is not mirrored.
 */
@Composable
internal fun Brand(modifier: Modifier) {
    val name = stringResource(R.string.app_name)
    Box(
        modifier.size(BRAND_WIDTH, BRAND_SIGN).testTag(BRAND_TAG).clearAndSetSemantics { contentDescription = name },
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        Image(painterResource(Res.drawable.brand_sign), contentDescription = null, modifier = Modifier.size(BRAND_SIGN))
        Image(
            painterResource(Res.drawable.brand_name),
            contentDescription = null,
            modifier = Modifier.absoluteOffset(NAME_LEFT, NAME_TOP).size(NAME_WIDTH, NAME_HEIGHT),
        )
    }
}

/** The sign alone, [size] high, where the app names itself beside: decoration, never read aloud. */
@Composable
internal fun BrandSign(size: Dp, modifier: Modifier = Modifier) =
    Image(painterResource(Res.drawable.brand_sign), contentDescription = null, modifier = modifier.size(size).testTag(BRAND_SIGN_TAG))

// The banner's lockup scaled to a sign of 22 dp: the name's place and size follow from it.
private val BRAND_SIGN = 22.dp
private val NAME_LEFT = 32.29.dp
private val NAME_TOP = 2.38.dp
private val NAME_WIDTH = 64.63.dp
private val NAME_HEIGHT = 13.69.dp
// Whole dp, the name's 96.92 rounded up: from right to left the block starts on a whole pixel and is drawn alike.
private val BRAND_WIDTH = 97.dp
