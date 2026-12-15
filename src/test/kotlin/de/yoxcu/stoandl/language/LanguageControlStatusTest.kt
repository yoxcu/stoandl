package de.yoxcu.stoandl.language

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.firmware.TextResponse
import de.yoxcu.stoandl.testutil.fakeConnectedWatch
import de.yoxcu.stoandl.testutil.strictStub
import de.yoxcu.stoandl.testutil.unexpected
import io.rebble.libpebblecommon.connection.ConnectedPebble
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.connection.PebbleDevice
import io.rebble.libpebblecommon.connection.UserFacingError
import io.rebble.libpebblecommon.connection.endpointmanager.InstalledLanguagePack
import io.rebble.libpebblecommon.connection.endpointmanager.LanguagePackInstallState
import io.rebble.libpebblecommon.connection.endpointmanager.WatchLanguagePack
import io.rebble.libpebblecommon.packets.ProtocolCapsFlag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * libpebble3 no longer keeps an install's outcome on its state (`Idle` holds only the active language)
 * and reports a failure as a [UserFacingError] that names no watch, so [LanguageControl] keeps the
 * `done:`/`failed:` the CLI and GUI wait for. A mistake there ends `stoandl language` on a false
 * "Done" or a wait for its timeout, so the outcome rules are driven here through a fake watch.
 */
class LanguageControlStatusTest {
    private val watches = MutableStateFlow<List<PebbleDevice>>(emptyList())
    private val errors = MutableSharedFlow<UserFacingError>(extraBufferCapacity = 1)
    // Unconfined: each `watches` emission reaches the follower before the test reads a status.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val config = StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false)
    private val dir: File = Files.createTempDirectory("stoandl-langctl").toFile()
    private val control = LanguageControl(AtomicReference(fakeLibPebble()), scope, { config }, fontSlots = LanguageFontSlots(File(dir, "slots.json")))
    private val pbl = File(dir, "de_DE.pbl").apply { writeBytes(byteArrayOf(1)) }
    private val installs = CopyOnWriteArrayList<String>()
    /** Each install's `activate` (whether the watch switches to the pack). */
    private val activates = CopyOnWriteArrayList<Boolean>()

    /** With `language.download` on, offline: no manifest, and every checked download is [pbl]. */
    private val downloading = LanguageControl(
        AtomicReference(fakeLibPebble()), scope, { config.copy(languageDownload = true) },
        PublishedLanguagePacks(cacheFile = File(dir, "manifest.json"), fetch = { null }),
        LanguageFontSlots(File(dir, "slots.json")), download = { pbl },
    )

