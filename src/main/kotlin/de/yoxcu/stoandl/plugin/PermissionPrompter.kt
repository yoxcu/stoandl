@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.plugin

import de.yoxcu.stoandl.notification.AppNamePlacement
import de.yoxcu.stoandl.notification.watchFields
import de.yoxcu.stoandl.notification.watchText
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.SystemAppIDs
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.connection.endpointmanager.timeline.CustomTimelineActionHandler
import io.rebble.libpebblecommon.database.entity.buildTimelineNotification
import io.rebble.libpebblecommon.database.entity.LockerAppPermission
import io.rebble.libpebblecommon.packets.blobdb.TimelineActionType
import io.rebble.libpebblecommon.permissions.AppPermissionStatus
import io.rebble.libpebblecommon.permissions.PermissionStatus
import io.rebble.libpebblecommon.packets.blobdb.TimelineAttribute
import io.rebble.libpebblecommon.packets.blobdb.TimelineIcon
import io.rebble.libpebblecommon.services.blobdb.TimelineActionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import org.freedesktop.dbus.types.UInt32
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid

private val log = KotlinLogging.logger {}

/** Allow / Deny on a desktop prompt (action keys). */
private const val ALLOW = "allow"
private const val DENY = "deny"

/** How long a prompt stays up at least once posted, though its app stopped: a background app may run for a second. */
internal val PROMPT_LIFETIME = 5.minutes

/** What the watch shows of a request (TimelineAttribute.Body): longer lists end in [watchPromptBody]'s count. */
private val WATCH_BODY_BYTES = TimelineAttribute.Body.maxLength

/**
 * Asks the user when an app wants a permission (plugins on): one prompt per app, listing what it asks for,
 * with Allow and Deny on the watch (a direct notification with per-item handlers) and on the desktop (a
 * notification the monitor doesn't bridge). Either answer decides the listed requests still undecided; answering in the
 * GUI or CLI instead, or putting it off there, retracts both prompts. Until answered, the app is refused (libpebble3 AppPermissions).
 *
 * A prompt follows the running apps' requests ([LibPebble.activePermissionRequests]), but an app that stops
 * with its requests still waiting keeps it until [PROMPT_LIFETIME] after it was posted (on the wall clock, via
 * [waitUntil]), as upstream's PermissionRequestNotifier does. A request the app adds re-posts it; one answered
 * of several doesn't. Once the app no longer runs, [openRequests] says which listed requests are still open: one
 * put off (`later`), decided, or allowed by the policy now takes the prompt down at once.
 */
