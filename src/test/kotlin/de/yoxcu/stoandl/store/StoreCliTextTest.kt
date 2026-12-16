package de.yoxcu.stoandl.store

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What `stoandl store …` prints from the daemon's answers, and how its arguments become a call. */
class StoreCliTextTest {
    private fun args(vararg a: String) = assertIs<StoreCliText.SearchArgs>(StoreCliText.parseSearchArgs(a.toList()))

    @Test
    fun `search arguments are words, type, board, page and limit`() {
        val a = args("weather", "--faces", "--board", "Chalk", "--page", "3", "--limit", "10", "dark")
        assertEquals(StoreCliText.SearchArgs("weather dark", "watchface", "chalk", 3, 10), a)
        assertEquals(20, a.offset)
        assertEquals("stoandl store search weather dark --faces --board chalk --limit 10 --page 4", a.nextPage())
        val d = args()
        assertEquals(StoreCliText.SearchArgs("", "", "", 1, 20), d)
        assertEquals(0, d.offset)
        assertEquals("all", args("--all", "--apps").platform)
        assertEquals("--board expects one of aplite, basalt, chalk, diorite, emery, flint, gabbro", StoreCliText.parseSearchArgs(listOf("--board", "x")))
        assertEquals("--limit expects a number from 1 to 50", StoreCliText.parseSearchArgs(listOf("--limit", "51")))
        assertEquals("--page expects a number from 1", StoreCliText.parseSearchArgs(listOf("--page", "0")))
        assertEquals("Unknown option --nope", StoreCliText.parseSearchArgs(listOf("--nope")))
    }

    @Test
    fun `search lines mark the fit, name the installed copy and the other stores, and the next page`() {
        val body = listOf(
            "emery,basalt,diorite,aplite\tyes\tcore=1407,rebble=error",
            "core\t543448c932035c992b000019\tu1\twatchface\tWeather+\tDogan\t114\t1.4\tyes\temery\t\t\t\trebble:543448c932035c992b000019:1.4",
            "rebble\t52cc44e045ffdd31dd000180\tu2\twatchface\tYWeather\tYoung\t22449\t3.8-rbl1\tno\taplite\t\trebble:3.7\t3.8-rbl1\t",
            "rebble\t52cc44e045ffdd31dd000181\tu3\twatchface\tOdd\t\t0\t\tunknown\t\t\tfile:1.0\t\t",
        ).joinToString("\n")
        val a = args("weather", "--faces")
        val (out, err) = StoreCliText.searchText(body, a, "Pebble Time 2")
        assertEquals("Watchfaces for Pebble Time 2 (emery: runs emery, basalt, diorite, aplite) · page 1 · \"weather\"", out[0])
        assertEquals("✓ core:543448c932035c992b000019    Weather+ — Dogan · 114♥ · 1.4 · also rebble", out[1])
        assertEquals("✗ rebble:52cc44e045ffdd31dd000180  YWeather — Young · 22449♥ · 3.8-rbl1 · installed 3.7 · update 3.8-rbl1 (no build for this watch)", out[2])
        assertEquals("? rebble:52cc44e045ffdd31dd000181  Odd · 0♥ · installed 1.0 from file (compatibility unknown)", out[3])
        assertEquals("More: stoandl store search weather --faces --page 2", out[4])
        assertEquals("Listings from Pebble App Store (Core Devices); apps © their authors.", out[5])
        assertEquals(listOf("Rebble App Store didn't answer"), err)
        val (none, _) = StoreCliText.searchText("\tno\tcore=0", args("--all"), null)
        assertEquals(listOf("Watchfaces and apps for any watch · page 1", "No matches", "Listings from Pebble App Store (Core Devices); apps © their authors."), none)
    }

    @Test
    fun `info lines show the facts, the update and the description`() {
        val columns = listOf(
            "core", "31cfe29ecd814df4b5ca8bb4", "u", "watchface", "Quartz", "Dalpek", "5", "1.82", "yes", "emery,gabbro", "",
            "file:1.81", "", "rebble:31cfe29ecd814df4b5ca8bb4:1.80", "2026-11-01", "Faces", "health,configurable", "android",
            "https://example.com", "", "https://apps.repebble.com/31cfe29ecd814df4b5ca8bb4", "", "Fixes",
        )
        val lines = StoreCliText.infoText(columns.joinToString("\t") + "\nA face.\nTwo lines.")
        assertEquals("Quartz (watchface)", lines[0])
        assertTrue("  Version:           1.82 · installed 1.81 from file" in lines, lines.toString())
        assertTrue("  Builds:            emery, gabbro" in lines)
        assertTrue("  Needs a phone app: Android (stoandl can't run it)" in lines, lines.toString())
        assertTrue("  Also in:           Rebble App Store" in lines)
        assertTrue(lines.none { it.startsWith("  Source code") }, "an empty field is left out")
        assertEquals(listOf("", "  A face.", "  Two lines."), lines.takeLast(3))
        val upd = columns.toMutableList().apply { this[11] = "core:1.81"; this[12] = "1.82" }
        assertTrue("  Version:           1.82 · installed 1.81 · update: 1.81 → 1.82" in StoreCliText.infoText(upd.joinToString("\t") + "\n"))
    }

