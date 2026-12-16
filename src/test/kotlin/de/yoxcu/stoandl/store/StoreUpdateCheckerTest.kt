package de.yoxcu.stoandl.store

import de.yoxcu.stoandl.config.StoandlConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The daily check: when it runs, how often, what it says and what its Update button does. */
class StoreUpdateCheckerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val base = StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false)
    private val on = base.copy(storeEnabled = true, storeCheckUpdates = true, storeSources = listOf(StoreSourceId.CORE))
    private val config = MutableStateFlow(base)
    @Volatile private var now = 1_000_000L
    private val waits = Channel<Long>(Channel.UNLIMITED)
    private val releases = Channel<Unit>()
    private val checks = Channel<Unit>(Channel.UNLIMITED)
    private var result: () -> UpdatesResult = { UpdatesResult(now, emptyList(), listOf(update("1.82"))) }
    private val notices = Collections.synchronizedList(ArrayList<Triple<String, String, () -> Unit>>())
    private val installs = Collections.synchronizedList(ArrayList<List<String>>())
    private var installAnswer = "ok:started"
    private val failures = Collections.synchronizedList(ArrayList<String>())

    private val checker = StoreUpdateChecker(
        config = config,
        wakeups = { emptyFlow() },
        check = { checks.send(Unit); result() },
        notify = { title, body, onUpdate -> notices += Triple(title, body, onUpdate) },
        install = { refs -> installs += refs; installAnswer },
        failed = { failures += it },
        nowMs = { now },
        waitUntil = { deadline -> waits.send(deadline); releases.receive(); now = deadline },
    )

    @AfterTest
    fun stop() = scope.cancel()

    private fun update(latest: String, uuid: String = "770c45ec-5c7d-4198-8334-d261ec515ffb") =
        StoreUpdate(uuid, StoreSourceId.CORE, "31cfe29ecd814df4b5ca8bb4", "Quartz", "1.81", latest, true)

    private fun nextWait(): Long = runBlocking { withTimeout(5_000) { waits.receive() } }
    private fun noWait(): Long? = runBlocking { withTimeoutOrNull(300) { waits.receive() } }
    private fun release() = runBlocking { withTimeout(5_000) { releases.send(Unit) } }
    private fun checked() = runBlocking { withTimeout(5_000) { checks.receive() } }

    @Test
    fun `nothing until the store, a store and the check are on, then 10 minutes in and daily`() {
        checker.start(scope)
        assertNull(noWait())
        config.value = on.copy(storeSources = emptyList())
        assertNull(noWait())
        config.value = on.copy(storeCheckUpdates = false)
        assertNull(noWait())
        val start = now
        config.value = on
        assertEquals(start + 10 * 60_000, nextWait())
        release()
        checked()
        assertEquals(now + 24 * 60 * 60_000, nextWait())
        assertEquals(1, notices.size)
        result = { throw StoreException("Pebble App Store (Core Devices) didn't answer") }
        release()
        checked()
        assertEquals(now + 60 * 60_000, nextWait(), "an hour after every store failed")
    }

    @Test
    fun `a switch turned off stops the wait at once, and on again starts the 10 minutes again`() {
        config.value = on
        checker.start(scope)
        nextWait()
        config.value = on.copy(storeEnabled = false)
        assertNull(noWait())
        now += 5 * 60 * 60_000
        config.value = on
        assertEquals(now + 10 * 60_000, nextWait())
        assertEquals(0, notices.size, "no check ran")
    }

    @Test
    fun `one notice per update and version, the Update button installs them all`() = runBlocking {
        val two = listOf(update("1.82"), update("2.0", uuid = "4b92dabd-6f7d-462c-879b-e21ae0dd69ef").copy(source = StoreSourceId.REBBLE, id = "52a207a0a38509f36600003c", title = "Clipped", installed = "3.2"))
        checker.announce(two)
        checker.announce(two)
        assertEquals(1, notices.size)
        val (title, body, onUpdate) = notices.single()
        assertEquals("App updates", title)
        assertEquals("Quartz 1.81 → 1.82, Clipped 3.2 → 2.0", body)
        onUpdate()
        assertEquals(listOf(listOf("core:31cfe29ecd814df4b5ca8bb4", "rebble:52a207a0a38509f36600003c")), installs)
        // A newer version is news again; a button that can't start says why.
        checker.announce(listOf(update("1.83")))
        assertEquals(2, notices.size)
        installAnswer = "notready:No watch connected"
        notices.last().third()
        assertEquals(listOf("No watch connected"), failures)
        checker.announce(emptyList())
        assertEquals(2, notices.size)
    }

    @Test
    fun `the notice names five and counts the rest`() {
        val many = (1..7).map { update("2.$it", uuid = "00000000-0000-4000-8000-00000000000$it").copy(title = "App $it") }
        assertEquals("App 1 1.81 → 2.1, App 2 1.81 → 2.2, App 3 1.81 → 2.3, App 4 1.81 → 2.4, App 5 1.81 → 2.5 and 2 more", updateNotice(many).second)
    }

    @Test
    fun `an update without a build for the watch is neither announced nor installed`() = runBlocking {
        val unfit = update("2.0", uuid = "4b92dabd-6f7d-462c-879b-e21ae0dd69ef")
            .copy(id = "52a207a0a38509f36600003c", title = "Clipped", installed = "3.2", fits = false)
        checker.announce(listOf(unfit))
        assertEquals(0, notices.size)
        checker.announce(listOf(update("1.82"), unfit))
        val (_, body, onUpdate) = notices.single()
        assertEquals("Quartz 1.81 → 1.82", body)
        onUpdate()
        assertEquals(listOf(listOf("core:31cfe29ecd814df4b5ca8bb4")), installs)
    }
}
