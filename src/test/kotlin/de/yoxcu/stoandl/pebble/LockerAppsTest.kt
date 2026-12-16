package de.yoxcu.stoandl.pebble

import io.rebble.libpebblecommon.connection.ConnectedPebble
import io.rebble.libpebblecommon.locker.AppProperties
import io.rebble.libpebblecommon.locker.AppType
import io.rebble.libpebblecommon.locker.LockerWrapper
import io.rebble.libpebblecommon.locker.SystemApps
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/**
 * `SetAppHidden` and the `ListApps` flags. Upstream's `setAppHiddenInLauncher` silently does nothing for a
 * system app, and would happily hide a watchface (which then leaves the watch's face list), so the daemon
 * refuses both; an app not on the watch yet is stored and said to be. A launch libpebble3 gave up waiting for
 * (no AppRunStateStart within 10 s) is still `ok:`, with a note.
 */
class LockerAppsTest {
    @Test
    fun aHiddenWatchappIsFlaggedHidden() {
        assertEquals("sideloaded,synced,hidden", appFlags(app(hidden = true), activeFace = null))
        assertEquals("sideloaded,synced", appFlags(app(hidden = false), activeFace = null))
        val face = app(type = AppType.Watchface)
        assertEquals("active,sideloaded,synced", appFlags(face, activeFace = face.properties.id))
        assertEquals("system,synced", appFlags(system(SystemApps.Music), activeFace = null))
    }

    @Test
    fun hidingAWatchappAppliesIt() {
        val step = launcherVisibility(app(), hidden = true)
        assertTrue(step.apply)
        assertEquals("ok:Tezel is hidden from the watch launcher", step.answer)
        val back = launcherVisibility(app(hidden = true), hidden = false)
        assertTrue(back.apply)
        assertEquals("ok:Tezel is shown in the watch launcher", back.answer)
    }

    @Test
    fun anAppNotOnTheWatchYetIsStoredWithANote() {
        val step = launcherVisibility(app(synced = false), hidden = true)
        assertTrue(step.apply)
        assertEquals(
            "ok:Tezel is hidden from the watch launcher (it isn't on the watch yet: stored, applied once it syncs)",
            step.answer,
        )
    }

    @Test
    fun nothingToChangeSaysSoWithoutACall() {
        val step = launcherVisibility(app(hidden = true), hidden = true)
        assertFalse(step.apply)
        assertEquals("ok:Tezel is already hidden from the watch launcher", step.answer)
        assertEquals("ok:Tezel is already shown in the watch launcher", launcherVisibility(app(), hidden = false).answer)
    }

    @Test
    fun aSystemAppAWatchfaceAndAPluginAreRefused() {
        for (refused in listOf(system(SystemApps.Music), app(type = AppType.Watchface), app(type = AppType.Plugin))) {
            val step = launcherVisibility(refused, hidden = true)
            assertFalse(step.apply, "$refused")
            assertTrue(step.answer.startsWith("error:"), step.answer)
        }
        assertEquals(
            "error:Music is a system app: the watch keeps it in its launcher",
            launcherVisibility(system(SystemApps.Music), hidden = true).answer,
        )
        assertEquals(
            "error:Tezel is a watchface: only watchapps can be hidden from the watch launcher",
            launcherVisibility(app(type = AppType.Watchface), hidden = true).answer,
        )
    }

    @Test
    fun aQueryPicksOneAppOrSaysWhyNot() {
        val tezel = app()
        val tezelPro = app(title = "Tezel Pro", id = OTHER)
        val all = listOf(tezel, tezelPro)
        // An exact title wins over a substring that also matches another app.
        assertEquals(tezel, (pickApp(all, "tezel") as AppPick.One).app)
        assertEquals(tezelPro, (pickApp(all, OTHER.toString()) as AppPick.One).app)
        assertEquals("notfound:No app matching 'nope'", (pickApp(all, "nope") as AppPick.Refused).answer)
        val ambiguous = assertIs<AppPick.Refused>(pickApp(all, "eze"))
        assertEquals("ambiguous:Tezel ($ID); Tezel Pro ($OTHER)", ambiguous.answer)
    }

