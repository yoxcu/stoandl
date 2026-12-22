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

/**
 * The conversation a desktop notification belongs to, for "Mute <chat>", or null when it isn't a chat message.
 * NeoChat's is in its title ([neoChatTitle], given as [chat]); any other app's is the title of a notification
 * that takes a reply ([takesReply]: `inline-reply`, which only a message has), whatever the server can do with
 * it. Spacebar words its title, also of a sender nobody can reply to, so that one is read out of it.
 */
internal fun desktopChat(n: IncomingNotification, chat: ChatTitle?, takesReply: Boolean): String? = when {
    chat != null -> chat.conversation
    isSpacebar(n.appName, n.appId) -> spacebarSender(n.summary)
    takesReply -> n.summary
    else -> null
}

/** Spacebar, Plasma Mobile's SMS app. Its daemon posts without a `desktop-entry` hint, as "Spacebar". */
private fun isSpacebar(appName: String, appId: String?): Boolean =
    appId?.startsWith("org.kde.spacebar") == true || appName.trim().equals("Spacebar", ignoreCase = true)

/**
 * Who an SMS is from, out of Spacebar's title: the contact's name or the number in "Message from %1"
 * (`ChannelLogger::createNotification`), in whichever language it runs. Null for its other titles: "New message"
 * (it hides who wrote), "Message not sent". A group's messages name their writer only, never the group.
 */
internal fun spacebarSender(summary: String): String? = SPACEBAR_TITLES.firstNotNullOfOrNull { (before, after) ->
    summary.takeIf { it.length > before.length + after.length && it.startsWith(before) && it.endsWith(after) }
        ?.let { it.substring(before.length, it.length - after.length).trim() }?.takeIf { it.isNotEmpty() }
}

/** Spacebar's translations of "Message from %1" (its `po` files, 2026-12), split at the name. */
private val SPACEBAR_TITLES: List<Pair<String, String>> = listOf(
    "Message from %1", "%1 ismarıcı", "%1 kişisinden ileti", "%1 üzenete", "%1 तः सन्देशः", "%1 से सन्देश है",
    "%1 ਤੋਂ ਸੁਨੇਹਾ", "%1(e)ren mezua", "%1의 메시지", "Bericht van %1", "Meddelande från %1", "Melding frå %1",
    "Mensagem de %1", "Mensaje de %1", "Mensaxe desde %1", "Mesaj de la %1", "Mesaĝo de %1", "Message de %1",
    "Message ex  %1: ", "Messaggio da %1", "Missatge de %1", "Nachricht von %1", "Poruka od %1",
    "Sporočilo od %1", "Správa od %1", "Viesti henkilöltä %1", "Wiadomość od %1", "Zpráva od %1",
    "Žinutė nuo %1", "Повідомлення від %1", "Порука од %1", "Сообщение от %1", "הודעה מאת %1", "رسالة من %1",
    "შეტყობინება %1-სგან", "來自 %1 的簡訊", "来自 %1 的消息",
).map { it.substringBefore("%1") to it.substringAfter("%1") }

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
