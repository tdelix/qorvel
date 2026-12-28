package io.github.zimbrel.qorvel.tv

import android.content.Context
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.update.UpdateCheck
import io.github.zimbrel.qorvel.tv.update.GitHubSelfUpdate
import io.github.zimbrel.qorvel.tv.update.SelfUpdate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/** The GitHub build, from GitHub Releases or put by hand on a box: it looks for its own updates and installs them. */
internal object Distribution {
    /** Where the releases are read: GitHub, or the test channel the release build was given. */
    val updateApiUrl: String? = BuildInfo.UPDATE_API_URL

    fun selfUpdate(
        context: Context,
        scope: CoroutineScope,
        net: NetClient,
        ioDispatcher: CoroutineDispatcher,
        check: suspend () -> UpdateCheck,
    ): SelfUpdate? = GitHubSelfUpdate(context, scope, net, ioDispatcher, check)
}
