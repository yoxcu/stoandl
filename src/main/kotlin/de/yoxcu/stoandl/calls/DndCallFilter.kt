package de.yoxcu.stoandl.calls

import de.yoxcu.stoandl.contacts.ContactResolver
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.calls.SystemCallFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Whether a call may ring the watch while this device is in Do Not Disturb: `call.dnd_allow`, stoandl's
 * counterpart of a phone's "calls allowed in Do Not Disturb". libpebble3 asks it for each ringing call, and
 * only while the watch respects Do Not Disturb (its Respect Phone Do Not Disturb pref, or
 * `notification.respect_dnd` for a watch without watch prefs); a call it refuses isn't sent to the watch, and
 * a missed one still becomes a timeline pin.
 *
 * Outside Do Not Disturb every call rings. In it a call rings when an [allow] entry names it: an entry with
 * digits and phone punctuation only is a number, matched on its last digits ([ContactResolver.sameNumber];
 * a short number or caller, under nine digits, only on all of them);
 * any other entry is a contact's name, matched without case against the name [contacts] gives the number.
 * An app's call has no phone number ([appCaller]): there every entry is matched, without case, against the name
 * the app gives and the caller's ID (a Matrix ID), and never by digits, which a bridged ID may well contain.
 * The whole answer is bounded by [timeoutMs]: a slow one lets the call ring, as a phone would rather ring
 * than swallow a call. The contact lookup runs on [scope], since a file read doesn't stop for a cancel: the
 * bound holds, and a lookup cut short still loads the index for the next call.
 */
internal class DndCallFilter(
    private val isDnd: suspend () -> Boolean,
    private val allow: () -> List<String>,
    private val contacts: ContactResolver,
    private val scope: CoroutineScope,
    private val timeoutMs: Long = CHECK_TIMEOUT_MS,
    /** The caller's name ("" for none) when the number is an app call's ID ([CallArbiter.appCaller]), else null. */
    private val appCaller: (number: String) -> String? = { null },
) : SystemCallFilter {
    private val log = KotlinLogging.logger {}

    override suspend fun allowsCall(number: String): Boolean {
        val allowed = withTimeoutOrNull(timeoutMs) { !isDnd() || listed(number) }
        when (allowed) {
            null -> log.info { "Do Not Disturb check for a call took over $timeoutMs ms; letting it ring" }
            false -> log.info { "Call from $number doesn't ring the watch: Do Not Disturb, not in call.dnd_allow" }
            true -> {}
        }
        return allowed ?: true
    }

    private suspend fun listed(number: String): Boolean {
        val entries = allow().map { it.trim() }.filter { it.isNotEmpty() }
        appCaller(number)?.let { name ->
            val ids = listOf(name, number).map { it.trim() }.filter { it.isNotEmpty() }
            return entries.any { e -> ids.any { it.equals(e, ignoreCase = true) } }
        }
        if (entries.any { isNumber(it) && ContactResolver.sameNumber(it, number, shortIsSuffix = false) }) return true
        val names = entries.filterNot(::isNumber)
        if (names.isEmpty()) return false
        // The first lookup can read every vCard.
        val lookup = scope.async(Dispatchers.IO) { runCatching { contacts.resolve(number) }.getOrNull() }
        val name = lookup.await()?.trim() ?: return false
        return names.any { it.equals(name, ignoreCase = true) }
    }

    private companion object {
        const val CHECK_TIMEOUT_MS = 500L

        /** A number as people write one: digits, with `+`, spaces, dashes, dots, slashes or brackets. */
        fun isNumber(entry: String): Boolean =
            entry.any(Char::isDigit) && entry.all { it.isDigit() || it in "+ -./()" }
    }
}
