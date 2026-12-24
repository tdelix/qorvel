package io.github.zimbrel.qorvel.tv.movies

import androidx.test.core.app.ApplicationProvider
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.logo.CoilLogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.Logos
import io.github.zimbrel.qorvel.tv.logo.imageResponse
import io.github.zimbrel.qorvel.tv.logo.png
import io.github.zimbrel.qorvel.tv.logo.storedFiles
import io.github.zimbrel.qorvel.tv.logo.testNet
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

/** A panel may serve its posters under the account: their address goes nowhere but to the server, failures included. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PosterSecrecyTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun theAddressOfAPosterShowsNowhere() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val said = mutableListOf<String>()
            Logos(ApplicationProvider.getApplicationContext(), testNet(), Dispatchers.IO, folder.root, ::posterBudget).use { posters ->
                val loader = posters.at(RenderLevel.LIGHT) as CoilLogoLoader
                // What is shown comes first: a server that refused is let alone for minutes.
                server.enqueue(imageResponse(png(64)).newBuilder().setHeader("Set-Cookie", "session=$TOKEN").build())
                val shown = checkNotNull(Logo.of(server.url("/$USER/$PASSWORD/shown.jpg?token=$TOKEN").toString()))
                val success = loader.images.execute(loader.request(shown, 300))
                assertTrue(success is SuccessResult)
                said += success.toString()
                said += loader.images.memoryCache!!.keys.toString()
                val refused = checkNotNull(Logo.of(server.url("/$USER/$PASSWORD/refused.jpg?token=$TOKEN").toString()))
                val request = loader.request(refused, 300)
                said += listOf(refused, request, request.data, request.memoryCacheKey).map { it.toString() }

                server.enqueue(MockResponse(code = 403).newBuilder().setHeader("Set-Cookie", "session=$TOKEN").build())
                val failure = loader.images.execute(request)
                assertTrue(failure is ErrorResult)
                said += failure.toString()
                said += (failure as ErrorResult).throwable.stackTraceToString()
                // What failed is held back: its second answer is the same, and says no more.
                val again = loader.images.execute(request)
                said += again.toString()
                said += (again as ErrorResult).throwable.stackTraceToString()
                said += loader.isMissing(refused).toString()
                val page = checkNotNull(Logo.of(server.url("/$USER/$PASSWORD/page.jpg?token=$TOKEN").toString()))
                server.enqueue(MockResponse.Builder().setHeader("Content-Type", "image/jpeg").body("<html>sign in</html>").build())
                said += (loader.images.execute(loader.request(page, 300)) as ErrorResult).throwable.stackTraceToString()

            }
            folder.root.walk().forEach { said += it.name }
            folder.root.walk().filter { it.isFile }.forEach { said += it.readText(Charsets.ISO_8859_1) }
            said += ShadowLog.getLogs().map { "${it.msg} ${it.throwable?.stackTraceToString()}" }

            assertTrue("a poster is stored", storedFiles(folder.root).isNotEmpty())
            said.forEach { text -> SECRETS.forEach { assertFalse("the address is in: ${text.take(60)}", it in text) } }
        }
    }

    private companion object {
        const val USER = "fictive-user"
        const val PASSWORD = "fictive-password"
        const val TOKEN = "fictive-token"
        val SECRETS = listOf(USER, PASSWORD, TOKEN)
    }
}
