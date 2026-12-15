package de.yoxcu.stoandl.notification

import de.yoxcu.stoandl.notification.AppNamePlacement.HEADER
import de.yoxcu.stoandl.notification.AppNamePlacement.SMALL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** NeoChat's title split into the person and the conversation: a wrong split puts a bridge's tag in the
 *  watch's banner or a person's name where the room should be, which only shows on the wrist. */
class ChatTitleTest {
    @Test
    fun `NeoChat is known by its desktop entry or its name`() {
        assertTrue(isNeoChat("NeoChat", null))
        assertTrue(isNeoChat(" neochat ", null))
        assertTrue(isNeoChat("Whatever", "org.kde.neochat"))
        assertTrue(isNeoChat("Whatever", "org.kde.neochat.desktop"))
        assertFalse(isNeoChat("Element", "im.riot.Riot"))
        assertFalse(isNeoChat("Demo", null))
    }

    @Test
    fun `a push group message is the sender, then the room`() {
        assertEquals(ChatTitle("Bob", "Team"), neoChatTitle("Bob (Team)", fromPush = true))
        // A bridged sender: the last parenthesis is the room, the bridge's tag stays with the name.
        assertEquals(ChatTitle("Jasmin🩷 (WA)", "Sylt 2026"), neoChatTitle("Jasmin🩷 (WA) (Sylt 2026)", fromPush = true))
        assertEquals(ChatTitle("Eva Auer (WA)", "🌱Bubi&Mädi💚News🍄"), neoChatTitle("Eva Auer (WA) (🌱Bubi&Mädi💚News🍄)", fromPush = true))
        // A room whose name has its own parentheses is kept whole.
        assertEquals(ChatTitle("Bob", "Team (Berlin)"), neoChatTitle("Bob (Team (Berlin))", fromPush = true))
        // A room named like a bridge's tag, from a bridged sender.
        assertEquals(ChatTitle("Ann (WA)", "Signal"), neoChatTitle("Ann (WA) (Signal)", fromPush = true))
    }

    @Test
    fun `a push DM is the sender alone, a bridge's tag included`() {
        assertEquals(ChatTitle(null, "Carlotta"), neoChatTitle("Carlotta", fromPush = true))
        assertEquals(ChatTitle(null, "Carlotta (WA)"), neoChatTitle("Carlotta (WA)", fromPush = true))
        assertEquals(ChatTitle(null, "Max (Telegram)"), neoChatTitle("Max (Telegram)", fromPush = true))
        assertEquals(ChatTitle(null, "Lee (Google Messages)"), neoChatTitle("Lee (Google Messages)", fromPush = true))
    }

    @Test
    fun `a title that doesn't end in a whole parenthesis is not split`() {
        listOf("(Team)", "Bob(Team)", "Bob ()", "Bob ( )", "Bob (Team", "Bob Team)", "Bob (Team) ok", "Bob (a) b)")
            .forEach { assertEquals(ChatTitle(null, it), neoChatTitle(it, fromPush = true), it) }
    }

    @Test
    fun `a running NeoChat's title is the room and is never split`() {
        assertEquals(ChatTitle(null, "Team (Berlin)"), neoChatTitle("Team (Berlin)", fromPush = false))
        assertEquals(ChatTitle(null, "Sylt 2026"), neoChatTitle("Sylt 2026", fromPush = false))
    }

    @Test
    fun `on 4_48 the room is the banner and the person the title, on older firmware the room is the subtitle`() {
        val chat = neoChatTitle("Jasmin (WA) (Sylt 2026)", fromPush = true)
        val title = chat.person ?: "Jasmin (WA) (Sylt 2026)"
        val subtitle = chat.person?.let { chat.conversation }
        // The Time 2 on 4.48: the subtitle equal to the Sender is dropped, so the firmware puts the Sender (the
        // room) in the banner and the Title (the person) as the card's title.
        assertEquals(
            WatchFields("Jasmin (WA)", null, "NeoChat", "hi"),
            watchFields("NeoChat", title, subtitle, "hi", SMALL, bannerTitle = true, sender = chat.conversation, messagingOrEmail = true),
        )
        // Older firmware: the person, the room as the large subtitle, the app name small.
        assertEquals(
            WatchFields("Jasmin (WA)", "Sylt 2026", "NeoChat", "hi"),
            watchFields("NeoChat", title, subtitle, "hi", SMALL, bannerTitle = false, sender = chat.conversation, messagingOrEmail = true),
        )
        // Header: the AppName goes along, but a message's banner is the Sender on 4.48.
        assertEquals(
            WatchFields("Jasmin (WA)", null, null, "hi", header = "NeoChat"),
            watchFields("NeoChat", title, subtitle, "hi", HEADER, bannerTitle = true, sender = chat.conversation, messagingOrEmail = true),
        )
    }
}
