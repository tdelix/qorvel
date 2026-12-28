package io.github.zimbrel.qorvel.core.net

import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import kotlin.coroutines.CoroutineContext

/**
 * Builds a [NetClient] on the app's shared [okHttp] instance, which the client never closes; requests run on [ioContext], while
 * [inFront] holds.
 */
fun NetClient(
    okHttp: OkHttpClient,
    config: NetConfig,
    ioContext: CoroutineContext,
    inFront: StateFlow<Boolean> = ALWAYS_IN_FRONT,
    pacer: HostPacer = HostPacer(),
): NetClient = NetClient(OkHttp.create { preconfigured = okHttp }, config, ioContext, inFront, pacer)
