package io.github.zimbrel.qorvel.tv.entry

import android.content.Context
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.tv.QorvelApplication

/** Nothing outside the app tells the published build which interface to open. */
@Suppress("UNUSED_PARAMETER")
internal fun forcedInterface(context: Context): AppInterface? = null

@Suppress("UNUSED_PARAMETER")
internal fun followForcedInterface(app: QorvelApplication) = Unit