    @AfterTest
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    @Test
    fun aFinishedInstallIsDoneUntilTheWatchReconnects() = runBlocking<Unit> {
        watches.value = listOf(watch(LanguagePackInstallState.Idle()))
        assertEquals("idle:", control.status())
        assertEquals("ok:Installing ${pbl.name}", control.sideload(pbl.path))
        assertEquals(listOf(pbl.path), installs)

        watches.value = listOf(watch(LanguagePackInstallState.Downloading(pbl.name)))
        assertEquals("downloading:${pbl.name}", control.status())
        watches.value = listOf(watch(LanguagePackInstallState.Installing(MutableStateFlow(0.4f), pbl.name)))
        assertEquals("installing:40", control.status())
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = pbl.name)))
        awaitUntil { control.status() == "done:${pbl.name}" }
        withTimeout(5.seconds) { control.statusFlow().first { it == "done:${pbl.name}" } }

        // A new connection starts from a plain idle, as libpebble3's own per-connection state does.
        watches.value = emptyList()
        watches.value = listOf(watch(LanguagePackInstallState.Idle()))
        assertEquals("idle:", control.status())
    }

    @Test
    fun aReportedFailureIsFailedNotDone() = runBlocking<Unit> {
        watches.value = listOf(watch(LanguagePackInstallState.Idle()))
        control.sideload(pbl.path)
        watches.value = listOf(watch(LanguagePackInstallState.Installing(MutableStateFlow(0.9f), pbl.name)))

        // libpebble3 reports the failure, then goes idle with the previous language.
        errors.emit(failure("All 3 language pack slots are full - remove one to add another"))
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = "English")))
        assertEquals("failed:All 3 language pack slots are full - remove one to add another", control.status())
        withTimeout(5.seconds) { control.statusFlow().first { it.startsWith("failed:") } }
    }

    @Test
    fun aFailureBeforeAnyProgressIsFailedToo() = runBlocking<Unit> {
        // A download that fails at once: the watch may never be seen downloading.
        watches.value = listOf(watch(LanguagePackInstallState.Idle()))
        control.sideload(pbl.path)
        errors.emit(failure("Failed to download language pack"))
        watches.value = listOf(watch(LanguagePackInstallState.Idle()))
        assertEquals("failed:Failed to download language pack", control.status())

        // The next install starts clean.
        control.sideload(pbl.path)
        assertEquals("idle:", control.status())
        watches.value = listOf(watch(LanguagePackInstallState.Downloading(pbl.name)))
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = pbl.name)))
        awaitUntil { control.status() == "done:${pbl.name}" }
    }

    @Test
    fun anIdleWatchThatNeverRanIsNotDone() = runBlocking<Unit> {
        // Right after the call the snapshot can still be the old idle one: that is not a finished install.
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = "Deutsch")))
        control.sideload(pbl.path)
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = "Deutsch")))
        delay(100)
        assertEquals("idle:", control.status())
    }

    /** libpebble3 drops an install asked for while one runs: a second must be refused, or the first's
     *  outcome would be reported under the second's name. */
    @Test
    fun aSecondInstallWhileOneRunsIsBusy() = runBlocking<Unit> {
        watches.value = listOf(watch(LanguagePackInstallState.Idle()))
        assertEquals("ok:Installing ${pbl.name}", control.sideload(pbl.path))
        // The snapshot may still show the watch idle right after the call.
        assertTrue(control.sideload(pbl.path).startsWith("busy:"))
        watches.value = listOf(watch(LanguagePackInstallState.Installing(MutableStateFlow(0.2f), pbl.name)))
        assertTrue(control.sideload(pbl.path).startsWith("busy:"))
        assertEquals(listOf(pbl.path), installs, "only the first install reached libpebble3")
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = pbl.name)))
        awaitUntil { control.status() == "done:${pbl.name}" }
        assertEquals("ok:Installing ${pbl.name}", control.sideload(pbl.path), "once it ended, the next one starts")
    }

    /** No failure reported (the error stream drops events), but the watch kept its language: not done. */
    @Test
    fun anInstallThatLeftTheWatchOnItsLanguageIsFailed() = runBlocking<Unit> {
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = "English")))
        control.sideload(pbl.path)
        watches.value = listOf(watch(LanguagePackInstallState.Installing(MutableStateFlow(1f), pbl.name)))
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = "English")))
        awaitUntil { control.status().startsWith("failed:") }
        assertTrue("isn't the watch's language" in control.status(), control.status())
    }

    @Test
    fun aFullOrDuplicateMultiPackWatchRefusesAnInstall() = runBlocking<Unit> {
        onWatch.addAll(listOf(pack(0, "de_DE", "Deutsch", active = true), pack(1, "fr_FR", "Français"),
            pack(2, "es_ES", "Español"), pack(3, "it_IT", "Italiano")))
        watches.value = listOf(watch(LanguagePackInstallState.Idle(), multiPack = true))
        val full = control.sideload(pbl.path)
        assertTrue(full.startsWith("error:All 4 language-pack slots"), full)
        onWatch.removeAt(3)
        assertEquals("ok:Installing ${pbl.name}", control.sideload(pbl.path))
        assertEquals(listOf(pbl.path), installs)
    }

    @Test
    fun packsAreListedSwitchedAndRemovedOnAMultiPackWatch() = runBlocking<Unit> {
        onWatch.addAll(listOf(pack(0, "de_DE", "Deutsch", active = true), pack(1, "fr_FR", "Français"),
            pack(2, "ja_JP", "日本語", translation = false)))
        watches.value = listOf(watch(LanguagePackInstallState.Idle(), multiPack = true))
        assertEquals(
            "ok:0\tde_DE\tDeutsch\t1\tyes\ttranslation\n1\tfr_FR\tFrançais\t1\tno\ttranslation\n2\tja_JP\t日本語\t1\tno\tfonts",
            control.packs(),
        )
        assertEquals("ok:The watch's language is Français", control.use("fr-fr"))
        assertEquals("ok:The watch's language is English", control.use("English"))
        assertEquals(listOf("Français", "English"), switchedTo)
        assertTrue(control.use("2").startsWith("error:Slot 2 holds fonts only"))
        assertTrue(control.use("xx").startsWith("notfound:"))
        assertEquals("ok:Removed Deutsch from slot 0; the watch's language is English", control.remove("Deutsch"))
        assertEquals("ok:Removed Français from slot 1", control.remove("1"))
        assertEquals(listOf(0, 1), removed)
    }

    @Test
    fun aSinglePackWatchHasNoPackManagement() = runBlocking<Unit> {
        watches.value = listOf(watch(LanguagePackInstallState.Idle()))
        assertTrue(control.packs().startsWith("unavailable:"))
        assertTrue(control.use("english").startsWith("unavailable:"))
        assertTrue(control.remove("0").startsWith("unavailable:"))
        watches.value = emptyList()
        assertEquals("notready:No watch connected", control.packs())
    }

    /** The Rebble catalog's `bg` is the published `bg_BG` (and `ca` is `ca_ES`, …), as the catalog merge has
     *  it: a slot holding one marks the other's row and refuses it a second slot. */
    @Test
    fun aRenamedLocaleIsTheSameLocaleOnTheWatch() = runBlocking<Unit> {
        onWatch.addAll(listOf(pack(0, "de_DE", "Deutsch", active = true), pack(1, "bg_BG", "Български"),
            pack(2, "ca_ES", "Català", translation = false)))
        watches.value = listOf(watch(LanguagePackInstallState.Idle(), multiPack = true))
        val rows = control.list().map { it.split('\t') }.associateBy { it[1] }
        assertEquals("1", rows.getValue("bg")[5], "the bundled bg row is in the bg_BG slot")
        assertEquals("", rows.getValue("ca")[5], "a fonts-only slot is no translation to switch to")

        val refused = downloading.install("bg")
        assertTrue(refused.startsWith("error:Български (bg_BG) is already on the watch, in slot 1"), refused)
        assertEquals(emptyList(), installs)
        assertEquals(onWatch[1], (matchPack(onWatch, "bg") as PackMatch.Found).pack)
        assertTrue(sameLocale("zh_TW", "zh-Hant") && sameLocale("ar_SA", "ar_AA") && !sameLocale("bg", "bg_MK"))
    }

    /** An English font pack adds characters, not a language: on firmware that keeps several it goes in beside
     *  the watch's language, `done:` says so, and its slot (which the watch lists without a locale) is recorded,
     *  so `list`, a second install and `remove` find it. */
    @Test
    fun aFontPackIsAddedBesideTheLanguageAndItsSlotRecorded() = runBlocking<Unit> {
        onWatch.add(pack(0, "de_DE", "Deutsch", active = true))
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = "Deutsch"), multiPack = true))
        val ok = downloading.install("en_TW")
        assertTrue(ok.startsWith("ok:"), ok)
        val name = ok.removePrefix("ok:")
        awaitUntil { installs.isNotEmpty() }
        assertEquals(listOf(false), activates, "a font pack doesn't switch the watch's language")
        watches.value = listOf(watch(LanguagePackInstallState.Installing(MutableStateFlow(0.5f), name), multiPack = true))
        onWatch.add(WatchLanguagePack(1, "", "", version = 0, readable = true, hasTranslation = false, isActive = false))
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = "Deutsch"), multiPack = true))
        awaitUntil { downloading.status() == "done:$name added (characters only; the watch's language is unchanged)" }
        awaitUntil { "1\ten_TW\t" in downloading.packs() }

        val rows = downloading.list().map { it.split('\t') }
        val tw = rows.single { it[1] == "en_TW" }
        assertEquals(listOf("no", "1", "fonts"), listOf(tw[3], tw[5], tw[6]), "not the watch's language; in slot 1")
        assertEquals("translation", rows.first { it[1] == "de_DE" }[6])
        val again = downloading.install("en_TW")
        assertTrue(again.startsWith("error:") && "in slot 1" in again, again)

        assertTrue(downloading.remove("en_TW").startsWith("ok:Removed"))
        assertEquals("", removedPacks.single().locale, "the remove names the slot as the watch lists it")
        onWatch.removeAt(1)
        assertTrue("en_TW" !in downloading.packs())
    }

    /** A translation added without switching ends `done:` too, while the watch stays on its language. */
    @Test
    fun anAddedTranslationIsDoneWithoutSwitching() = runBlocking<Unit> {
        onWatch.add(pack(0, "de_DE", "Deutsch", active = true))
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = "Deutsch"), multiPack = true))
        val name = downloading.add("fr_FR").removePrefix("ok:")
        awaitUntil { installs.isNotEmpty() }
        assertEquals(listOf(false), activates)
        watches.value = listOf(watch(LanguagePackInstallState.Installing(MutableStateFlow(1f), name), multiPack = true))
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = "Deutsch"), multiPack = true))
        awaitUntil { downloading.status() == "done:$name added (the watch's language is unchanged)" }
    }

    /** One-pack firmware replaces its pack, a font pack too, and has nothing to add beside it. */
    @Test
    fun aSinglePackWatchSwitchesToAFontPackAndCantAdd() = runBlocking<Unit> {
        watches.value = listOf(watch(LanguagePackInstallState.Idle()))
        assertTrue(downloading.add("de_DE").startsWith("unavailable:"))
        val name = downloading.install("en_TW").removePrefix("ok:")
        awaitUntil { installs.isNotEmpty() }
        assertEquals(listOf(true), activates)
        watches.value = listOf(watch(LanguagePackInstallState.Installing(MutableStateFlow(1f), name)))
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = name)))
        awaitUntil { downloading.status().startsWith("done:$name (this watch holds one language pack") }
    }

    /** An update goes into a free slot as the watch's language, and the old pack is removed after. */
    @Test
    fun anUpdateGoesIntoAFreeSlotThenRemovesTheOldPack() = runBlocking<Unit> {
        val old = pack(0, "de_DE", "Deutsch", active = true)
        onWatch.add(old)
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = "Deutsch"), multiPack = true))
        val newer = LanguagePack(isoLocal = "de_DE", file = "https://example.invalid/de_DE.pbl", localName = "Deutsch",
            name = "German", version = 22, id = "${PUBLISHED_ID_PREFIX}de_DE", sha256 = "0".repeat(64), size = 1)
        val result = async(Dispatchers.Default) { downloading.update(watches.value.single() as ConnectedPebbleDevice, newer, old) }
        awaitUntil { installs.isNotEmpty() }
        assertEquals(listOf(true), activates, "the active pack's update is the watch's language")
        assertEquals(emptyList(), removedPacks, "nothing removed before the new pack is in")
        watches.value = listOf(watch(LanguagePackInstallState.Installing(MutableStateFlow(1f), newer.displayName()), multiPack = true))
        onWatch[0] = old.copy(isActive = false)
        onWatch.add(pack(1, "de_DE", "Deutsch", active = true).copy(version = 22))
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = newer.displayName()), multiPack = true))
        assertNull(withTimeout(5.seconds) { result.await() })
        assertEquals(listOf(0), removedPacks.map { it.slot }, "the old slot, by its index")
        assertEquals("done:${newer.displayName()}", downloading.status())
    }

    /** One-pack firmware reports its pack only at connect: after an install on this connection the auto-update
     *  sees the new pack, and doesn't switch the watch back to the language the snapshot names. */
    @Test
    fun aOnePackWatchsPackIsTheOneInstalledOnThisConnection() = runBlocking<Unit> {
        val cfg = config.copy(languageDownload = true, languageAutoUpdate = true)
        val ctl = LanguageControl(
            AtomicReference(fakeLibPebble()), scope, { cfg },
            PublishedLanguagePacks(cacheFile = File(dir, "m.json"), fetch = { TextResponse(200, LanguagePackCatalogTest.SAMPLE_MANIFEST) }),
            LanguageFontSlots(File(dir, "slots.json")), download = { pbl },
        )
        // A Rebble uk_UA: the published one (v1) would replace it.
        val ukrainian = InstalledLanguagePack("uk_UA", 7)
        fun current() = watches.value.single() as ConnectedPebbleDevice
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = "Українська"), installed = ukrainian))
        assertEquals(ukrainian, ctl.installedPack(current()))

        val name = ctl.install("de_DE").removePrefix("ok:")
        awaitUntil { installs.isNotEmpty() }
        watches.value = listOf(watch(LanguagePackInstallState.Installing(MutableStateFlow(1f), name), installed = ukrainian))
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = name), installed = ukrainian))
        awaitUntil { ctl.status() == "done:$name" }
        assertEquals(InstalledLanguagePack("de_DE", 2), ctl.installedPack(current()), "the published de_DE v2 it installed")

        val auto = LanguageAutoUpdate(emptyFlow(), ctl, MutableStateFlow(cfg), { emptyFlow() }, { _, _ -> error("no update") },
            LanguageAutoUpdateLog(File(dir, "tried.json")))
        assertTrue(auto.check(current()))
        assertEquals(1, installs.size, "the auto-update installed nothing")

        // A later install that failed: only the latest is kept, so the pack isn't known and nothing is updated.
        ctl.sideload(pbl.path)
        errors.emit(failure("Failed to download language pack"))
        watches.value = listOf(watch(LanguagePackInstallState.Idle(activeLanguage = name), installed = ukrainian))
        awaitUntil { ctl.status().startsWith("failed:") }
        assertNull(ctl.installedPack(current()))

        // A new connection: the snapshot is right again.
        watches.value = emptyList()
        watches.value = listOf(watch(LanguagePackInstallState.Idle(), installed = ukrainian))
        assertEquals(ukrainian, ctl.installedPack(current()))
    }

    @Test
    fun aPackIsNamedBySlotLocaleOrName() {
        val packs = listOf(pack(0, "de_DE", "Deutsch"), pack(1, "de_AT", "Deutsch (Österreich)"), pack(2, "fr_FR", "Français"))
        assertEquals(packs[1], (matchPack(packs, "1") as PackMatch.Found).pack)
        assertEquals(packs[0], (matchPack(packs, "de-de") as PackMatch.Found).pack)
        assertEquals(packs[0], (matchPack(packs, "deutsch") as PackMatch.Found).pack, "an exact name beats a part")
        assertEquals(packs[2], (matchPack(packs, "franç") as PackMatch.Found).pack)
        assertTrue((matchPack(packs, "Deut") as PackMatch.Refused).status.startsWith("ambiguous:"))
        assertTrue((matchPack(packs, "9") as PackMatch.Refused).status.startsWith("notfound:"))
    }

    private suspend fun awaitUntil(condition: suspend () -> Boolean) = withTimeout(5.seconds) {
        while (!condition()) delay(10)
    }

    private fun failure(message: String) = UserFacingError.FailedToInstallLanguagePack(message)

    private fun fakeLibPebble(): LibPebble =
        Proxy.newProxyInstance(LibPebble::class.java.classLoader, arrayOf(LibPebble::class.java)) { proxy, method, args ->
            when (method.name) {
                "getWatches" -> watches
                "getUserFacingErrors" -> errors
                "toString" -> "fake LibPebble"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> throw UnsupportedOperationException("LibPebble.${method.name}")
            }
        } as LibPebble

    /** The packs on the fake multi-pack watch, what it was asked to switch to and remove. */
    private val onWatch = CopyOnWriteArrayList<WatchLanguagePack>()
    private val switchedTo = CopyOnWriteArrayList<String>()
    private val removed = CopyOnWriteArrayList<Int>()
    private val removedPacks = CopyOnWriteArrayList<WatchLanguagePack>()

    private fun pack(slot: Int, locale: String, name: String, active: Boolean = false, translation: Boolean = true) =
        WatchLanguagePack(slot, locale, name, version = 1, readable = true, hasTranslation = translation, isActive = active)

    /** A connected watch as one `watches` emission sees it (see [fakeConnectedWatch]); [multiPack]: firmware
     *  that keeps several packs, whose list, switch and remove answer from [onWatch]. */
    private fun watch(
        state: LanguagePackInstallState, multiPack: Boolean = false, installed: InstalledLanguagePack? = null,
    ): ConnectedPebbleDevice = fakeConnectedWatch(
        capabilities = if (multiPack) setOf(ProtocolCapsFlag.SupportsMultipleLanguagePacks) else emptySet(),
        installState = state,
        installedLanguagePack = installed,
        language = strictStub<ConnectedPebble.LanguageInstall> { method, args ->
            when (method) {
                "installLanguagePack" -> { activates.add(args!![2] as Boolean); installs.add(args[0].toString()); null }
                "listLanguagePacks" -> onWatch.toList()
                "setActiveLanguage" -> (args!![0] as WatchLanguagePack?).let { switchedTo.add(it?.name ?: "English"); true }
                "removeLanguagePack" -> (args!![0] as WatchLanguagePack).let { removed.add(it.slot); removedPacks.add(it); true }
                else -> unexpected("LanguageInstall", method)
            }
        },
    )
}
