package io.github.zimbrel.qorvel.tv.player

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Nothing of this module names a class of app-tv, though it keeps a package of its own under app-tv's: screens, theme and
 * render level come in as parameters, for the other apps to play with the same engines.
 */
class PlayerPackageIsolationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun theRealPlayerPackageImportsNothingElseFromAppTv() {
        PlayerPackageIsolation.SOURCE_DIRS.map(::File).forEach { dir ->
            assertTrue("missing ${dir.absolutePath}", dir.isDirectory)
            assertTrue("no Kotlin file under ${dir.absolutePath}", dir.walk().any { it.isFile && it.extension == "kt" })
            assertEquals(emptyList<String>(), PlayerPackageIsolation.violations(dir))
        }
    }

    /** A source set added later is to be read too. */
    @Test
    fun everySourceSetThatShipsIsRead() {
        val shipped = File("src").listFiles().orEmpty().filter { it.name.endsWith("Main") }.map { "src/${it.name}/kotlin" }
        assertEquals(PlayerPackageIsolation.SOURCE_DIRS.sorted(), shipped.sorted())
    }

    @Test
    fun anImportOfAnotherAppTvClassIsNamedWithItsFile() {
        write("Engine.kt", "package io.github.zimbrel.qorvel.tv.player\n\nimport io.github.zimbrel.qorvel.tv.MainActivity\n")

        val violations = PlayerPackageIsolation.violations(tmp.root)

        assertEquals(1, violations.size)
        assertTrue(violations.single(), violations.single().startsWith("Engine.kt:"))
        assertTrue(violations.single(), violations.single().contains("io.github.zimbrel.qorvel.tv.MainActivity"))
    }

    @Test
    fun resourcesStarImportsAndLookAlikePackagesAreRefused() {
        write(
            "A.kt",
            """
            package io.github.zimbrel.qorvel.tv.player

            import io.github.zimbrel.qorvel.tv.R
            import io.github.zimbrel.qorvel.tv.*
            import io.github.zimbrel.qorvel.tv.playerx.Foo
            """.trimIndent(),
        )

        assertEquals(3, PlayerPackageIsolation.violations(tmp.root).size)
    }

    @Test
    fun aFullyQualifiedReferenceInTheBodyIsRefused() {
        write(
            "B.kt",
            """
            package io.github.zimbrel.qorvel.tv.player

            val accent = io.github.zimbrel.qorvel.tv.ui.theme.Colors.x
            """.trimIndent(),
        )

        val violations = PlayerPackageIsolation.violations(tmp.root)

        assertEquals(1, violations.size)
        assertTrue(violations.single(), violations.single().contains("io.github.zimbrel.qorvel.tv.ui.theme.Colors"))
    }

    @Test
    fun aFileDeclaringAnotherPackageIsRefused() {
        // Kotlin does not tie the package to the folder: this file would see MainActivity without an import.
        write("C.kt", "package io.github.zimbrel.qorvel.tv\n\nval a = MainActivity::class\n")
        write("D.kt", "package io.github.zimbrel.qorvel.tv.player\n")
        write("timeshift/E.kt", "package io.github.zimbrel.qorvel.tv.player.timeshift\n")

        val violations = PlayerPackageIsolation.violations(tmp.root)

        assertEquals(1, violations.size)
        assertTrue(violations.single(), violations.single().contains("C.kt"))
    }

    @Test
    fun filesInSubfoldersAreRead() {
        write(
            "timeshift/Ring.kt",
            "package io.github.zimbrel.qorvel.tv.player.timeshift\n\nimport io.github.zimbrel.qorvel.tv.AppGraph\n",
        )

        val violations = PlayerPackageIsolation.violations(tmp.root)

        assertEquals(1, violations.size)
        assertTrue(violations.single(), violations.single().startsWith("timeshift/Ring.kt:"))
    }

    @Test
    fun theLivePackageIsAllowedAndStillNamesNothingOfTheScreens() {
        write("live/G.kt", "package io.github.zimbrel.qorvel.tv.live\n\nimport io.github.zimbrel.qorvel.tv.player.PlaybackEngine\n")
        assertEquals(emptyList<String>(), PlayerPackageIsolation.violations(tmp.root))

        write("live/H.kt", "package io.github.zimbrel.qorvel.tv.live\n\nimport io.github.zimbrel.qorvel.tv.channels.ChannelGroup\n")
        val violations = PlayerPackageIsolation.violations(tmp.root)

        assertEquals(1, violations.size)
        assertTrue(violations.single(), violations.single().startsWith("live/H.kt:"))
    }

    @Test
    fun thePlayerPackageItsSubpackagesCoreAndLibrariesAreAllowed() {
        write(
            "F.kt",
            """
            package io.github.zimbrel.qorvel.tv.player

            import io.github.zimbrel.qorvel.tv.player.timeshift.Ring
            import io.github.zimbrel.qorvel.core.model.Channel
            import androidx.media3.common.Player
            """.trimIndent(),
        )

        assertEquals(emptyList<String>(), PlayerPackageIsolation.violations(tmp.root))
    }

    private fun write(path: String, text: String) {
        val file = File(tmp.root, path)
        file.parentFile.mkdirs()
        file.writeText(text)
    }
}
