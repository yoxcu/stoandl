package de.yoxcu.stoandl.store

import de.yoxcu.stoandl.pebble.WatchTasks
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The store's D-Bus surface: refused before any request while off, the platform argument, ref resolution
 *  against `store.sources`, the record layouts as the methods send them, and the install's start. */
class StoreServiceTest {
    private val h = StoreHarness()

    @AfterTest
    fun stop() = h.close()

    private val s get() = h.service

    private fun everyMethod(): List<String> = listOf(
        s.search("watchface", "weather", "", 20, 0),
        s.details("core:${StoreHarness.QUARTZ}", ""),
        s.image("https://assets.repebble.com/x.png"),
        s.install(listOf("core:${StoreHarness.QUARTZ}")),
        s.updates(true),
        s.updates(false),
    )

    @Test
    fun `every method but StoreSources is refused with no request while the store is off or no store is chosen`() {
        h.cfg = h.cfg.copy(storeEnabled = false)
        everyMethod().forEach { assertTrue(it.startsWith("disabled:The app store is off."), it) }
        h.cfg = h.cfg.copy(storeEnabled = true, storeSources = emptyList())
        everyMethod().forEach { assertTrue(it.startsWith("disabled:No store chosen."), it) }
        assertEquals(0, h.transport.inner.count.get())
        assertEquals(0, h.transport.downloads.size)
        assertTrue(runCatching { runBlocking { s.checkUpdates() } }.isFailure, "the checker gets no request either")
        assertEquals(0, h.transport.inner.count.get())
        assertEquals(2, s.sources().size, "StoreSources answers regardless")
    }

    @Test
    fun `StoreSources lists the configured stores first in their order, also while off`() {
        h.cfg = h.cfg.copy(storeEnabled = false, storeSources = listOf(StoreSourceId.REBBLE))
        val rows = s.sources().map { it.split('\t') }
        assertEquals(listOf("rebble", "core"), rows.map { it[0] })
        assertEquals(listOf("yes", "no"), rows.map { it[2] })
        assertEquals("Rebble App Store", rows[0][1])
        assertEquals("appstore-api.rebble.io,7683ow76eq-dsn.algolia.net,assets2.rebble.io,storage.googleapis.com", rows[0][3])
        assertTrue("pebble-appstore-backend.497e529f13ec4afbfce4dfe3cfd3634d.r2.cloudflarestorage.com" in rows[1][3])
    }

    @Test
    fun `search for the watch's boards, any board or a named one`() {
        val own = s.search("watchface", "weather", "", 20, 0)
        assertTrue(own.startsWith("ok:emery,basalt,diorite,aplite\tyes\tcore=1407,rebble=1132"), own)
        assertTrue(s.search("watchface", "weather", "all", 20, 0).startsWith("ok:\t"))
        assertTrue(s.search("", "weather", "chalk", 20, 0).startsWith("ok:chalk\t"))
        assertEquals("error:Unknown board junk (aplite, basalt, chalk, diorite, emery, flint, gabbro)", s.search("", "", "junk", 20, 0))
        assertTrue(s.search("gadget", "", "", 20, 0).startsWith("error:Unknown type gadget"))
        assertEquals("error:offset must be a multiple of limit", s.search("", "x", "", 20, 5))
    }

    @Test
    fun `a search row says what is installed and the update from the store it came from`() {
        // Weather Land: core 5.0.3, rebble 4.0, installed 4.0 from rebble.
        h.installed["1f0b0701-cc8f-47ec-86e7-7181397f9a25"] = InstalledApp("rebble", "3.9", "53381b17d1719b42b800028b")
        val rows = s.search("watchface", "weather", "", 20, 0).substringAfter('\n').split('\n').map { it.split('\t') }
        val land = rows.first { it[4] == "Weather Land" }
        assertEquals(14, land.size)
        assertEquals("rebble:3.9", land[11])
        assertEquals("4.0", land[12], "the update is the installed store's version, not the offer's")
        assertTrue(rows.filter { it[4] != "Weather Land" }.all { it[11].isEmpty() && it[12].isEmpty() })
        // A store that failed beside one that answered: its total says so.
        h.transport.inner.fail = setOf(StoreSourceId.REBBLE)
        assertTrue(s.search("watchface", "weather", "", 20, 20).startsWith("ok:emery,basalt,diorite,aplite\tyes\tcore=1407,rebble=error"))
        h.transport.inner.fail = setOf(StoreSourceId.REBBLE, StoreSourceId.CORE)
        assertTrue(s.search("watchface", "weather", "", 20, 40).startsWith("error:"))
    }