    @Test
    fun aLaunchIsConfirmedOnlyWhenEveryWatchRunsTheApp() {
        assertTrue(launchConfirmed(ID, listOf(running(ID), running(ID))))
        assertFalse(launchConfirmed(ID, listOf(running(ID), running(OTHER))))
        assertFalse(launchConfirmed(ID, listOf(running(null))))
        assertFalse(launchConfirmed(ID, emptyList()))
        assertEquals("ok:Launched Tezel", launchAnswer("Tezel", confirmed = true))
        assertEquals("ok:Launched Tezel (no confirmation from the watch)", launchAnswer("Tezel", confirmed = false))
    }

    @Test
    fun aStoreAppIsFlaggedStoreWithItsSourceAndId() {
        val core = storeApp("https://appstore-api.repebble.com/api/assets/pbw/543448c932035c992b000019/1.4/x.pbw")
        assertEquals("store,synced", appFlags(core, activeFace = null))
        assertEquals("core:543448c932035c992b000019", storeColumn(core))
        val rebble = storeApp("https://storage.googleapis.com/rebble-pbws/pbw/abc.pbw")
        assertEquals("rebble:543448c932035c992b000019", storeColumn(rebble))
        // A link no store has: still a store app, its store unknown.
        val other = storeApp("https://example.com/x.pbw")
        assertEquals("unknown:543448c932035c992b000019", storeColumn(other))
        assertEquals("unknown", installedFrom(other)?.from)
    }

    @Test
    fun aSideloadIsNeverAStoreAppAndHasNoStoreColumn() {
        val sideload = app()
        assertFalse(isStoreApp(sideload))
        assertEquals("", storeColumn(sideload))
        assertFalse("store" in appFlags(sideload, activeFace = null).split(','))
        assertEquals(de.yoxcu.stoandl.store.InstalledApp("file", "0.9", null), installedFrom(sideload))
        // Even one that kept a store id (a .pbw sideloaded over a store copy carries none, but never both flags).
        val both = LockerWrapper.NormalApp(
            properties = props(ID, AppType.Watchface, "Tezel").copy(storeId = "543448c932035c992b000019"),
            sideloaded = true, configurable = false, sync = true, hasPlugin = false,
        )
        assertEquals("sideloaded,synced", appFlags(both, activeFace = null))
        assertEquals("", storeColumn(both))
        assertEquals(null, installedFrom(system(SystemApps.Music)))
    }

    @Test
    fun aStoreAppIsInstalledFromItsStoreWithItsVersion() {
        val core = storeApp("https://appstore-api.repebble.com/api/assets/pbw/543448c932035c992b000019/1.4/x.pbw")
        assertEquals(de.yoxcu.stoandl.store.InstalledApp("core", "0.9", "543448c932035c992b000019"), installedFrom(core))
    }

    private fun storeApp(pbwUrl: String) = LockerWrapper.NormalApp(
        properties = props(ID, AppType.Watchface, "Tezel").copy(storeId = "543448c932035c992b000019", pbwUrl = pbwUrl),
        sideloaded = false, configurable = false, sync = true, hasPlugin = false,
    )

    private fun running(uuid: Uuid?) = object : ConnectedPebble.AppRunState {
        override suspend fun launchApp(uuid: Uuid) {}
        override suspend fun stopApp(uuid: Uuid) {}
        override val runningApp: StateFlow<Uuid?> = MutableStateFlow(uuid)
        override val previousApp: StateFlow<Uuid?> = MutableStateFlow(null)
    }

    private fun props(id: Uuid, type: AppType, title: String) = AppProperties(
        id = id, type = type, title = title, developerName = "lavers", developerId = null, platforms = emptyList(),
        version = "0.9", hearts = null, category = null, iosCompanion = null, androidCompanion = null, order = 8,
        sourceLink = null, storeId = null, capabilities = emptyList(),
    )

    private fun app(
        type: AppType = AppType.Watchapp,
        hidden: Boolean = false,
        synced: Boolean = true,
        title: String = "Tezel",
        id: Uuid = ID,
    ) = LockerWrapper.NormalApp(
        properties = props(id, type, title), sideloaded = true, configurable = false, sync = synced,
        hasPlugin = false, hiddenInLauncher = hidden,
    )

    private fun system(app: SystemApps) =
        LockerWrapper.SystemApp(props(app.uuid, app.type, app.displayName), app)

    private companion object {
        val ID = Uuid.parse("c91b77a0-0000-4000-8000-000000000001")
        val OTHER = Uuid.parse("c91b77a0-0000-4000-8000-000000000002")
    }
}
