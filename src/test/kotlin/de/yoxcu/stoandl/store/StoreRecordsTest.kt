package de.yoxcu.stoandl.store

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * From MopMonkee47's StoreControlTest (stoandl PR #4), for the records that replaced its JSON payloads: the
 * columns the GUI and the CLI read by position, including the empty and `unknown` values that mean "not known"
 * rather than "no".
 */
class StoreRecordsTest {
    private val weatherPlusCore = hit("543448c932035c992b000019", "Weather+", "1.4", listOf("aplite"),
        "https://assets.repebble.com/icons/543448c932035c992b000019.png")
    private val weatherPlusRebble = weatherPlusCore.copy(version = "1.4-rbl", listImage = "https://assets2.rebble.io/x")

    private fun hit(id: String, title: String, version: String?, binaries: List<String>, image: String?) = StoreHit(
        id = id, uuid = "606859d3-0af3-44b7-a63f-17c36e61b26a", title = title, author = "Dogan", type = "watchface",
        hearts = 114, version = version, binaries = binaries, listImage = image,
    )

    @Test
    fun `a search record has 14 columns in the documented order`() {
        val row = StoreRow("606859d3-0af3-44b7-a63f-17c36e61b26a", Offer(StoreSourceId.CORE, weatherPlusCore, true),
            listOf(Offer(StoreSourceId.REBBLE, weatherPlusRebble, true)))
        val cols = searchRecord(row, InstalledApp("rebble", "1.3", "543448c932035c992b000019"), null).split('\t')
        assertEquals(14, cols.size)
        assertEquals(listOf("core", "543448c932035c992b000019", "606859d3-0af3-44b7-a63f-17c36e61b26a", "watchface",
            "Weather+", "Dogan", "114", "1.4", "yes", "aplite", "https://assets.repebble.com/icons/543448c932035c992b000019.png",
            "rebble:1.3", "", "rebble:543448c932035c992b000019:1.4-rbl"), cols)
    }

    @Test
    fun `unknowns are unknown or empty, and the image is kept only on the offer's store's host`() {
        val bare = hit("aaaaaaaaaaaaaaaaaaaaaaaa", "Bare", null, emptyList(), "https://assets2.rebble.io/x")
        val cols = searchRecord(StoreRow("", Offer(StoreSourceId.CORE, bare, null), emptyList()), null, null).split('\t')
        assertEquals(14, cols.size)
        assertEquals("", cols[7], "no version")
        assertEquals("unknown", cols[8], "fits unknown, not no")
        assertEquals("", cols[9])
        assertEquals("", cols[10], "Rebble's picture host isn't Core's")
        assertEquals(listOf("", "", ""), cols.subList(11, 14))
        assertEquals("no", searchRecord(StoreRow("", Offer(StoreSourceId.CORE, bare, false), emptyList()), null, null).split('\t')[8])
    }

    @Test
    fun `tabs and line breaks are folded, and a semicolon can't split also`() {
        val odd = weatherPlusCore.copy(title = "Tab\there\r\nnew\nline", author = "A\rB")
        val other = weatherPlusRebble.copy(version = "1;2")
        val line = searchRecord(StoreRow("u", Offer(StoreSourceId.CORE, odd, true), listOf(Offer(StoreSourceId.REBBLE, other, true))), null, null)
        val cols = line.split('\t')
        assertEquals(14, cols.size)
        assertEquals("Tab here new line", cols[4])
        assertEquals("A B", cols[5])
        assertEquals("rebble:543448c932035c992b000019:1,2", cols[13])
    }

    @Test
    fun `a detail is 23 columns, then the description verbatim`() {
        val app = parseDetailResponse(storeFixture("rebble-detail.json"))!!
        val record = detailRecord(StoreSourceId.REBBLE, app, false, InstalledApp("file", "3.1", null), null,
            listOf(Offer(StoreSourceId.CORE, weatherPlusCore.copy(id = "52a207a0a38509f36600003c", version = "3.2"), true)))
        val firstLine = record.substringBefore('\n')
        val cols = firstLine.split('\t')
        assertEquals(23, cols.size)
        assertEquals(app.description, record.substringAfter('\n'), "verbatim, line breaks and all")
        assertEquals(listOf("rebble", "52a207a0a38509f36600003c", "4b92dabd-6f7d-462c-879b-e21ae0dd69ef", "watchface", "Clipped",
            "Jnm", "1088", "3.2", "no", "aplite,basalt,chalk", "https://assets2.rebble.io/exact/144x144/L91W5NXTCKaDirw4KtQA",
            "file:3.1", "", "core:52a207a0a38509f36600003c:3.2"), cols.take(14))
        assertEquals("Sat, 14 May 2016 08:13:24 GMT", cols[14])
        assertEquals("Faces", cols[15])
        assertEquals("configurable", cols[16])
        assertEquals("", cols[17], "no companion")
        assertEquals("", cols[18], "no website")
        assertEquals("https://github.com/Jnmattern/Clipped_2.0", cols[19])
        assertEquals("https://apps.rebble.io/application/52a207a0a38509f36600003c", cols[20])
        assertEquals("https://assets2.rebble.io/exact/144x168/L91W5NXTCKaDirw4KtQA", cols[21])
        assertEquals("Added option for BT Alerts", cols[22])

        val core = parseDetailResponse(storeFixture("core-detail.json"))!!
        val coreCols = detailRecord(StoreSourceId.CORE, core, true, null, null, emptyList()).substringBefore('\n').split('\t')
        assertEquals(23, coreCols.size)
        assertEquals("configurable,health,location", coreCols[16])
        assertEquals("https://apps.repebble.com/31cfe29ecd814df4b5ca8bb4", coreCols[20])
        assertEquals(2, coreCols[21].split(',').size)
        assertEquals(1, coreCols[22].lines().size, "release notes folded to one line")
    }

    @Test
    fun `the store page is built when the store's link isn't on its own site`() {
        val app = parseDetailResponse(storeFixture("rebble-detail.json"))!!.copy(shareLink = "https://evil.example/x")
        assertEquals("https://apps.rebble.io/application/52a207a0a38509f36600003c", storePageLink(StoreSources.REBBLE, app))
    }

    @Test
    fun `an update only from the store the app was installed from, when the version differs`() {
        assertEquals("1.82", updateFor(StoreSourceId.CORE, "1.82", InstalledApp("core", "1.81", "x")))
        assertNull(updateFor(StoreSourceId.CORE, "1.81", InstalledApp("core", "1.81", "x")), "same version")
        assertNull(updateFor(StoreSourceId.CORE, "1.82", InstalledApp("rebble", "1.81", "x")), "another store")
        assertNull(updateFor(StoreSourceId.CORE, "1.82", InstalledApp("file", "1.81", null)), "a file")
        assertNull(updateFor(StoreSourceId.CORE, "1.82", null), "not installed")
        assertNull(updateFor(StoreSourceId.CORE, null, InstalledApp("core", "1.81", "x")), "no version known")
    }

    @Test
    fun `an update record has 7 columns`() {
        assertEquals("770c45ec-5c7d-4198-8334-d261ec515ffb\tcore\t31cfe29ecd814df4b5ca8bb4\tQuartz by Dalpek\t1.81\t1.82\tunknown",
            updatesRecord(StoreUpdate("770c45ec-5c7d-4198-8334-d261ec515ffb", StoreSourceId.CORE, "31cfe29ecd814df4b5ca8bb4",
                "Quartz by Dalpek", "1.81", "1.82", null)))
    }
}
