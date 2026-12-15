package de.yoxcu.stoandl.calls

import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.chat.Chat
import io.rebble.libpebblecommon.chat.ChatAvailability
import io.rebble.libpebblecommon.database.entity.ChatContact
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/**
 * The Send Text app's D-Bus surface (`ListChatFavourites`, `AddChatFavourite`, `RemoveChatFavourite`,
 * `MoveChatFavourite`, `ChatStatus`, `SendChat`) over libpebble3's [Chat]: the favourites are its table, which it
 * syncs to the watch's contacts, and [ChatStatus] is its availability, which [ModemChatPlatform] drives.
 *
 * libpebble3 writes a favourite change in the background, so each change waits (up to [settle]) until the list
 * shows it: a client that reads the list right after its call sees its change.
 */
internal class ChatControl(
    private val chat: () -> Chat?,
    /** `chat.enabled` as the daemon started with it (restart-scoped). */
    private val enabled: Boolean,
    private val settle: Duration = 2.seconds,
) {
    private val log = KotlinLogging.logger {}

    /** `off:`, `ready:`, `unsupported:<why>`, `needs-permission:<why>` or `notready:` before libPebble is up. */
    fun status(): String {
        if (!enabled) return "off:chat.enabled is off"
        val c = chat() ?: return NOT_READY
        return when (c.chatAvailability.value) {
            ChatAvailability.Ready -> "ready:"
            ChatAvailability.NeedsPermission -> "needs-permission:polkit refused sending an SMS through ModemManager"
            else -> "unsupported:no enabled modem that can send SMS"
        }
    }

    /** `id \t name \t number`, in the watch's order. */
    fun list(): List<String> {
        val c = chat() ?: return emptyList()
        return favourites(c).map { "${it.id}\t${it.name}\t${it.number}" }
    }

    fun add(name: String, number: String): String {
        val c = chat() ?: return NOT_READY
        val n = number.trim()
        if (!isPhoneNumber(n)) return "error:not a phone number: '$number'"
        if (name.any { it == '\t' || it == '\n' || it == '\r' }) return "error:the name can't hold a tab or line break"
        val label = name.trim().ifEmpty { n }
        val before = favourites(c).count { it.name == label && it.number == n }
        c.addChatFavourite(label, n)
        settled(c) { list -> list.count { it.name == label && it.number == n } > before }
        log.info { "Chat favourite added: $label" }
        return "ok:Added $label"
    }

    fun remove(id: String): String {
        val c = chat() ?: return NOT_READY
        val entry = find(c, id) ?: return "notfound:no favourite $id"
        c.removeChatFavourite(entry.id)
        settled(c) { list -> list.none { it.id == entry.id } }
        log.info { "Chat favourite removed: ${entry.name}" }
        return "ok:Removed ${entry.name}"
    }

    /** Moves favourite [id] to [position] (0 = first; clamped to the list). */
    fun move(id: String, position: Int): String {
        val c = chat() ?: return NOT_READY
        val list = favourites(c)
        val entry = list.firstOrNull { it.id.toString() == id } ?: return "notfound:no favourite $id"
        val order = moved(list.map { it.id }, entry.id, position)
        c.reorderChatFavourites(order)
        settled(c) { now -> now.map { it.id } == order }
        return "ok:Moved ${entry.name} to ${order.indexOf(entry.id) + 1}"
    }

    /** Sends [text] to [number] now, as the watch's app would: `ok:`, `error:` or `notready:` unless ready. */
    fun send(number: String, text: String): String {
        if (!enabled) return "notready:chat.enabled is off"
        val c = chat() ?: return NOT_READY
        if (c.chatAvailability.value != ChatAvailability.Ready) return "notready:" + status().substringAfter(':')
        if (!isPhoneNumber(number.trim())) return "error:not a phone number: '$number'"
        if (text.isBlank()) return "error:nothing to send"
        return if (runBlocking { c.sendChatMessage(number.trim(), text) }) "ok:Sent" else "error:the modem didn't send it (see the log)"
    }

    private fun favourites(c: Chat): List<ChatContact> = runBlocking { c.chatFavourites.first() }

    private fun find(c: Chat, id: String): ChatContact? = favourites(c).firstOrNull { it.id.toString() == id }

    private fun settled(c: Chat, done: (List<ChatContact>) -> Boolean) {
        runBlocking { withTimeoutOrNull(settle) { c.chatFavourites.first(done) } }
    }

    internal companion object {
        private const val NOT_READY = "notready:libPebble not ready"

        /** [ids] with [id] moved to [position], clamped to the list. */
        fun moved(ids: List<Uuid>, id: Uuid, position: Int): List<Uuid> {
            val rest = ids - id
            return rest.toMutableList().apply { add(position.coerceIn(0, rest.size), id) }
        }

        /** What a phone number may hold besides its digits and leading `+`: kept as written in a favourite (the
         *  watch shows it), dropped by [smsNumber]. */
        private const val SEPARATORS = " -()./"

        /** Digits with an optional leading `+` and the usual separators, at least one digit. */
        fun isPhoneNumber(s: String): Boolean =
            s.any(Char::isDigit) && s.withIndex().all { (i, ch) -> ch.isDigit() || ch in SEPARATORS || (ch == '+' && i == 0) }

        /** [s] as a message's destination: without the separators, which ModemManager would encode as digits of
         *  the address (`+49 170 123-4567` → `+491701234567`). */
        fun smsNumber(s: String): String = s.trim().filterNot { it in SEPARATORS }
    }
}
