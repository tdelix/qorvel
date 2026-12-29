package io.github.zimbrel.qorvel.core.remote

import io.github.zimbrel.qorvel.core.remote.MappingFileError.Duplicate
import io.github.zimbrel.qorvel.core.remote.MappingFileError.Malformed
import io.github.zimbrel.qorvel.core.remote.MappingFileError.Protected
import io.github.zimbrel.qorvel.core.remote.MappingFileError.UnknownName
import io.github.zimbrel.qorvel.core.remote.MappingFileError.UnsupportedFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Export and import of the remote mapping. */
class RemoteMappingFileTest {

    private val edited = RemoteMapping(
        overrides = mapOf(
            KeyBinding(RemoteContext.LIVE_OVERLAY, RemoteKeys.CHANNEL_UP, Gesture.SHORT) to RemoteAction.GUIDE,
            KeyBinding(RemoteContext.LIVE, RemoteKeys.MEDIA_PLAY_PAUSE, Gesture.SHORT) to RemoteAction.NONE,
            KeyBinding(RemoteContext.BROWSE, RemoteKeys.DPAD_CENTER, Gesture.LONG) to RemoteAction.ADD_TO_FAVORITES,
        ),
        global = mapOf(
            KeyPress(RemoteKeys.COLOURS.first(), Gesture.SHORT) to RemoteAction.FAVORITES,
            KeyPress(RemoteKeys.CHANNEL_UP, Gesture.DOUBLE) to RemoteAction.GUIDE,
        ),
    )

    private fun refused(text: String): MappingFileError =
        assertIs<MappingImport.Refused>(RemoteMappingFile.decode(text), text).error

    private fun document(overrides: String = "", global: String = "", format: Int = 1) =
        """{"format": $format, "overrides": [$overrides], "global": [$global]}"""

    @Test
    fun anEditedMappingSurvivesTheRoundTrip() {
        val imported = assertIs<MappingImport.Accepted>(RemoteMappingFile.decode(RemoteMappingFile.encode(edited)))

        assertEquals(edited.overrides, imported.mapping.overrides)
        assertEquals(edited.global, imported.mapping.global)
        assertTrue(imported.dropped.isEmpty())
    }

    @Test
    fun theFileNamesContextsByIdAndActionsByName() {
        val text = RemoteMappingFile.encode(edited)

        assertTrue("\"format\":1" in text.replace(" ", ""), text)
        assertTrue("\"live.overlay\"" in text, text)
        assertTrue("\"ADD_TO_FAVORITES\"" in text && "\"LONG\"" in text, text)
    }

    @Test
    fun textThatIsNotJsonIsRefused() {
        assertIs<Malformed>(refused("not a mapping"))
        assertIs<Malformed>(refused("""{"format": 1, "overrides": "none"}"""))
    }

    @Test
    fun anotherFormatIsRefused() {
        assertEquals(UnsupportedFormat(2), refused(document(format = 2)))
        // A later format may carry fields this one does not know: still a format refusal.
        assertEquals(UnsupportedFormat(2), refused("""{"format": 2, "layers": []}"""))
    }

    @Test
    fun unknownNamesAreRefusedWithTheFieldAndTheValue() {
        assertEquals(
            UnknownName("context", "live.pip"),
            refused(document(overrides = """{"context": "live.pip", "key": 166, "gesture": "SHORT", "action": "GUIDE"}""")),
        )
        assertEquals(
            UnknownName("gesture", "TRIPLE"),
            refused(document(global = """{"key": 166, "gesture": "TRIPLE", "action": "GUIDE"}""")),
        )
        assertEquals(
            UnknownName("action", "TELEPORT"),
            refused(document(overrides = """{"context": "live", "key": 166, "gesture": "SHORT", "action": "TELEPORT"}""")),
        )
    }

    @Test
    fun twoEntriesOnTheSameKeyAreRefused() {
        val entry = """{"context": "live", "key": 166, "gesture": "SHORT", "action": "GUIDE"}"""
        assertEquals(
            Duplicate(RemoteContext.LIVE.id, RemoteKeys.CHANNEL_UP, Gesture.SHORT),
            refused(document(overrides = "$entry, $entry")),
        )
        val global = """{"key": 183, "gesture": "LONG", "action": "GUIDE"}"""
        assertEquals(Duplicate(null, 183, Gesture.LONG), refused(document(global = "$global, $global")))
    }

    @Test
    fun anOverrideRefusedByTheGuardIsRefusedWithItsKeyAndContext() {
        val text = document(overrides = """{"context": "browse", "key": 19, "gesture": "SHORT", "action": "GUIDE"}""")

        assertEquals(Protected(KeyBinding(RemoteContext.BROWSE, RemoteKeys.DPAD_UP, Gesture.SHORT)), refused(text))
    }

