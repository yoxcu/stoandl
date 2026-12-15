package de.yoxcu.stoandl.language

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.testutil.fakeConnectedWatch
import io.rebble.libpebblecommon.connection.FirmwareUpdateCheckResult
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareUpdateTrigger
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareUpdater.FirmwareUpdateStatus
import io.rebble.libpebblecommon.connection.endpointmanager.LanguagePackInstallState
import io.rebble.libpebblecommon.connection.endpointmanager.WatchLanguagePack
import io.rebble.libpebblecommon.metadata.WatchHardwarePlatform
import io.rebble.libpebblecommon.services.FirmwareVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * `language.auto_update` installs on a watch nobody is looking at: a wrong rule replaces a pack the user chose
 * (or one on a classic watch that needs its bundled pack), a wrong plan leaves the watch on English or with two
 * packs of one language, and a missing once-rule reinstalls on every check. The rule, the plan and the gates
 * are pure, so they are driven here directly; the install itself in [LanguageControlStatusTest].
 */
class LanguageAutoUpdateTest {
    private val dir: File = Files.createTempDirectory("stoandl-langauto").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val off = StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false)
    private val on = off.copy(languageDownload = true, languageAutoUpdate = true)

    @AfterTest
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun published(locale: String, version: Int) = LanguagePack(
        isoLocal = locale, file = "https://example.invalid/$locale.pbl", localName = locale, name = locale,
        version = version, id = "$PUBLISHED_ID_PREFIX$locale", sha256 = "0".repeat(64), size = 1,
    )

    private fun bundled(locale: String, version: Int) = LanguagePack(
        isoLocal = locale, file = "https://binaries.rebble.io/lp/$locale.pbl", hardware = "silk", localName = locale,
        name = locale, version = version, id = "rebble-$locale",
    )

    /** Upstream's vectors (6a274a85): only to a published pack of another version, whatever the installed one's. */
    @Test
    fun anUpdateIsOnlyToADifferentPublishedVersion() {
        val available = listOf(published("de_DE", 16), bundled("he_IL", 3), published("bg_BG", 5), published("zh_Hant", 10))
        assertEquals(16, languagePackUpdate(available, "de_DE", 235)?.version, "a Rebble pack's higher number is no bar")
        assertEquals(16, languagePackUpdate(available, "de-de", 15)?.version)
        assertNull(languagePackUpdate(available, "de_DE", 16))
        assertNull(languagePackUpdate(available, "he_IL", 1), "a locale only a bundled pack has")
        assertNull(languagePackUpdate(available, "fr_FR", 1), "a locale the catalog lacks")
        // The renamed locales: a Rebble `bg` or `zh_TW` pack on the watch is the published bg_BG / zh_Hant.
        assertEquals("bg_BG", languagePackUpdate(available, "bg", 1)?.isoLocal)
        assertEquals("zh_Hant", languagePackUpdate(available, "zh_TW", 1)?.isoLocal)
        assertNull(languagePackUpdate(available, "zh_TW", 10))
    }

    /** A classic watch's catalog puts the bundled pack first (old firmware may need its strings): no update. */
    @Test
    fun aClassicWatchWhoseBundledPackWinsGetsNoUpdate() {
        val manifest = PublishedLanguagePacks.parseManifest(LanguagePackCatalogTest.SAMPLE_MANIFEST)!!
        val catalog = LanguagePackCatalog.load().withPublished(manifest)
        val classic = catalog.forWatch(WatchHardwarePlatform.PEBBLE_SNOWY_DVT, "de_DE")
        assertNull(languagePackUpdate(classic, "de_DE", 34))
        assertEquals("uk_UA", languagePackUpdate(classic, "uk_UA", 0)?.isoLocal, "a locale only the manifest has still updates")
        val core = catalog.forWatch(WatchHardwarePlatform.CORE_ASTERIX, "de_DE")
        assertEquals("pebbleos:de_DE", languagePackUpdate(core, "de_DE", 34)?.id)
    }

    @Test
    fun theOldPackGoesAfterTheNewOneUnlessEverySlotIsTaken() {
        val active = WatchLanguagePack(0, "de_DE", "Deutsch", version = 15, readable = true, hasTranslation = true, isActive = true)
        val idle = active.copy(slot = 2, isActive = false)
        assertEquals(LanguageUpdatePlan(removeFirst = false, activate = true), languageUpdatePlan(1, active))
        assertEquals(LanguageUpdatePlan(removeFirst = false, activate = false), languageUpdatePlan(3, idle))
        assertEquals(LanguageUpdatePlan(removeFirst = true, activate = true), languageUpdatePlan(4, active))
        assertEquals(LanguageUpdatePlan(removeFirst = true, activate = false), languageUpdatePlan(4, idle))
    }

    @Test
    fun eachUpdateIsTriedOncePerWatchLocaleAndVersion() {
        val file = File(dir, "language-autoupdate.json")
        val log = LanguageAutoUpdateLog(file)
        assertTrue(log.add("Q1", "de_DE", 16))
        assertFalse(log.add("Q1", "de-de", 16), "the same locale, however spelled")
        assertTrue(log.add("Q1", "de_DE", 17), "a newer version is tried")
        assertTrue(log.add("Q2", "de_DE", 16), "another watch is tried")
        assertFalse(LanguageAutoUpdateLog(file).add("Q1", "de_DE", 16), "kept across a restart")
    }

    @Test
    fun nothingRunsOffWithoutDownloadDuringAFirmwareInstallOrAnotherInstall() {
        val idle = FirmwareUpdateStatus.NotInProgress.Idle()
        assertNull(autoUpdateSkip(on, idle, installing = false))
        assertEquals("language.auto_update is off", autoUpdateSkip(on.copy(languageAutoUpdate = false), idle, false))
        assertEquals("language.download is off", autoUpdateSkip(on.copy(languageDownload = false), idle, false))
        assertEquals("a firmware install is under way", autoUpdateSkip(on, rebooting(), false))
        assertEquals("a language pack is being installed", autoUpdateSkip(on, idle, installing = true))
    }

    /** The same gates on a real check: a skipped one asks the watch nothing and says it didn't run. */
    @Test
    fun aSkippedCheckTouchesNothing() = runBlocking<Unit> {
        val config = MutableStateFlow(on)
        val control = LanguageControl(AtomicReference<LibPebble?>(null), scope, { config.value }, PublishedLanguagePacks(cacheFile = File(dir, "m.json"), fetch = { null }),
            LanguageFontSlots(File(dir, "slots.json")))
        val auto = LanguageAutoUpdate(emptyFlow(), control, config, { emptyFlow() }, { _, _ -> error("no notice") },
            LanguageAutoUpdateLog(File(dir, "tried.json")))
        // The strict stub watch throws on any language call: a skipped check makes none.
        assertFalse(auto.check(fakeConnectedWatch(firmwareUpdateState = rebooting())))
        assertFalse(auto.check(fakeConnectedWatch(installState = LanguagePackInstallState.Installing(MutableStateFlow(0.5f), "Deutsch"))))
        config.value = on.copy(languageDownload = false)
        assertFalse(auto.check(fakeConnectedWatch()))
        // Running, on one-pack firmware with no pack installed: nothing to update, nothing asked.
        config.value = on
        assertTrue(auto.check(fakeConnectedWatch()))
    }

    private fun rebooting() = FirmwareUpdateStatus.WaitingForReboot(
        FirmwareUpdateCheckResult.FoundUpdate(
            version = FirmwareVersion.from("v4.48.3", isRecovery = false, gitHash = "", timestamp = Instant.DISTANT_PAST, isDualSlot = false, isSlot0 = false)!!,
            url = "", notes = "", installsDirectly = true,
        ),
        FirmwareUpdateTrigger.AutoUpdate,
    )
}
