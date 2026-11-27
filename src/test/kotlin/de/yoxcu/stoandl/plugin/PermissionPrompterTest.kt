@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.plugin

import de.yoxcu.stoandl.notification.AppNamePlacement
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.connection.endpointmanager.timeline.CustomTimelineActionHandler
import io.rebble.libpebblecommon.database.entity.LockerAppPermission
import io.rebble.libpebblecommon.database.entity.TimelineNotification
import io.rebble.libpebblecommon.permissions.AppPermissionStatus
import io.rebble.libpebblecommon.permissions.PermissionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.freedesktop.dbus.types.UInt32
import java.lang.reflect.Proxy
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** The watch and desktop permission prompt: how long it stays up, when it re-alerts, what an answer sets. */
class PermissionPrompterTest {
    private val app = Uuid.parse("11111111-1111-1111-1111-111111111111")

    private fun row(key: String, granted: Boolean? = null, seen: Long? = null, reason: String? = null, required: Boolean? = null,
                    asked: Long? = 1) =
        LockerAppPermission(app, key, granted, requestedAtMs = 0, seenAtMs = seen, askedAtMs = asked, reason = reason, required = required)

    /** libpebble3's request and status flows, a fake wall clock, and what the prompter showed and decided. */
    private inner class Rig(private val scope: CoroutineScope) {
        val rows = MutableStateFlow<List<LockerAppPermission>>(emptyList())
        val running = MutableStateFlow(false)
        val active = MutableStateFlow<List<LockerAppPermission>>(emptyList())
        val statuses = MutableStateFlow<List<AppPermissionStatus>>(emptyList())
        val clock = MutableStateFlow(0L)
        val watchPosts: MutableList<Map<UByte, CustomTimelineActionHandler>> = Collections.synchronizedList(mutableListOf())
        val watchRead: MutableList<Uuid> = Collections.synchronizedList(mutableListOf())
        val desktop: MutableList<Pair<String, (String) -> Unit>> = Collections.synchronizedList(mutableListOf())
        val desktopClosed: MutableList<UInt32> = Collections.synchronizedList(mutableListOf())
        val decisions: MutableList<Map<String, Boolean>> = Collections.synchronizedList(mutableListOf())

        /** The rows as libpebble3 would derive its requests and statuses from them: every undecided row waiting
         *  by policy, except [auto] (allowed automatically). */
        fun set(vararg r: LockerAppPermission, running: Boolean = this.running.value, auto: Set<String> = emptySet()) {
            this.running.value = running
            rows.value = r.toList()
            val pending = r.filter { it.granted == null && it.permission !in auto }
            statuses.value = r.map { row ->
                AppPermissionStatus(row.appUuid, row.permission, when {
                    row.granted == true -> PermissionStatus.Granted
                    row.granted == false -> PermissionStatus.Denied
                    row.permission in auto -> PermissionStatus.AllowedAutomatically
                    else -> PermissionStatus.Waiting
                })
            }
            active.value = if (running) pending.filter { it.askedAtMs != null } else emptyList()
        }

        private val libPebble = Proxy.newProxyInstance(LibPebble::class.java.classLoader, arrayOf(LibPebble::class.java)) { proxy, method, args ->
            when (method.name) {
                "activePermissionRequests" -> active
                "appPermissionStatuses" -> statuses
                "pluginPermissions" -> flowOf(emptyMap<String, Nothing>())
                "permissionDecisions" -> rows.map { all -> all.filter { it.granted != null } }
                "sendNotification" -> {
                    @Suppress("UNCHECKED_CAST")
                    watchPosts += (args!![1] as Map<UByte, CustomTimelineActionHandler>?).orEmpty(); Unit
                }
                "markNotificationRead" -> { watchRead += args!![0] as Uuid; Unit }
                "setPermissionDecisions" -> {
                    @Suppress("UNCHECKED_CAST")
                    val d = args!![1] as Map<String, Boolean>
                    decisions += d
                    rows.value = rows.value.map { r -> d[r.permission]?.let { r.copy(granted = it) } ?: r }
                    Unit
                }
                "toString" -> "fake LibPebble"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> throw UnsupportedOperationException("LibPebble.${method.name}")
            }
        } as LibPebble

        init {
            PermissionPrompter(
                scope = scope,
                libPebble = libPebble,
                permissionRows = rows,
                appName = { "Stocks" },
                allowed = { true },
                appNamePlacement = { AppNamePlacement.SMALL },
                desktopPrompt = { _, body, _, onAction -> desktop += body to onAction; UInt32(desktop.size.toLong()) },
                closeDesktop = { desktopClosed += it },
                waitUntil = { deadline -> clock.first { it >= deadline } },
                now = { clock.value },
            ).start()
        }
    }

    private fun rig(block: suspend Rig.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        try { Rig(scope).block() } finally { scope.cancel() }
    }

    private suspend fun awaitUntil(what: String, condition: () -> Boolean) =
        withTimeout(5.seconds) { while (!condition()) delay(5) }.also { assertTrue(condition(), what) }

    /** Long enough for anything the prompter would do in reaction to have happened. */
    private suspend fun settle() = delay(150)