    /** A long Back was free in files written before it was the way back to live and out of the app: such a file still comes in, without it. */
    @Test
    fun anImportedLongBackIsLeftOutAndTheRestComesIn() {
        val text = document(
            overrides = """{"context": "live", "key": 4, "gesture": "LONG", "action": "GUIDE"},
                {"context": "guide", "key": 4, "gesture": "LONG", "action": "QUIT"},
                {"context": "live", "key": 166, "gesture": "SHORT", "action": "FAVORITES"}""",
        )

        val imported = assertIs<MappingImport.Accepted>(RemoteMappingFile.decode(text))

        assertEquals(listOf(RemoteContext.LIVE, RemoteContext.GUIDE).map { KeyBinding(it, RemoteKeys.BACK, Gesture.LONG) }, imported.dropped)
        assertEquals(
            mapOf(KeyBinding(RemoteContext.LIVE, RemoteKeys.CHANNEL_UP, Gesture.SHORT) to RemoteAction.FAVORITES),
            imported.mapping.overrides,
        )
        assertEquals(RemoteAction.QUIT, imported.mapping.actionFor(RemoteContext.LIVE, RemoteKeys.BACK, Gesture.LONG))
        assertEquals(RemoteAction.BACK_TO_LIVE, imported.mapping.actionFor(RemoteContext.GUIDE, RemoteKeys.BACK, Gesture.LONG))
    }

    @Test
    fun aRefusedImportLeavesTheMappingInPlaceUntouched() {
        fun resolutions(mapping: RemoteMapping) = RemoteContext.entries.flatMap { c ->
            (listOf(RemoteKeys.CHANNEL_UP, RemoteKeys.MEDIA_PLAY_PAUSE, RemoteKeys.DPAD_CENTER) + RemoteKeys.COLOURS)
                .flatMap { k -> Gesture.entries.map { g -> mapping.actionFor(c, k, g) } }
        }
        var current = edited
        val before = resolutions(current)
        // A file whose other entries are valid, refused for one protected override.
        val text = document(
            overrides = """{"context": "live", "key": 166, "gesture": "SHORT", "action": "SEARCH"},
                {"context": "guide", "key": 23, "gesture": "SHORT", "action": "GUIDE"}""",
            global = """{"key": 183, "gesture": "SHORT", "action": "RECORD"}""",
        )

        when (val result = RemoteMappingFile.decode(text)) {
            is MappingImport.Accepted -> current = result.mapping
            is MappingImport.Refused -> assertIs<Protected>(result.error)
        }

        assertEquals(before, resolutions(current))
    }

    /** Buttons set when Channel +/- of the guide changed country: they change group now, and nothing is reported. */
    @Test
    fun aMappingThatNamesTheOldCountryActionsIsReadAsTheGroupOnes() {
        val text = document(
            overrides = """{"context": "guide", "key": 166, "gesture": "SHORT", "action": "NEXT_COUNTRY"},
                {"context": "guide", "key": 167, "gesture": "SHORT", "action": "PREVIOUS_COUNTRY"}""",
            global = """{"key": 184, "gesture": "SHORT", "action": "NEXT_COUNTRY"}""",
        )

        for (read in listOf(RemoteMappingFile.restore(text), RemoteMappingFile.decode(text))) {
            val accepted = assertIs<MappingImport.Accepted>(read)
            assertEquals(emptyList(), accepted.dropped)
            assertEquals(
                mapOf(
                    KeyBinding(RemoteContext.GUIDE, RemoteKeys.CHANNEL_UP, Gesture.SHORT) to RemoteAction.NEXT_GROUP,
                    KeyBinding(RemoteContext.GUIDE, RemoteKeys.CHANNEL_DOWN, Gesture.SHORT) to RemoteAction.PREVIOUS_GROUP,
                ),
                accepted.mapping.overrides,
            )
            assertEquals(mapOf(KeyPress(184, Gesture.SHORT) to RemoteAction.NEXT_GROUP), accepted.mapping.global)
        }
    }

    @Test
    fun aStoredMappingDropsWhatTheGuardNowProtects() {
        // A mapping saved before the guard widened: restoring it must not throw from the constructor.
        val stored = document(
            overrides = """{"context": "browse", "key": 19, "gesture": "SHORT", "action": "GUIDE"},
                {"context": "live", "key": 166, "gesture": "SHORT", "action": "FAVORITES"}""",
            global = """{"key": 184, "gesture": "SHORT", "action": "SEARCH"}""",
        )

        val restored = assertIs<MappingImport.Accepted>(RemoteMappingFile.restore(stored))

        assertEquals(listOf(KeyBinding(RemoteContext.BROWSE, RemoteKeys.DPAD_UP, Gesture.SHORT)), restored.dropped)
        assertEquals(
            mapOf(KeyBinding(RemoteContext.LIVE, RemoteKeys.CHANNEL_UP, Gesture.SHORT) to RemoteAction.FAVORITES),
            restored.mapping.overrides,
        )
        assertEquals(mapOf(KeyPress(184, Gesture.SHORT) to RemoteAction.SEARCH), restored.mapping.global)
        assertEquals(RemoteAction.NAVIGATE, restored.mapping.actionFor(RemoteContext.BROWSE, RemoteKeys.DPAD_UP, Gesture.SHORT))
    }
}
