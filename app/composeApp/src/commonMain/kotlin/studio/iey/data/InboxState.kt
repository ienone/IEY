package studio.iey.data

import androidx.compose.runtime.*
import kotlin.time.Clock
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal interface InboxReadStore {
    suspend fun readReceipts(owner: ULong): Map<String, Long>
    suspend fun saveReceipts(owner: ULong, marks: Map<String, Long>)
}

internal const val InboxRefreshMs = 45_000L

internal class MessagePage {
    var letters by mutableStateOf(emptyList<Letter>())
    var more by mutableStateOf(false)
    var fetched: TimeMark? = null
    val freshForMs get() = fetched?.let { InboxRefreshMs - it.elapsedNow().inWholeMilliseconds } ?: 0L
}

internal class InboxState {
    private val pages = linkedMapOf<String, MessagePage>()
    var counts by mutableStateOf(emptyMap<InboxSection, Int>())
        private set
    var marks by mutableStateOf(emptyMap<String, Long>())
        private set
    var ready by mutableStateOf(false)
        private set
    private val privateTab = InboxSection.Private
    val hasHidden get() = marks.keys.any { it.startsWith("hidden/") }
    val hasReceipts get() = marks.keys.any { it.startsWith("read/") } || "all" in marks

    fun restore(saved: Map<String, Long>) {
        marks = saved
        ready = true
    }

    fun page(key: String): MessagePage {
        val page = pages.remove(key) ?: MessagePage()
        pages[key] = page
        if (pages.size > 14) pages.remove(pages.keys.first { it.startsWith("chat/") })
        return page
    }

    private fun applyReceipt(state: ReadState) {
        for ((tab, number) in state.counts) {
            if (number > (counts[tab] ?: 0)) pages[tab.name]?.fetched = null
        }
        marks = state.marks
        counts = state.counts
    }

    fun updateCounts(raw: Map<InboxSection, Int>) = applyReceipt(received(raw))

    fun unread(letter: Letter): Int {
        val id = letter.sender?.id ?: return letter.unread
        val seen = maxOf(marks["all"] ?: -1, marks["read/$id"] ?: -1)
        return if (letter.time <= seen) 0 else letter.unread.coerceAtLeast(0)
    }

    fun hidden(letter: Letter) = (marks["hidden/${letter.sender?.id}"] ?: -1) >= letter.time
    fun unhide() { marks = marks.filterKeys { !it.startsWith("hidden/") } }

    fun readContact(id: ULong, through: Long, hide: Boolean = false) {
        val latest = pages[privateTab.name]?.letters?.firstOrNull { it.sender?.id == id }
        applyReceipt(readThrough(id, through, hide, latest))
    }

    fun readConversation(peer: Correspondent, last: Letter) {
        readContact(peer.id, last.time)
        val contacts = pages[privateTab.name] ?: return
        val current = contacts.letters.firstOrNull { it.sender?.id == peer.id }
        if (current != null && current.time >= last.time) return
        contacts.letters = (contacts.letters.filterNot { it.sender?.id == peer.id } + last.copy(sender = peer, unread = 0))
            .sortedByDescending { it.time }
    }

    fun readTab(tab: InboxSection) = applyReceipt(acknowledged(tab, null))

    fun readAll(now: Long = Clock.System.now().toEpochMilliseconds()) = applyReceipt(acknowledged(null, now))

    fun fetched(tab: InboxSection, incoming: List<Letter>, older: Boolean, more: Boolean) {
        val page = page(tab.name)
        val keepOlder = tab == privateTab && !older && more && page.letters.size > incoming.size
        page.letters = when {
            keepOlder -> (incoming + page.letters).distinctBy { it.sender?.id }
            older && tab == privateTab -> (page.letters + incoming).distinctBy { it.sender?.id }
            older -> (page.letters + incoming).distinct()
            else -> incoming
        }
        if (!keepOlder) page.more = more
        page.fetched = TimeSource.Monotonic.markNow()
        if (tab == privateTab) counts = counts + (privateTab to page.letters.sumOf(::unread)) else readTab(tab)
    }
}

internal data class ReadState(val marks: Map<String, Long>, val counts: Map<InboxSection, Int>)
internal expect fun InboxState.received(raw: Map<InboxSection, Int>): ReadState
internal expect fun InboxState.readThrough(id: ULong, through: Long, hide: Boolean, latest: Letter?): ReadState
internal expect fun InboxState.acknowledged(tab: InboxSection?, allAt: Long?): ReadState