    @Test
    fun `a prompt outlives its stopped app until five minutes after it was posted`() = rig {
        set(row("Location"), running = true)
        awaitUntil("posted") { watchPosts.size == 1 && desktop.size == 1 }
        clock.value = 1.minutes.inWholeMilliseconds
        set(row("Location"), running = false)
        settle()
        assertTrue(watchRead.isEmpty() && desktopClosed.isEmpty(), "still waiting: kept")
        clock.value = 4.minutes.inWholeMilliseconds
        settle()
        assertTrue(watchRead.isEmpty(), "not yet")
        clock.value = PROMPT_LIFETIME.inWholeMilliseconds
        awaitUntil("taken down at the lifetime") { watchRead.size == 1 && desktopClosed.size == 1 }
        assertEquals(1, watchPosts.size)
    }

    @Test
    fun `a prompt goes at once when answered or put off after its app stopped`() = rig {
        set(row("Location"), running = true)
        awaitUntil("posted") { watchPosts.size == 1 }
        set(row("Location"), running = false)
        settle()
        set(row("Location", granted = true))
        awaitUntil("answered elsewhere: retracted") { watchRead.size == 1 && desktopClosed.size == 1 }

        set(row("Calendar"), running = true)
        awaitUntil("posted again") { watchPosts.size == 2 }
        set(row("Calendar"), running = false)
        settle()
        set(row("Calendar", seen = 5))  // `perms later`: still waiting by policy, no longer asked
        awaitUntil("put off: retracted") { watchRead.size == 2 }
    }

    @Test
    fun `a prompt goes at once when the policy now allows it, though another request still waits`() = rig {
        set(row("Location"), row("Notifications", asked = null), running = true)
        awaitUntil("posted") { watchPosts.size == 1 }
        set(row("Location"), row("Notifications", asked = null), running = false)
        settle()
        assertTrue(watchRead.isEmpty(), "still waiting: kept")
        set(row("Location"), row("Notifications", asked = null), auto = setOf("Location"))  // policy now never_ask
        awaitUntil("allowed by the policy: retracted") { watchRead.size == 1 && desktopClosed.size == 1 }
        assertTrue(decisions.isEmpty(), "nothing written over the policy")
    }

    @Test
    fun `an app that runs again keeps its prompt past the lifetime`() = rig {
        set(row("Location"), running = true)
        awaitUntil("posted") { watchPosts.size == 1 }
        set(row("Location"), running = false)
        settle()
        set(row("Location"), running = true)
        settle()
        clock.value = 10.minutes.inWholeMilliseconds
        settle()
        assertTrue(watchRead.isEmpty(), "the retraction was cancelled")
        assertEquals(1, watchPosts.size, "the same keys: no re-post")
    }

    @Test
    fun `answering one of several doesn't re-alert, a new request does`() = rig {
        set(row("Location"), row("Calendar"), running = true)
        awaitUntil("posted") { watchPosts.size == 1 }
        set(row("Location", granted = true), row("Calendar"))
        settle()
        assertEquals(1, watchPosts.size, "a subset of what is shown")
        assertTrue(watchRead.isEmpty())
        set(row("Location", granted = true), row("Calendar"), row("Contacts"))
        awaitUntil("re-posted") { watchPosts.size == 2 }
        assertEquals(1, watchRead.size, "the old prompt went")
    }

    @Test
    fun `an answer sets only what is still undecided`() = rig {
        set(row("Location"), row("Calendar"), running = true)
        awaitUntil("posted") { desktop.size == 1 }
        rows.value = listOf(row("Location", granted = false), row("Calendar"))  // denied in the GUI meanwhile
        desktop.single().second("allow")
        awaitUntil("decided") { decisions.isNotEmpty() }
        assertEquals(listOf(mapOf("Calendar" to true)), decisions.toList())
    }

    @Test
    fun `a list too long for the watch offers only Deny there`() = rig {
        val keys = (1..40).map { "Internet/service-$it.example.com" }
        set(*keys.map { row(it) }.toTypedArray(), running = true)
        awaitUntil("posted") { watchPosts.size == 1 }
        val handlers = watchPosts.single()
        assertEquals(setOf<UByte>(0u), handlers.keys, "Deny only")
        handlers.getValue(0u)(emptyList())
        awaitUntil("denied") { decisions.isNotEmpty() }
        assertEquals(keys.associateWith { false }, decisions.single())
        assertTrue(desktop.single().first.lines().size == 40, "the desktop lists every one")
    }

    @Test
    fun `the watch body fits its 512 bytes and counts the rest`() {
        val (short, complete) = watchPromptBody(listOf("Your location", "Your calendar"))
        assertEquals("• Your location\n• Your calendar", short)
        assertTrue(complete)

        val labels = (1..40).map { "Send data to service-$it.example.com" }
        val (body, all) = watchPromptBody(labels)
        assertFalse(all)
        assertTrue(body.encodeToByteArray().size <= 512)
        val shown = body.lines().count { it.startsWith("• ") }
        assertEquals("and ${40 - shown} more — answer in stoandl", body.lines().last())
        assertTrue(shown > 1)

        val (huge, one) = watchPromptBody(listOf("x".repeat(600)))
        assertEquals("1 request — answer in stoandl" to false, huge to one)
    }

    @Test
    fun `the desktop body gives reasons, marks required ones and escapes markup`() {
        val body = desktopPromptBody(listOf(
            row("Location", reason = "For <b>local</b>\nweather & more", required = true),
            row("Calendar", required = false),
        ), emptyMap())
        assertEquals("• Your location (required) — For &lt;b&gt;local&lt;/b&gt; weather &amp; more\n• Your calendar", body)
    }
}