    @Test
    fun `details resolve against the chosen stores and send the record then the description`() {
        val r = s.details("https://apps.repebble.com/${StoreHarness.QUARTZ}", "")
        assertTrue(r.startsWith("ok:core\t${StoreHarness.QUARTZ}\t${StoreHarness.QUARTZ_UUID}\twatchface\tQuartz by Dalpek"), r)
        assertEquals(23, r.substringBefore('\n').split('\t').size)
        assertEquals("yes", r.split('\t')[8])
        assertEquals("notfound:No app 0123456789abcdef01234567 in Pebble App Store (Core Devices) or Rebble App Store", s.details("0123456789abcdef01234567", ""))
        assertEquals("error:Not a store id or link: nonsense", s.details("nonsense", ""))
        assertEquals("no", s.details("core:${StoreHarness.QUARTZ}", "basalt").split('\t')[8], "a Pebble Time runs neither emery nor gabbro")
        h.cfg = h.cfg.copy(storeSources = listOf(StoreSourceId.REBBLE))
        val before = h.transport.inner.count.get()
        assertEquals("error:Pebble App Store (Core Devices) isn't chosen in store.sources", s.details("core:${StoreHarness.QUARTZ}", ""))
        assertEquals(before, h.transport.inner.count.get())
    }

    @Test
    fun `a detail of an app installed from the other store fetches that store's version for the update`() {
        h.installed[StoreHarness.CLIPPED_UUID] = InstalledApp("rebble", "3.1", StoreHarness.CLIPPED)
        val c = s.details("core:${StoreHarness.CLIPPED}", "").split('\t')
        assertEquals("rebble:3.1", c[11])
        assertEquals("3.2", c[12])
        assertTrue(h.transport.inner.requests.any { it.startsWith("rebble GET") })
    }

    @Test
    fun `an install starts the sideload task only with a watch, and shares its busy with a file sideload`() {
        h.target = null
        assertEquals("notready:No watch connected", s.install(listOf("core:${StoreHarness.QUARTZ}")))
        assertEquals(0, h.transport.inner.count.get())
        h.target = InstallTarget(io.rebble.libpebblecommon.metadata.WatchType.EMERY, "Pebble Time 2")
        assertEquals("error:Give between 1 and 50 apps", s.install(emptyList()))
        assertEquals("error:Give between 1 and 50 apps", s.install(List(51) { "core:${StoreHarness.QUARTZ}" }))
        assertEquals("error:Not a store id or link: what", s.install(listOf("core:${StoreHarness.QUARTZ}", "what")))
        assertEquals(0, h.transport.inner.count.get())

        // A file sideload running: the store install is busy.
        val file = CompletableDeferred<Unit>()
        h.tasks.start(WatchTasks.Kind.SIDELOAD, "Installing a.pbw") { file.await(); "ok:Sideloaded a.pbw" }
        assertEquals("busy:an app is already being installed", s.install(listOf("core:${StoreHarness.QUARTZ}")))
        file.complete(Unit)
        h.awaitTask()

        // And the reverse.
        h.transport.downloadGate = CompletableDeferred()
        assertEquals("ok:started", s.install(listOf("core:${StoreHarness.QUARTZ}")))
        assertEquals("busy:an app is already being installed", h.tasks.start(WatchTasks.Kind.SIDELOAD, "Installing b.pbw") { "ok:" })
        h.transport.downloadGate!!.complete(Unit)
        assertEquals("ok:Installed Quartz by Dalpek 1.81 from Pebble App Store (Core Devices)", h.awaitTask())
    }

    @Test
    fun `the update check asks each store only about its own apps and keeps its answer`() {
        assertEquals("none:Not checked yet", s.updates(false))
        // Nothing from a store installed: no request.
        h.installed["aaaaaaaa-0000-4000-8000-000000000000"] = InstalledApp("file", "1.0", null)
        assertTrue(s.updates(true).startsWith("ok:"))
        assertEquals(0, h.transport.inner.count.get())

        h.installed[StoreHarness.QUARTZ_UUID] = InstalledApp("core", "1.80", StoreHarness.QUARTZ)
        h.installed[StoreHarness.CLIPPED_UUID] = InstalledApp("rebble", "3.2", StoreHarness.CLIPPED)
        h.now += StoreService.CHECK_REUSE_MS
        val r = s.updates(true)
        val lines = r.split('\n')
        assertEquals("", lines[0].substringAfter('\t'), "no store failed")
        assertEquals(listOf("${StoreHarness.QUARTZ_UUID}\tcore\t${StoreHarness.QUARTZ}\tQuartz by Dalpek\t1.80\t1.81\tyes"), lines.drop(1))
        assertTrue(h.transport.inner.requests.any { it.startsWith("core POST REST") && StoreHarness.QUARTZ in it && StoreHarness.CLIPPED !in it })
        assertTrue(h.transport.inner.requests.any { it.startsWith("rebble GET") && StoreHarness.CLIPPED in it })
        val count = h.transport.inner.count.get()
        assertEquals(r, s.updates(false))
        assertEquals(count, h.transport.inner.count.get())

        // Every store failing is an error; the last answer stays.
        h.transport.inner.fail = setOf(StoreSourceId.CORE, StoreSourceId.REBBLE)
        h.catalog.clear()
        h.now += StoreService.CHECK_REUSE_MS
        assertEquals("error:Pebble App Store (Core Devices) and Rebble App Store didn't answer", s.updates(true))
        assertEquals(r, s.updates(false))
    }

