package de.yoxcu.stoandl.store

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.pebble.WatchTasks
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.web.LockerEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A [FakeStoreTransport] that also downloads: [bytes] in 1 KiB steps (each reported), or [downloadFails]. */
internal class DownloadingTransport(val inner: FakeStoreTransport = FakeStoreTransport()) : StoreTransport by inner {
    val downloads = Collections.synchronizedList(ArrayList<String>())
    var bytes = 100 * 1024
    var downloadFails: String? = null
    var downloadGate: CompletableDeferred<Unit>? = null

    override suspend fun download(source: StoreSource, url: String, out: File, maxBytes: Long, onProgress: (Long, Long?) -> Unit) {
        downloads += "${source.id.token} $url"
        downloadGate?.await()
        downloadFails?.let { throw StoreException(it) }
        val part = File(out.path + ".part")
        part.outputStream().use { o ->
            var read = 0L
            onProgress(0, bytes.toLong())
            while (read < bytes) {
                o.write(ByteArray(1024))
                read += 1024
                onProgress(read, bytes.toLong())
            }
        }
        part.renameTo(out)
    }
}

/** The store's install path with fakes around it: the fixtures' Quartz (Core, emery and gabbro builds) and
 *  Clipped (Rebble, aplite, basalt and chalk builds), a fake libpebble3 door and pbw parser. */
internal class StoreHarness(
    sources: List<StoreSourceId> = listOf(StoreSourceId.CORE, StoreSourceId.REBBLE),
    waitMs: Long = 10_000,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    var cfg: StoandlConfig = StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false)
        .copy(storeEnabled = true, storeSources = sources)
    val transport = DownloadingTransport()
    val catalog = StoreCatalog(transport, scope, perIdGapMs = 0)
    val workDir: File = Files.createTempDirectory("store-install").toFile()
    var target: InstallTarget? = InstallTarget(WatchType.EMERY, "Pebble Time 2")
    val installed = HashMap<String, InstalledApp>()
    val installs = Collections.synchronizedList(ArrayList<Pair<LockerEntry, Boolean>>())
    var confirmed = true
    var pbwUuid: String? = null
    var runsOnWatch = true
    val progress = Collections.synchronizedList(ArrayList<String>())
    val tasks = WatchTasks(scope) { _, _ -> }
    @Volatile var now = 1_000_000_000L
    var details: (StoreSource, String) -> String? = { s, url ->
        when {
            s.id == StoreSourceId.CORE && QUARTZ in url -> storeFixture("core-detail.json")
            s.id == StoreSourceId.CORE && CLIPPED in url -> storeFixture("core-clipped.json")
            s.id == StoreSourceId.REBBLE && CLIPPED in url -> storeFixture("rebble-detail.json")
            else -> null
        }
    }

    init {
        transport.inner.detail = { s, url ->
            details(s, url)?.let { HttpResult(200, it) }
                ?: if (s.id == StoreSourceId.CORE) HttpResult(404, storeFixture("core-notfound.json")) else HttpResult(200, storeFixture("rebble-empty.json"))
        }
    }

    val install = StoreInstall(
        config = { cfg },
        catalog = catalog,
        transport = transport,
        watch = { target },
        installed = { installed.toMap() },
        installer = { entry, pbw, load ->
            assertTrue(pbw.isFile, "the pbw is there while it installs")
            installs += entry to load
            confirmed
        },
        iconNote = { "" },
        progress = { progress += it; tasks.progress(WatchTasks.Kind.SIDELOAD, it) },
        workDir = { workDir },
        inspect = { file -> PbwFacts(pbwUuid ?: UUIDS.getValue(file.name.removeSuffix(".pbw"))) { runsOnWatch } },
    )

    val images = StoreImages(transport, scope)

    val service = StoreService(
        config = { cfg },
        catalog = catalog,
        images = images,
        install = install,
        watchTasks = tasks,
        board = { target?.watchType },
        watchConnected = { target != null },
        installed = { installed.toMap() },
        scope = scope,
        nowMs = { now },
        imageWaitMs = waitMs,
        checkWaitMs = waitMs,
    )

    fun run(vararg refs: String): String = runBlocking { install.run(refs.toList()) }

    fun awaitTask(): String = runBlocking {
        withTimeout(10_000) { while (tasks.status(WatchTasks.Kind.SIDELOAD).startsWith("running:")) delay(10) }
        tasks.status(WatchTasks.Kind.SIDELOAD)
    }

    fun close() {
        scope.cancel()
        workDir.deleteRecursively()
    }

    companion object {
        const val QUARTZ = "31cfe29ecd814df4b5ca8bb4"
        const val QUARTZ_UUID = "770c45ec-5c7d-4198-8334-d261ec515ffb"
        const val CLIPPED = "52a207a0a38509f36600003c"
        const val CLIPPED_UUID = "4b92dabd-6f7d-462c-879b-e21ae0dd69ef"
        val UUIDS = mapOf(QUARTZ_UUID to QUARTZ_UUID, CLIPPED_UUID to CLIPPED_UUID)
    }
}

