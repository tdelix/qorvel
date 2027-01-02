package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.db.DayProgrammes
import io.github.zimbrel.qorvel.core.db.GuideDay
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** What every channel shows on the days it is asked for, of [all]; each of these is told [onRead]. */
internal fun programmesAmong(all: List<ListedProgramme>, onRead: (GuideDay) -> Unit = {}): (Channel, Flow<GuideDay>) -> Flow<DayProgrammes> = { _, days ->
    days.map { day -> onRead(day); DayProgrammes(day, all.filter { it.stop > day.start && it.start < day.end }) }
}

internal val noProgrammes = programmesAmong(emptyList())
