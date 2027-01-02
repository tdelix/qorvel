package io.github.zimbrel.qorvel.ui.search

import io.github.zimbrel.qorvel.core.device.SearchHistory
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Last searches kept in memory, [asked] being what the screen did with them. */
internal class SampleSearches(vararg texts: String) {
    val kept = MutableStateFlow(texts.toList())
    val asked = CopyOnWriteArrayList<String>()
    val history = SearchHistory(
        kept,
        add = { text -> asked += "add $text"; kept.update { listOf(text) + (it - text) } },
        remove = { text -> asked += "remove $text"; kept.update { it - text } },
        clear = { asked += "clear"; kept.value = emptyList() },
    )
}
