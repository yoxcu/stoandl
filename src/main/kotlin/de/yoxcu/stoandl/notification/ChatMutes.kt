package de.yoxcu.stoandl.notification

import de.yoxcu.stoandl.util.LenientJson
import de.yoxcu.stoandl.util.writeTextAtomic
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.Serializable
import java.io.File
import java.security.MessageDigest
import kotlin.time.Clock
import kotlin.time.Instant

private val log = KotlinLogging.logger {}

/** One conversation: the app's policy name (`NotifRequest.appName`) and the chat's name in it, both exact, so
 *  a room called like another app's, or a room called nearly the same, is a different one. */
@Serializable
data class ChatKey(val app: String, val chat: String) {
    /** A short name for it that survives a restart, for `UnmuteChat`. */
    val id: String
        get() = MessageDigest.getInstance("SHA-256").digest("$app\u0000$chat".encodeToByteArray())
            .take(6).joinToString("") { "%02x".format(it) }
}

@Serializable
private data class SavedChatMute(val app: String, val chat: String, val untilMs: Long)

/**
 * Single conversations muted for a while, from the wrist's "Mute <chat>" action. Like [GlobalMute] they are
 * stoandl's own and always temporary, so they apply whatever `notification.per_app` says and never touch an
 * app's own mute. Kept in [file] (0600: it names people) across a restart; a mute ends by the wall clock, and
 * an ended one leaves the file with the next change.
 */
class ChatMutes(
    private val file: File,
    private val clock: () -> Instant = { Clock.System.now() },
) {
    @Volatile private var mutes: Map<ChatKey, Instant> = load()

    private fun load(): Map<ChatKey, Instant> = try {
        if (!file.isFile) emptyMap()
        else LenientJson.decodeFromString<List<SavedChatMute>>(file.readText())
            .associate { ChatKey(it.app, it.chat) to Instant.fromEpochMilliseconds(it.untilMs) }.live()
    } catch (e: Exception) {
        log.warn { "Muted chats in $file unreadable (${e.message}); starting without them" }
        emptyMap()
    }

    /** When [chat]'s mute ends, or null while it isn't muted. */
    fun mutedUntil(chat: ChatKey): Instant? = mutes[chat]?.takeIf { it > clock() }

    /** Throws when it can't be stored: nothing is muted then. */
    @Synchronized
    fun mute(chat: ChatKey, until: Instant) = persist(mutes.live() + (chat to until))

    /** `ListChatMutes`: `key \t app \t chat \t until (epoch seconds)`, the one that ends first on top. */
    fun list(): List<String> = mutes.live().entries.sortedBy { it.value }.map { (chat, until) ->
        listOf(chat.id, chat.app.oneLine(), chat.chat.oneLine(), "${until.epochSeconds}").joinToString("\t")
    }

    /** `UnmuteChat`: [query] is a [ChatKey.id] or, for a hand at the CLI, the chat's name in any case. */
    @Synchronized
    fun unmute(query: String): String {
        val live = mutes.live()
        val q = query.trim()
        val hits = live.keys.filter { it.id == q }.ifEmpty { live.keys.filter { it.chat.oneLine().equals(q, ignoreCase = true) } }
        return when (hits.size) {
            0 -> "error:No muted chat '$q'"
            1 -> try {
                persist(live - hits.single())
                log.info { "Chat unmuted (${hits.single().app})" }
                "ok:Unmuted ${hits.single().chat.oneLine()}"
            } catch (e: Exception) {
                log.warn(e) { "Could not unmute a chat" }
                "error:${e.message ?: "failed"}"
            }
            else -> "error:'$q' is muted in ${hits.joinToString(" and ") { it.app }}; use the key from stoandl notif chats"
        }
    }

    private fun Map<ChatKey, Instant>.live(): Map<ChatKey, Instant> = clock().let { now -> filterValues { it > now } }

    /** The file is written before the change shows, so a failed write changes nothing. */
    private fun persist(next: Map<ChatKey, Instant>) {
        file.absoluteFile.parentFile.mkdirs()
        file.writeTextAtomic(
            LenientJson.encodeToString(next.map { (c, until) -> SavedChatMute(c.app, c.chat, until.toEpochMilliseconds()) }),
            ownerOnly = true,
        )
        mutes = next
    }

    private fun String.oneLine() = replace(Regex("[\\t\\r\\n]+"), " ")
}