class PermissionPrompter(
    private val scope: CoroutineScope,
    private val libPebble: LibPebble,
    private val permissionRows: Flow<List<LockerAppPermission>>,
    private val appName: (Uuid) -> String?,
    private val allowed: () -> Boolean,
    private val appNamePlacement: () -> AppNamePlacement,
    private val desktopPrompt: (summary: String, body: String, actions: List<Pair<String, String>>, onAction: (String) -> Unit) -> UInt32,
    private val closeDesktop: (UInt32) -> Unit,
    private val waitUntil: suspend (deadlineMs: Long) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Prompt(val keys: Set<String>, val postedAtMs: Long, val watchItem: Uuid?, val desktopId: UInt32?) {
        /** Takes the prompt down once its app stopped; only touched holding [prompts]. */
        var retraction: Job? = null
    }

    private val prompts = HashMap<Uuid, Prompt>()

    fun start() {
        combine(libPebble.activePermissionRequests(), libPebble.appPermissionStatuses(null), permissionRows, ::Triple)
            .onEach { (active, statuses, rows) ->
                // A request put off (`perms later`, the GUI's Later) is left waiting but no longer asked.
                val asking = active.filter { it.seenAtMs == null }.groupBy { it.appUuid }
                val open = openRequests(rows, statuses.orEmpty())
                val labels = runCatching { libPebble.pluginPermissions().first().mapValues { it.value.label } }.getOrDefault(emptyMap())
                synchronized(prompts) {
                    asking.forEach { (app, requests) ->
                        val keys = requests.map { it.permission }.toSet()
                        val shown = prompts[app]
                        shown?.retraction?.cancel()
                        shown?.retraction = null
                        // Only something new is worth a prompt: answering one of several shouldn't re-alert.
                        if (shown != null && shown.keys.containsAll(keys)) return@forEach
                        retract(app)
                        prompts[app] = if (allowed()) post(app, requests.sortedBy { it.permission }, labels) else Prompt(keys, now(), null, null)
                    }
                    (prompts.keys - asking.keys).toList().forEach { app ->
                        val p = prompts.getValue(app)
                        when {
                            // Answered (here or elsewhere), put off, or allowed by the policy now: down at once.
                            open[app].orEmpty().none { it in p.keys } -> retract(app)
                            // Stopped while still waiting: give the user time to see it.
                            p.retraction == null -> p.retraction = scope.launch {
                                waitUntil(p.postedAtMs + PROMPT_LIFETIME.inWholeMilliseconds)
                                val self = coroutineContext.job
                                synchronized(prompts) { if (prompts[app] === p && p.retraction === self) retract(app) }
                            }
                        }
                    }
                }
            }
            .launchIn(scope)
    }

    private fun post(app: Uuid, requests: List<LockerAppPermission>, labels: Map<String, String>): Prompt {
        val keys = requests.map { it.permission }.toSet()
        val name = appName(app) ?: "An app"
        log.info { "Permission request from $name: ${keys.joinToString()}" }
        val (body, complete) = watchPromptBody(requests.map { labelOf(it.permission, labels) })
        val fields = watchFields(
            appName = "stoandl",
            title = "$name asks",
            subtitle = null,
            body = body,
            placement = appNamePlacement(),
        )
        // A list the watch can't show in full is only allowed after reading it here (the desktop prompt, the GUI).
        val answers = listOfNotNull(true.takeIf { complete }, false)
        val notif = buildTimelineNotification(
            parentId = SystemAppIDs.ANDROID_NOTIFICATIONS_UUID,
            timestamp = Clock.System.now(),
        ) {
            attributes {
                watchText(fields)
                tinyIcon { TimelineIcon.NotificationFlag }
            }
            actions {
                answers.forEach { allow ->  // actionId = index
                    action(TimelineActionType.Generic) { attributes { title { if (allow) "Allow" else "Deny" } } }
                }
                action(TimelineActionType.Dismiss) { attributes { title { "Later" } } }
            }
        }
        val handlers = answers.withIndex().associate { (id, allow) ->
            val handler: CustomTimelineActionHandler = {
                decide(app, keys, allow)
                if (allow) TimelineActionResult(true, TimelineIcon.ResultSent, "Allowed")
                else TimelineActionResult(true, TimelineIcon.ResultDismissed, "Denied")
            }
            id.toUByte() to handler
        }
        scope.launch { runCatching { libPebble.sendNotification(notif, handlers) } }
        val desktopId = runCatching {
            desktopPrompt("$name asks for permission", desktopPromptBody(requests, labels), listOf(ALLOW to "Allow", DENY to "Deny")) { key ->
                if (key == ALLOW || key == DENY) decide(app, keys, key == ALLOW)
            }
        }.getOrNull()
        return Prompt(keys, now(), notif.itemId, desktopId)
    }

    /** Sets those of [keys] still undecided: the prompt may be older than an answer given in the GUI or CLI. */
    private fun decide(app: Uuid, keys: Set<String>, allow: Boolean) {
        scope.launch {
            val decided = libPebble.permissionDecisions().first().filter { it.appUuid == app }.map { it.permission }.toSet()
            val open = keys - decided
            if (open.isEmpty()) return@launch
            libPebble.setPermissionDecisions(app, open.associateWith { allow })
            log.info { "Permission ${if (allow) "allowed" else "denied"} for ${appName(app) ?: app}: ${open.sorted().joinToString()}" }
        }
    }

    /** Must hold [prompts]. */
    private fun retract(app: Uuid) {
        val p = prompts.remove(app) ?: return
        p.retraction?.cancel()
        p.watchItem?.let { item -> scope.launch { runCatching { libPebble.markNotificationRead(item) } } }
        p.desktopId?.takeIf { it.toLong() != 0L }?.let { id -> runCatching { closeDesktop(id) } }
    }
}

/**
 * Per app, the requests still open to an answer: waiting by the policy in libpebble3's [statuses] (every app's),
 * so undecided and not allowed automatically, and not put off ([rows]' seenAtMs, which the statuses don't carry).
 */
internal fun openRequests(rows: List<LockerAppPermission>, statuses: List<AppPermissionStatus>): Map<Uuid, Set<String>> {
    val waiting = statuses.filter { it.status == PermissionStatus.Waiting }.map { it.appUuid to it.permission }.toSet()
    return rows.filter { it.seenAtMs == null && (it.appUuid to it.permission) in waiting }
        .groupBy({ it.appUuid }, { it.permission }).mapValues { it.value.toSet() }
}

/**
 * The watch prompt's body: a `• label` line per request while they fit the watch's [WATCH_BODY_BYTES] (UTF-8),
 * else as many as fit and `and N more — answer in stoandl`; and whether that lists them all. Allow is offered
 * on the watch only then.
 */
internal fun watchPromptBody(labels: List<String>): Pair<String, Boolean> {
    fun String.fits() = encodeToByteArray().size <= WATCH_BODY_BYTES
    val full = labels.joinToString("\n") { "• $it" }
    if (full.fits()) return full to true
    for (shown in labels.size - 1 downTo 1) {
        val body = (labels.take(shown).map { "• $it" } + "and ${labels.size - shown} more — answer in stoandl").joinToString("\n")
        if (body.fits()) return body to false
    }
    return "${labels.size} request${if (labels.size == 1) "" else "s"} — answer in stoandl" to false
}

/**
 * The desktop prompt's body: every request, `• label — reason`, with `(required)` on those the app needs to work.
 * The app's words are escaped: notification servers read the body as markup.
 */
internal fun desktopPromptBody(requests: List<LockerAppPermission>, labels: Map<String, String>): String =
    requests.joinToString("\n") { r ->
        val label = labelOf(r.permission, labels) + if (r.required == true) " (required)" else ""
        val reason = r.reason?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }
        escapeMarkup("• $label" + reason?.let { " — $it" }.orEmpty())
    }

/** The body markup of the notification spec: `&`, `<` and `>` as entities. */
internal fun escapeMarkup(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
