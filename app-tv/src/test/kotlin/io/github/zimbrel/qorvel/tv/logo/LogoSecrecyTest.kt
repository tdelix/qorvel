package io.github.zimbrel.qorvel.tv.logo

import androidx.test.core.app.ApplicationProvider
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import io.github.zimbrel.qorvel.core.device.RenderLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/** A panel may serve its logos under the account: their address goes nowhere but to the server. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LogoSecrecyTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun theAddressShowsNowhere() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val logo = checkNotNull(Logo.of(server.url("/$USER/$PASSWORD/logo.png?token=$TOKEN").toString()))
            val said = mutableListOf<String>()
            CoilLogoLoader(
                ApplicationProvider.getApplicationContext(), testNet(), Dispatchers.IO, folder.root, LogoBudget.of(RenderLevel.LIGHT),
            ).use { loader ->
                val request = loader.request(logo, 44)
                said += listOf(logo, request, request.data, request.memoryCacheKey).map { it.toString() }

                server.enqueue(MockResponse(code = 404).newBuilder().setHeader("Set-Cookie", "session=$TOKEN").build())
                val failure = loader.images.execute(request)
                assertTrue(failure is ErrorResult)
                said += failure.toString()
                said += (failure as ErrorResult).throwable.stackTraceToString()

                server.enqueue(imageResponse(png(64)).newBuilder().setHeader("Set-Cookie", "session=$TOKEN").build())
                // Another one: what failed is not asked again.
                val other = checkNotNull(Logo.of(server.url("/$USER/$PASSWORD/other.png?token=$TOKEN").toString()))
                val success = loader.images.execute(loader.request(other, 44))
                assertTrue(success is SuccessResult)
                said += success.toString()
                said += loader.images.memoryCache!!.keys.toString()
            }
            folder.root.walk().forEach { said += it.name }
            folder.root.walk().filter { it.isFile }.forEach { said += it.readText(Charsets.ISO_8859_1) }
            said += ShadowLog.getLogs().map { "${it.msg} ${it.throwable?.stackTraceToString()}" }

            assertTrue("nothing stored", storedFiles(folder.root).isNotEmpty())
            said.forEach { text -> SECRETS.forEach { assertFalse("the address is in: ${text.take(40)}", it in text) } }
        }
    }

    private companion object {
        const val USER = "fictive-user"
        const val PASSWORD = "fictive-password"
        const val TOKEN = "fictive-token"
        val SECRETS = listOf(USER, PASSWORD, TOKEN)
    }
}
