package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

/**
 * The [groups] of every source that the profile in use may be shown, those of the one whose list shows first: for what is said of a channel that plays, or is to, wherever it is. The sources
 * [awaited] have their list still to come, or about to be made again; null where nothing is read.
 */
class KnownGroups(val groups: List<LiveGroup>, private val awaited: Set<String>?) {
    /** The line of [channel], by the quality that leads it now. */
    fun lineOf(channel: Channel): Channel? = groups.firstNotNullOfOrNull { group -> group.channels.firstOrNull { it.has(channel) }?.channel }

    /** Whether [channel] shows nowhere, but may once all the lists are there. */
    fun awaits(channel: Channel): Boolean = (awaited == null || channel.sourceId in awaited) && !groups.show(channel)
}

/** Those of [data], [shown] being the groups of the list that shows: these alone where there is one list of all the sources. */
@Composable
fun knownGroups(data: AppData, shown: List<LiveGroup>): KnownGroups {
    val alone = remember(shown) { KnownGroups(shown, awaited = if (data.isListPerSource) null else emptySet()) }
    return if (data.isListPerSource) remember(data) { data.groupsOfAll() }.collectAsState(null).value ?: alone else alone
}

/** Once [shown] is drawn, the lists of the other sources are read too: nothing of theirs is to hold back the first one. Null as long as there is nothing to show. */
@Composable
fun OtherListsOnceShown(data: AppData, shown: List<LiveGroup>?) {
    if (shown != null) LaunchedEffect(data) {
        withFrameNanos { }
        data.whileOtherListsAreRead()
    }
}

/** The list that has [channel], or would, is read without waiting for that of another source, [shown], to be drawn: what opens waits for it. */
@Composable
fun ListOfChannelAsked(data: AppData, channel: Channel, shown: List<LiveGroup>) {
    if (channel.sourceId != shown.sourceId()) LaunchedEffect(data) { data.whileOtherListsAreRead() }
}

/** What the TV opens on by itself: [channel], null for the first one of the list. */
class FirstLine(val channel: Channel?)

/**
 * The last of the channels [watched] that the profile in use is still shown, once the list of its source is [shown]: that source is chosen for it. Null as long as it is not, and while it may be in
 * a list that is still to come, for [LIST_AWAITED_FOR] at most: the one watched before it is then looked for, wherever it is.
 */
@Composable
fun firstLine(data: AppData, known: KnownGroups, shown: List<LiveGroup>, watched: List<Channel>): FirstLine? {
    // By source: those whose list did not come, then those that were chosen in vain.
    var late by remember(watched) { mutableStateOf(emptySet<String>()) }
    var refused by remember(watched) { mutableStateOf(emptySet<String>()) }
    for (last in watched) {
        val line = known.lineOf(last)
        if (line == null) {
            if (last.sourceId in late || !known.awaits(last)) continue
            ListOfChannelAsked(data, last, shown)
            LaunchedEffect(last.sourceId) {
                delay(LIST_AWAITED_FOR)
                late += last.sourceId
            }
            return null
        }
        if (!data.isListPerSource || shown.show(line)) return FirstLine(line)
        // It may no longer be shown by then: the list opens as it is.
        if (line.sourceId in refused) return FirstLine(null)
        LaunchedEffect(line.sourceId) {
            if (data.chooseSource(line.sourceId).await() == SettingEnd.DONE) delay(LIST_AWAITED_FOR)
            refused += line.sourceId
        }
        return null
    }
    return FirstLine(null)
}

/** Whether what is waited for, [what], was so for long enough. */
@Composable
fun isTooLate(what: Any): Boolean {
    var isLate by remember(what) { mutableStateOf(false) }
    LaunchedEffect(what) {
        delay(LIST_AWAITED_FOR)
        isLate = true
    }
    return isLate
}

private val LIST_AWAITED_FOR = 3.seconds
