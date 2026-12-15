package de.yoxcu.stoandl.calls

import io.rebble.libpebblecommon.chat.Chat
import io.rebble.libpebblecommon.chat.ChatAvailability
import io.rebble.libpebblecommon.chat.ChatPhoneNumber
import io.rebble.libpebblecommon.chat.ChatShortcutTask
import io.rebble.libpebblecommon.database.entity.ChatContact
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/** The Send Text D-Bus surface over libpebble3's Chat: its records, the order a move builds, what it refuses. */
class ChatControlTest {
    /** libpebble3's favourites table, written at once (the real one writes in the background). */
    private class FakeChat : Chat {
        override val chatAvailability = MutableStateFlow(ChatAvailability.Ready)
        override val chatFavourites = MutableStateFlow<List<ChatContact>>(emptyList())
        val sent = mutableListOf<Pair<String, String>>()

        override fun addChatFavourite(name: String, number: String) {
            chatFavourites.value += ChatContact(Uuid.random(), name, number, chatFavourites.value.size)
        }
        override fun removeChatFavourite(id: Uuid) {
            chatFavourites.value = chatFavourites.value.filter { it.id != id }
        }
        override fun reorderChatFavourites(ids: List<Uuid>) {
            val byId = chatFavourites.value.associateBy { it.id }
            chatFavourites.value = ids.mapIndexed { i, id -> byId.getValue(id).copy(position = i) }
        }
        override suspend fun sendChatMessage(number: String, text: String): Boolean {
            sent += number to text
            return true
        }
        override suspend fun chatPhoneNumbers(contactLookupKey: String): List<ChatPhoneNumber> = emptyList()
        override suspend fun testChatShortcut(): Boolean = false
        override fun takeChatShortcutTask(): ChatShortcutTask? = null
        override fun reportChatShortcutResult(taskId: String, success: Boolean, shortcutVersion: Int, conversations: List<String>, messages: List<String>) {}
    }

    private val chat = FakeChat()
    private val control = ChatControl({ chat }, enabled = true)

    private fun names() = control.list().map { it.split('\t')[1] }
    private fun id(name: String) = control.list().map { it.split('\t') }.first { it[1] == name }[0]

    @Test
    fun `favourites are id, name and number records in the watch's order, and a move reorders them`() {
        assertTrue(control.add("Alice", "+49 170 1234567").startsWith("ok:"))
        assertTrue(control.add("", "0170 7654321").startsWith("ok:"), "the number names it")
        assertTrue(control.add("Bob", "112").startsWith("ok:"))
        assertEquals(listOf("Alice", "0170 7654321", "Bob"), names())
        assertEquals(listOf(id("Alice"), "Alice", "+49 170 1234567"), control.list().first().split('\t'))

        assertTrue(control.move(id("Bob"), 0).startsWith("ok:"))
        assertEquals(listOf("Bob", "Alice", "0170 7654321"), names())
        assertTrue(control.move(id("Bob"), 99).startsWith("ok:"), "clamped to the end")
        assertEquals(listOf("Alice", "0170 7654321", "Bob"), names())

        assertTrue(control.remove(id("Alice")).startsWith("ok:"))
        assertEquals(listOf("0170 7654321", "Bob"), names())
        assertTrue(control.remove(Uuid.random().toString()).startsWith("notfound:"))
    }

    @Test
    fun `a number needs digits and only phone separators, a name no tab`() {
        assertTrue(control.add("Alice", "call me").startsWith("error:"))
        assertTrue(control.add("Alice", "49+170").startsWith("error:"))
        assertTrue(control.add("Al\tice", "112").startsWith("error:"))
        assertTrue(ChatControl.isPhoneNumber("+49 (170) 123-45.67"))
        assertFalse(ChatControl.isPhoneNumber("+"))
    }

    @Test
    fun `a message goes to the number without its separators`() {
        assertEquals("+491701234567", ChatControl.smsNumber(" +49 170 123-4567 "))
        assertEquals("+491701234567", ChatControl.smsNumber("+49 (170) 123.45/67"))
        assertEquals("112", ChatControl.smsNumber("112"))
    }

    @Test
    fun `status names the availability, and a send is refused unless enabled and ready`() {
        assertEquals("ready:", control.status())
        assertEquals("ok:Sent", control.send("+491701234567", "On the way!"))

        chat.chatAvailability.value = ChatAvailability.Unsupported
        assertTrue(control.status().startsWith("unsupported:"))
        assertTrue(control.send("+491701234567", "Ready?").startsWith("notready:"))
        chat.chatAvailability.value = ChatAvailability.NeedsPermission
        assertTrue(control.status().startsWith("needs-permission:"))
        assertEquals(1, chat.sent.size)

        val off = ChatControl({ chat }, enabled = false)
        chat.chatAvailability.value = ChatAvailability.Ready
        assertTrue(off.status().startsWith("off:"))
        assertTrue(off.send("+491701234567", "Ready?").startsWith("notready:"))
        assertEquals(1, chat.sent.size)
    }

    @Test
    fun `a move puts the favourite at the position among the others`() {
        val (a, b, c) = List(3) { Uuid.random() }
        assertEquals(listOf(b, a, c), ChatControl.moved(listOf(a, b, c), b, 0))
        assertEquals(listOf(b, c, a), ChatControl.moved(listOf(a, b, c), a, 2))
        assertEquals(listOf(a, c, b), ChatControl.moved(listOf(a, b, c), b, -1 + 3))
    }
}
