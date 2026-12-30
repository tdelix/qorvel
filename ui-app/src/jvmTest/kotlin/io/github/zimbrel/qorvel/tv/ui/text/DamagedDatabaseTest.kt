package io.github.zimbrel.qorvel.tv.ui.text

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A damaged database is known by the name of the platform's class, wherever it sits in what was thrown. */
class DamagedDatabaseTest {
    open class SQLiteDatabaseCorruptException(message: String? = null) : Exception(message)

    /** What R8 leaves of a subclass of this app: any name. */
    class a : SQLiteDatabaseCorruptException()

    @Test fun theClassItselfIsKnown() = assertTrue(SQLiteDatabaseCorruptException().isDamagedDatabase())

    @Test fun aSubclassWithAnotherNameIsKnown() = assertTrue(a().isDamagedDatabase())

    @Test fun aCauseWrappedIsKnown() = assertTrue(IllegalStateException("opening", RuntimeException("again", a())).isDamagedDatabase())

    @Test fun theDesktopCodeIsKnownInTheMessageOfACause() =
        assertTrue(IllegalStateException("opening", java.sql.SQLException("[SQLITE_CORRUPT] The database disk image is malformed")).isDamagedDatabase())

    @Test fun anotherFailureIsNot() = assertFalse(IllegalStateException("opening", RuntimeException("disk full")).isDamagedDatabase())

    @Test
    fun aCauseThatLoopsEndsTheSearch() {
        val loop = object : Exception("x") { override val cause: Throwable get() = this }
        assertFalse(loop.isDamagedDatabase())
    }
}