    @Test
    fun `updates lines and the refs --install sends`() {
        val body = "1000\trebble\nu1\tcore\t31cfe29ecd814df4b5ca8bb4\tQuartz\t1.81\t1.82\tyes\nu2\tcore\t52a207a0a38509f36600003c\tClipped\t3.2\t3.3\tno"
        val lines = StoreCliText.updatesText(body, nowMs = 1000_000L + 3 * 3600_000L)
        assertEquals("Checked 3 h ago (Rebble App Store didn't answer)", lines[0])
        assertEquals("  core:31cfe29ecd814df4b5ca8bb4  Quartz  1.81 → 1.82", lines[1])
        assertEquals("  core:52a207a0a38509f36600003c  Clipped  3.2 → 3.3 (no build for this watch)", lines[2])
        assertEquals(listOf("core:31cfe29ecd814df4b5ca8bb4"), StoreCliText.updateRefsOf(body), "not the one without a build for the watch")
        assertEquals(listOf("Checked just now", "No updates."), StoreCliText.updatesText("1000\t", 1000_000L))
        assertEquals(emptyList(), StoreCliText.updateRefsOf("1000\t"))
    }

    @Test
    fun `sources lines and how to turn the store on`() {
        val records = listOf(
            "core\tPebble App Store (Core Devices)\tyes\tappstore-api.repebble.com,assets.repebble.com",
            "rebble\tRebble App Store\tno\tappstore-api.rebble.io",
        )
        val on = StoreCliText.sourcesText(records, mapOf("store.enabled" to "true", "store.sources" to "core", "store.check_updates" to "false"))
        assertEquals("App store: on · stores: core (Pebble App Store (Core Devices)) · update check: off", on[0])
        assertEquals("✓ core    Pebble App Store (Core Devices)  appstore-api.repebble.com, assets.repebble.com", on[1])
        assertEquals("  rebble  Rebble App Store                 appstore-api.rebble.io", on[2])
        assertEquals(3, on.size)
        val off = StoreCliText.sourcesText(records, mapOf("store.enabled" to "false"))
        assertEquals("App store: off · stores: none chosen · update check: off", off[0])
        assertTrue(off.last().startsWith("Turn it on: stoandl daemon set store.sources core,rebble"))
    }

    @Test
    fun `the status line`() {
        assertNull(StoreCliText.statusLine(emptyMap(), null, 0), "an older daemon without the keys")
        assertEquals("Store: off", StoreCliText.statusLine(mapOf("store.enabled" to "false"), null, 0))
        assertEquals("Store: on, no store chosen (store.sources)", StoreCliText.statusLine(mapOf("store.enabled" to "true", "store.sources" to ""), null, 0))
        val cfg = mapOf("store.enabled" to "true", "store.sources" to "core, rebble")
        assertEquals("Store: on (Pebble App Store, Rebble App Store)", StoreCliText.statusLine(cfg, "none:Not checked yet", 0))
        assertEquals(
            "Store: on (Pebble App Store, Rebble App Store) · updates: 2 (checked 3 h ago)",
            StoreCliText.statusLine(cfg, "ok:0\t\na\nb", 3 * 3600_000L),
        )
    }

    @Test
    fun `store text reaches the terminal without control characters`() {
        val body = "1000\t\nu1\tcore\t31cfe29ecd814df4b5ca8bb4\tQu\u001B]8;;http://x\u0007artz\u009B2J\t1.81\t1.82\tyes"
        val lines = StoreCliText.updatesText(body, 1000_000L)
        assertEquals("  core:31cfe29ecd814df4b5ca8bb4  Qu]8;;http://xartz2J  1.81 → 1.82", lines[1])
        val info = StoreCliText.infoText("core\tid\tu\twatchface\tTi\u001Btle\n\u001B[2JA face.\r\nTwo\u0000 lines.")
        assertTrue(info.none { l -> l.any { it.code < 0x20 || it.code in 0x7F..0x9F } }, info.toString())
        assertEquals(listOf("", "  [2JA face.", "  Two lines."), info.takeLast(3))
    }
}
