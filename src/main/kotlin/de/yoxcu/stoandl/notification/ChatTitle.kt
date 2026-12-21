package de.yoxcu.stoandl.notification

import de.yoxcu.stoandl.dbus.IncomingNotification

/**
 * Who wrote a chat app's desktop notification and in which conversation, for the watch's message layout.
 * [conversation] goes in the Sender attribute: the banner on a Pebble Time 2 from PebbleOS 4.48 (the firmware
 * lays an item with a Sender out as a message), and what the watch's history groups by from 4.39. [person],
 * when the desktop title names one apart from the conversation, is the card's title, with the conversation as
 * its subtitle on firmware without the banner; null when the title is the conversation itself (a DM, a room).
 */
data class ChatTitle(val person: String?, val conversation: String)

/** NeoChat, KDE's Matrix client: its `desktop-entry` hint or portal app id, else its app name. */
internal fun isNeoChat(appName: String, appId: String?): Boolean =
    appId?.removeSuffix(".desktop") == NEOCHAT_APP_ID || appName.trim().equals("NeoChat", ignoreCase = true)

/** NeoChat's notification for a call that rings now (its missed calls have another category). */
internal fun isNeoChatRing(n: IncomingNotification): Boolean =
    isNeoChat(n.appName, n.appId) && n.category == "call.incoming"

private const val NEOCHAT_APP_ID = "org.kde.neochat"

/**
 * The conversation of a NeoChat notification titled [summary]. NeoChat titles a message two ways
 * (`postNotification` and `postPushNotification`, `src/app/notificationsmanager.cpp`): while it runs, with
 * the room's name, a group's body being "Member: text", and a default action (Open NeoChat in this room); from
 * a push ([fromPush]: no default action), `"%1 (%2)"`, the sender and then the room, in a group, and the
 * sender alone in a DM. A DM's title ends in a parenthesis too when the sender's name does, as a bridge's
 * puppets' names do ("Carlotta (WA)"), so a single trailing one that is a bridge's tag ([BRIDGE_TAGS]) is part
 * of a DM's name, and in "Jasmin (WA) (Sylt 2026)" the last one is the room. A sender whose own name ends in
 * another parenthesis ("Anna (work)") reads as a group message from Anna in "work": both still show.
 */
internal fun neoChatTitle(summary: String, fromPush: Boolean): ChatTitle {
    val whole = ChatTitle(null, summary)
    if (!fromPush) return whole
    val (person, room) = splitTrailingParenthesis(summary) ?: return whole
    if (room.lowercase() in BRIDGE_TAGS && splitTrailingParenthesis(person) == null) return whole
    return ChatTitle(person, room)
}

/** "Name (Room)" as ("Name", "Room"): the last parenthesis that closes the text, nested ones kept whole, with a
 *  space before it and text on both sides. Null when [text] doesn't end that way. */
private fun splitTrailingParenthesis(text: String): Pair<String, String>? {
    val t = text.trimEnd()
    if (!t.endsWith(')')) return null
    var depth = 0
    for (i in t.indices.reversed()) {
        when (t[i]) {
            ')' -> depth++
            '(' -> if (--depth == 0) {
                if (i == 0 || !t[i - 1].isWhitespace()) return null
                val person = t.substring(0, i).trim()
                val room = t.substring(i + 1, t.length - 1).trim()
                return if (person.isEmpty() || room.isEmpty()) null else person to room
            }
        }
    }
    return null
}

/**
 * The tags Matrix bridges put after a puppet's name by default (mautrix-whatsapp's "(WA)", mautrix-signal's
 * "(Signal)", mautrix-telegram's "(Telegram)", …), lowercase: a DM with a bridged contact is titled with it.
 */
internal val BRIDGE_TAGS: Set<String> = setOf(
    "wa", "whatsapp", "signal", "telegram", "fb", "facebook", "messenger", "ig", "instagram", "gm",
    "google messages", "google chat", "gchat", "slack", "discord", "linkedin", "twitter", "x", "imessage",
    "sms", "irc", "bluesky",
)