class StoreInstallTest {
    private val h = StoreHarness()

    @AfterTest
    fun stop() = h.close()

    private val quartz = "core:${StoreHarness.QUARTZ}"
    private val clipped = "rebble:${StoreHarness.CLIPPED}"

    @Test
    fun `a fresh install downloads, checks and installs a real locker entry that opens on the watch`() {
        assertEquals("ok:Installed Quartz by Dalpek 1.81 from Pebble App Store (Core Devices)", h.run(quartz))
        val (entry, load) = h.installs.single()
        assertTrue(load, "a fresh install opens on the watch")
        assertEquals(StoreHarness.QUARTZ_UUID, entry.uuid)
        assertEquals("1.81", entry.version)
        assertEquals(1, h.transport.downloads.size)
        assertTrue(h.transport.downloads.single().startsWith("core https://appstore-api.repebble.com/api/assets/pbw/"))
        assertEquals(emptyList(), h.workDir.listFiles()!!.toList(), "the temporary pbw is gone")
    }

    @Test
    fun `an update from the same store doesn't open on the watch and says what it updated`() {
        h.installed[StoreHarness.QUARTZ_UUID] = InstalledApp("core", "1.80", StoreHarness.QUARTZ)
        assertEquals("ok:Updated Quartz by Dalpek 1.80 → 1.81", h.run(quartz))
        assertEquals(false, h.installs.single().second)
    }

    @Test
    fun `replacing a copy from a file or another store says so`() {
        h.installed[StoreHarness.CLIPPED_UUID] = InstalledApp("file", "3.2", null)
        assertEquals("ok:Installed Clipped 3.2 from Rebble App Store (replaces the copy from a .pbw file)", h.run(clipped))
        h.installed[StoreHarness.CLIPPED_UUID] = InstalledApp("core", "3.2", StoreHarness.CLIPPED)
        assertEquals("ok:Installed Clipped 3.2 from Rebble App Store (replaces the copy from Pebble App Store (Core Devices))", h.run(clipped))
    }

    @Test
    fun `the version already installed from the same store is left alone without a download`() {
        h.installed[StoreHarness.QUARTZ_UUID] = InstalledApp("core", "1.81", StoreHarness.QUARTZ)
        assertEquals("ok:Quartz by Dalpek 1.81 is already installed from Pebble App Store (Core Devices)", h.run(quartz))
        assertEquals(0, h.transport.downloads.size)
        assertEquals(0, h.installs.size)
    }

    @Test
    fun `an app with no build for the watch is refused before the download`() {
        h.target = InstallTarget(WatchType.BASALT, "Pebble Time")
        assertEquals(
            "error:Quartz by Dalpek has no build for Pebble Time (it has emery, gabbro; Pebble Time runs basalt, aplite)",
            h.run(quartz),
        )
        assertEquals(0, h.transport.downloads.size)
    }

    @Test
    fun `only watchfaces and watchapps are installed from a store`() {
        h.details = { _, _ -> storeFixture("core-detail.json").replace(Regex("\"type\":\\s*\"watchface\""), "\"type\": \"companion\"") }
        assertEquals("error:Quartz by Dalpek is a companion; stoandl installs those only from a .pbw file", h.run(quartz))
        assertEquals(0, h.transport.downloads.size)
    }

    @Test
    fun `a download link outside the store's own is refused`() {
        h.details = { _, _ -> storeFixture("core-detail.json").replace("https://appstore-api.repebble.com/api/assets/pbw/", "https://evil.example/pbw/") }
        assertEquals("error:Quartz by Dalpek has no download in Pebble App Store (Core Devices)", h.run(quartz))
        assertEquals(0, h.transport.downloads.size)
    }

    @Test
    fun `a refused redirect fails the install and leaves no file`() {
        h.transport.downloadFails = "Pebble App Store (Core Devices) sent the download to evil.example, which isn't allowed"
        assertEquals("error:Pebble App Store (Core Devices) sent the download to evil.example, which isn't allowed", h.run(quartz))
        assertEquals(0, h.installs.size)
        assertEquals(emptyList(), h.workDir.listFiles()!!.toList())
    }

