package io.github.zimbrel.qorvel.tv

import android.content.Context
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.update.UpdateCheck
import io.github.zimbrel.qorvel.tv.update.SelfUpdate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/**
 * A build its store updates, Amazon Appstore or F-Droid (the amazon and fdroid flavours share this file): no in-app update, no
 * address to ask for one, no class that downloads or installs an APK.
 */
internal object Distribution {
    val updateApiUrl: String? = null

    @Suppress("UNUSED_PARAMETER")
    fun selfUpdate(
        context: Context,
        scope: CoroutineScope,
        net: NetClient,
        ioDispatcher: CoroutineDispatcher,
        check: suspend () -> UpdateCheck,
    ): SelfUpdate? = null
}
