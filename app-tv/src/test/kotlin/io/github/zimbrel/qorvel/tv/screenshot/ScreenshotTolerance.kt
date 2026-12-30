package io.github.zimbrel.qorvel.tv.screenshot

import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.RoborazziOptions

/**
 * No pixel may differ by more than one step of 255 on each of its channels: a distance of sqrt(3)/255 = 0.0068.
 * Robolectric draws on the processor, with its own Skia and the app's fonts: a processor with AVX2 and one without
 * AVX gave the same bytes. The step is left to the vector code Skia picks for the processors not tried.
 * A share of changed pixels would be a blind spot, not a tolerance: 1 % of this screen is a whole line of text.
 */
private const val ONE_ROUNDING_STEP = 0.007f

internal fun screenshotOptions(): RoborazziOptions = RoborazziOptions(
    compareOptions = RoborazziOptions.CompareOptions(
        changeThreshold = 0f,
        imageComparator = SimpleImageComparator(maxDistance = ONE_ROUNDING_STEP),
    ),
)