    @Test
    fun `a download that is another app or has no build for the watch is refused`() {
        h.pbwUuid = "00000000-0000-4000-8000-000000000000"
        assertEquals("error:the download isn't Quartz by Dalpek (it is 00000000-0000-4000-8000-000000000000)", h.run(quartz))
        h.pbwUuid = null
        h.runsOnWatch = false
        assertEquals("error:Quartz by Dalpek's download has no build for Pebble Time 2", h.run(quartz))
        assertEquals(0, h.installs.size)
        assertEquals(emptyList(), h.workDir.listFiles()!!.toList())
    }

    @Test
    fun `a store not chosen, an id no store has and a uuid not from a store are refused`() {
        h.cfg = h.cfg.copy(storeSources = listOf(StoreSourceId.REBBLE))
        assertEquals("error:Pebble App Store (Core Devices) isn't chosen in store.sources", h.run(quartz))
        h.cfg = h.cfg.copy(storeSources = listOf(StoreSourceId.CORE, StoreSourceId.REBBLE))
        assertEquals("none:No app 0123456789abcdef01234567 in Pebble App Store (Core Devices) or Rebble App Store", h.run("0123456789abcdef01234567"))
        assertEquals("error:${StoreHarness.CLIPPED_UUID} wasn't installed from a store; use its store id", h.run(StoreHarness.CLIPPED_UUID))
    }

    @Test
    fun `a bare id comes from the first chosen store that has it, a uuid from the store it was installed from`() {
        assertTrue(h.run(StoreHarness.CLIPPED).endsWith("from Pebble App Store (Core Devices)"))
        h.installed[StoreHarness.CLIPPED_UUID] = InstalledApp("rebble", "3.1", StoreHarness.CLIPPED)
        assertEquals("ok:Updated Clipped 3.1 → 3.2", h.run(StoreHarness.CLIPPED_UUID))
        assertTrue(h.transport.downloads.last().startsWith("rebble "))
    }

    @Test
    fun `the running text follows each phase, the download at most every 10 percent`() {
        h.run(quartz)
        val downloads = h.progress.filter { it.startsWith("Downloading") }
        assertEquals("Looking up $quartz", h.progress.first())
        assertEquals("Downloading Quartz by Dalpek 1.81", downloads.first())
        assertEquals((0..10).map { "Downloading Quartz by Dalpek 1.81 (${it * 10}%)" }, downloads.drop(1))
        assertEquals("Installing Quartz by Dalpek 1.81", h.progress.last())
    }

    @Test
    fun `the icon note and an unconfirmed install are said`() {
        val noted = StoreInstall(
            config = { h.cfg }, catalog = h.catalog, transport = h.transport, watch = { h.target }, installed = { emptyMap() },
            installer = { _, _, _ -> false }, iconNote = { " (its launcher icon is over 8 KiB: the watch shows the default icon)" },
            progress = {}, workDir = { h.workDir }, inspect = { PbwFacts(StoreHarness.QUARTZ_UUID) { true } },
        )
        assertEquals(
            "ok:Installed Quartz by Dalpek 1.81 from Pebble App Store (Core Devices) (its launcher icon is over 8 KiB: " +
                "the watch shows the default icon) — the watch hasn't confirmed it yet",
            runBlocking { noted.run(listOf(quartz)) },
        )
    }

    @Test
    fun `several apps are one task, counted, with each one's outcome`() {
        assertEquals(
            "ok:2 of 2: Installed Quartz by Dalpek 1.81 from Pebble App Store (Core Devices); Installed Clipped 3.2 from Rebble App Store",
            h.run(quartz, clipped),
        )
        assertTrue(h.progress.any { it.startsWith("2 of 2: Downloading Clipped") })
        assertEquals(
            "error:1 of 2 done; core:0123456789abcdef01234567: No app 0123456789abcdef01234567 in Pebble App Store (Core Devices)",
            h.run(quartz, "core:0123456789abcdef01234567"),
        )
    }

    @Test
    fun `a watch gone between apps stops the rest`() {
        var calls = 0
        val stopping = StoreInstall(
            config = { h.cfg }, catalog = h.catalog, transport = h.transport,
            watch = { if (calls++ == 0) h.target else null }, installed = { emptyMap() },
            installer = { _, _, _ -> true }, iconNote = { "" }, progress = {}, workDir = { h.workDir },
            inspect = { PbwFacts(it.name.removeSuffix(".pbw")) { true } },
        )
        assertEquals("error:1 of 2 done; $clipped: the watch disconnected", runBlocking { stopping.run(listOf(quartz, clipped)) })
    }

    @Test
    fun `a record whose uuid isn't one is refused before the download`() {
        h.details = { _, _ -> storeFixture("core-detail.json").replace(StoreHarness.QUARTZ_UUID, "../../../.local/share/x") }
        assertEquals("error:Quartz by Dalpek has no uuid in Pebble App Store (Core Devices)", h.run(quartz))
        assertEquals(0, h.transport.downloads.size)
    }
}
