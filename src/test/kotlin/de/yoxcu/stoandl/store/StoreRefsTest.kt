@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.store

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.uuid.Uuid

class StoreRefsTest {
    private val id = "52a207a0a38509f36600003c"

    @Test
    fun `a store id, in a store or not`() {
        assertEquals(StoreRef.ById(StoreSourceId.CORE, id), parseStoreRef("core:$id"))
        assertEquals(StoreRef.ById(StoreSourceId.REBBLE, id), parseStoreRef(" rebble:${id.uppercase()} "))
        assertEquals(StoreRef.ById(null, id), parseStoreRef(id))
        assertEquals(StoreRef.ById(null, id), parseStoreRef(id.uppercase()))
        assertEquals(StoreRef.ById(null, id), parseStoreRef("pebble://appstore/$id"))
    }

    @Test
    fun `a store's web links name that store`() {
        assertEquals(StoreRef.ById(StoreSourceId.CORE, id), parseStoreRef("https://apps.repebble.com/$id"))
        assertEquals(StoreRef.ById(StoreSourceId.CORE, id), parseStoreRef("https://apps.repebble.com/en_US/$id"))
        assertEquals(StoreRef.ById(StoreSourceId.CORE, id), parseStoreRef("https://apps.repebble.com/application/$id?x=1"))
        assertEquals(StoreRef.ById(StoreSourceId.REBBLE, id), parseStoreRef("https://apps.rebble.io/application/$id"))
        assertEquals(StoreRef.ById(StoreSourceId.REBBLE, id), parseStoreRef("https://apps.rebble.io/en_US/application/$id"))
        assertEquals(StoreRef.ById(StoreSourceId.REBBLE, id), parseStoreRef("https://apps.rebble.io/en_US/applications/$id/"))
    }

    @Test
    fun `a uuid`() {
        val uuid = "4b92dabd-6f7d-462c-879b-e21ae0dd69ef"
        assertEquals(StoreRef.ByUuid(Uuid.parse(uuid)), parseStoreRef(uuid))
        assertEquals(StoreRef.ByUuid(Uuid.parse(uuid)), parseStoreRef(uuid.uppercase()))
    }

    @Test
    fun `junk is refused`() {
        listOf(
            "", "  ", "weather", "52a207a0a38509f36600003", "52a207a0a38509f36600003cz", "apple:$id", "core:",
            "core:weather", "pebble://appstore/weather", "http://apps.rebble.io/application/$id",
            "https://apps.rebble.io/en_US/$id", "https://evil.example/application/$id",
            "https://user@apps.rebble.io/application/$id", "https://apps.rebble.io:8443/application/$id",
            "file:///tmp/app.pbw", "/tmp/app.pbw",
        ).forEach { assertNull(parseStoreRef(it), "'$it' isn't a store ref") }
    }
}