    @Test
    fun `a check that just ended answers again, and a later one asks anew`() {
        h.installed[StoreHarness.QUARTZ_UUID] = InstalledApp("core", "1.80", StoreHarness.QUARTZ)
        val r = s.updates(true)
        val count = h.transport.inner.count.get()
        h.now += StoreService.CHECK_REUSE_MS - 1
        assertEquals(r, s.updates(true))
        assertEquals(count, h.transport.inner.count.get())
        h.now += 1
        s.updates(true)
        assertTrue(h.transport.inner.count.get() > count)
    }

    @Test
    fun `the listed updates are the ones still pending in the locker`() {
        h.installed[StoreHarness.QUARTZ_UUID] = InstalledApp("core", "1.80", StoreHarness.QUARTZ)
        val r = s.updates(true)
        assertEquals(1, r.split('\n').size - 1)
        val count = h.transport.inner.count.get()
        // Updated (from the GUI, the CLI or the notice's button): gone from both answers, with no request.
        h.installed[StoreHarness.QUARTZ_UUID] = InstalledApp("core", "1.81", StoreHarness.QUARTZ)
        assertEquals(listOf(r.substringBefore('\n')), s.updates(false).split('\n'))
        assertEquals(listOf(r.substringBefore('\n')), s.updates(true).split('\n'))
        // Another version than the check saw: still an update, from the version now installed.
        h.installed[StoreHarness.QUARTZ_UUID] = InstalledApp("core", "1.79", StoreHarness.QUARTZ)
        assertEquals("1.79", s.updates(false).split('\n')[1].split('\t')[4])
        // Removed, or now from another source: gone.
        h.installed.remove(StoreHarness.QUARTZ_UUID)
        assertEquals(1, s.updates(false).split('\n').size)
        h.installed[StoreHarness.QUARTZ_UUID] = InstalledApp("file", "1.80", null)
        assertEquals(1, s.updates(false).split('\n').size)
        assertEquals(count, h.transport.inner.count.get())
    }

    @Test
    fun `an install's time limit is five minutes an app, thirty at most`() {
        assertEquals(5 * 60_000L, StoreService.taskLimitMs(1))
        assertEquals(15 * 60_000L, StoreService.taskLimitMs(3))
        assertEquals(30 * 60_000L, StoreService.taskLimitMs(10))
    }

    @Test
    fun `turning the store off or dropping a store clears the caches and the last check`() {
        h.installed[StoreHarness.QUARTZ_UUID] = InstalledApp("core", "1.80", StoreHarness.QUARTZ)
        s.updates(true)
        h.cfg = h.cfg.copy(storeSources = listOf(StoreSourceId.CORE))
        s.configChanged(h.cfg)
        h.cfg = h.cfg.copy(storeSources = listOf(StoreSourceId.CORE, StoreSourceId.REBBLE))
        assertEquals("none:Not checked yet", s.updates(false))
    }
}

/** The calls that would hold a D-Bus worker past their bound answer `pending:` while the work goes on. */
class StoreServicePendingTest {
    private val h = StoreHarness(waitMs = 200)

    @AfterTest
    fun stop() = h.close()

    @Test
    fun `a slow picture answers pending, then the picture`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        h.transport.inner.bytes = { _, _ -> png }
        h.transport.inner.gate = CompletableDeferred()
        val url = "https://assets.repebble.com/x.png"
        assertEquals("pending:", h.service.image(url))
        assertEquals("pending:", h.service.image(url))
        h.transport.inner.gate!!.complete(Unit)
        val answer = runBlocking { withTimeout(5_000) { var a: String; do { a = h.service.image(url) } while (a == "pending:"); a } }
        assertTrue(answer.startsWith("ok:data:image/png;base64,"), answer)
        assertEquals(1, h.transport.inner.requests.count { it.contains("PICTURE") }, "one fetch for both asks")
    }

    @Test
    fun `a slow check answers pending and asking again joins it`() {
        h.installed[StoreHarness.QUARTZ_UUID] = InstalledApp("core", "1.80", StoreHarness.QUARTZ)
        h.transport.inner.gate = CompletableDeferred()
        assertTrue(h.service.updates(true).startsWith("pending:"))
        assertTrue(h.service.updates(true).startsWith("pending:"))
        h.transport.inner.gate!!.complete(Unit)
        val r = h.service.updates(true)
        assertTrue(r.startsWith("ok:"), r)
        assertEquals(1, h.transport.inner.requests.count { it.startsWith("core POST REST") }, "one check")
    }
}
