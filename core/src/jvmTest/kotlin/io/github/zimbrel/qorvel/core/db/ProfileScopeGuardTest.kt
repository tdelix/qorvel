package io.github.zimbrel.qorvel.core.db

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** Every query on a per-profile user table filters on profile_id. */
class ProfileScopeGuardTest {

    private fun tree(path: String): File {
        val url = javaClass.classLoader.getResource("profilescope/$path") ?: fail("missing test resource profilescope/$path")
        return File(url.toURI())
    }

    private val forbidden by lazy { ProfileScopeGuard.checkTree(tree("forbidden")) }

    private fun violation(label: String) =
        forbidden.violations.singleOrNull { it.label == label } ?: fail("no violation for $label in ${forbidden.violations}")

    @Test
    fun selectWithoutProfileFilterIsReported() {
        assertEquals(ProfileScopeGuard.Violation("History.sq", 11, "selectBySource", ProfileScopeGuard.Reason.UNFILTERED), violation("selectBySource"))
    }

    @Test
    fun updateWithoutProfileFilterIsReported() {
        assertEquals(ProfileScopeGuard.Violation("History.sq", 14, "updateWatched", ProfileScopeGuard.Reason.UNFILTERED), violation("updateWatched"))
    }

    @Test
    fun deleteWithoutProfileFilterIsReported() {
        assertEquals(ProfileScopeGuard.Violation("History.sq", 17, "deleteBySource", ProfileScopeGuard.Reason.UNFILTERED), violation("deleteBySource"))
    }

    @Test
    fun insertOmittingProfileColumnIsReported() {
        assertEquals(ProfileScopeGuard.Reason.UNFILTERED, violation("insertWithoutProfile").reason)
    }

    @Test
    fun insertOrReplaceOmittingProfileColumnIsReported() {
        assertEquals(26, violation("replaceWithoutProfile").line)
    }

    @Test
    fun insertSelectOmittingProfileColumnIsReportedEvenWhenItsSelectFilters() {
        assertEquals(29, violation("copyWithoutProfile").line)
    }

    @Test
    fun profileIdOutsideTheConditionDoesNotCount() {
        assertEquals(23, violation("selectProfileIdOnlyRead").line)
    }

    @Test
    fun queryInAnotherFileIsChecked() {
        assertEquals("Elsewhere.sq", violation("lastWatched").file)
    }

    @Test
    fun tableWithProfileIdButNoMarkerIsReported() {
        val unmarked = violation("reminder")
        assertEquals(ProfileScopeGuard.Violation("Unmarked.sq", 2, "reminder", ProfileScopeGuard.Reason.UNMARKED_TABLE), unmarked)
    }

    @Test
    fun violationNamesFileLineAndLabel() {
        assertEquals("History.sq:11: selectBySource does not filter on profile_id", violation("selectBySource").toString())
    }

    @Test
    fun conformingQueriesAndUnscopedTablesPass() {
        val result = ProfileScopeGuard.checkTree(tree("allowed"))
        assertEquals(2, result.filesRead)
        assertEquals(emptyList(), result.violations)
    }

    @Test
    fun projectSchemaFiltersEveryProfileQuery() {
        val root = File(System.getProperty(SCHEMA_DIR_PROPERTY) ?: fail("system property $SCHEMA_DIR_PROPERTY not set"))
        val result = ProfileScopeGuard.checkTree(root)
        assertTrue(result.filesRead > 0, "no .sq or .sqm file found under $root")
        assertEquals(emptyList(), result.violations)
    }

    private companion object {
        const val SCHEMA_DIR_PROPERTY = "qorvel.sqldelight.dir"
    }
}
