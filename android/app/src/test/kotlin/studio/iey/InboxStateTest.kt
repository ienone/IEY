package studio.iey

import kotlin.test.*
import studio.iey.data.*

class InboxStateTest {
    private val direct = InboxSection.Private
    private val first = Letter(Correspondent(1u, "甲"), "a", 100, 2)
    private val second = Letter(Correspondent(2u, "乙"), "b", 110, 1)

    @Test
    fun staleContactsStayReadAndNewLettersReappear() {
        val inbox = InboxState()
        val contacts = listOf(first, second)
        inbox.fetched(direct, contacts, false, false)
        inbox.readContact(1u, first.time, hide = true)
        assertEquals(1, inbox.counts[direct])
        assertTrue(inbox.hidden(first))
        val restored = InboxState().apply { restore(inbox.marks) }
        restored.fetched(direct, contacts, false, false)
        assertEquals(1, restored.counts[direct])
        val next = first.copy(time = 120, unread = 1)
        restored.fetched(direct, listOf(next, second), false, false)
        assertEquals(2, restored.counts[direct])
        assertFalse(restored.hidden(next))
        restored.readConversation(checkNotNull(second.sender), second.copy(text = "新消息", time = 130))
        assertEquals("新消息", restored.page(direct.name).letters.first().text)
        assertEquals(1, restored.counts[direct])
    }

    @Test
    fun readAllSuppressesStaleTotalsAndReleasesAfterServerAcknowledges() {
        val inbox = InboxState()
        val counts = mapOf(direct to 3, InboxSection.Notices to 4)
        inbox.updateCounts(counts)
        inbox.readAll(115)
        inbox.updateCounts(counts)
        inbox.fetched(direct, listOf(first, second), false, false)
        assertEquals(0, inbox.counts.values.sum())
        inbox.updateCounts(mapOf(InboxSection.Notices to 5))
        assertEquals(1, inbox.counts[InboxSection.Notices])
        inbox.updateCounts(mapOf(InboxSection.Notices to 0))
        inbox.updateCounts(mapOf(InboxSection.Notices to 2))
        assertEquals(2, inbox.counts[InboxSection.Notices])
        assertEquals(1, inbox.unread(second.copy(time = 116)))
    }
}
