package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.testutil.strictStub
import de.yoxcu.stoandl.testutil.unexpected
import io.rebble.libpebblecommon.connection.ActiveDevice
import io.rebble.libpebblecommon.connection.FirmwareUpdateCheckResult
import io.rebble.libpebblecommon.connection.KnownPebbleDevice
import io.rebble.libpebblecommon.connection.RealConnectingKnownPebbleDevice
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareUpdateTrigger
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareUpdater.FirmwareUpdateStatus
import io.rebble.libpebblecommon.metadata.WatchColor
import io.rebble.libpebblecommon.metadata.WatchHardwarePlatform
import io.rebble.libpebblecommon.services.FirmwareVersion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * The `ListWatches` record the CLI and the GUI read by position: its first four fields stay where they
 * were, and the case colour, shape and a firmware install's reboot come after them. The GUI draws the case
 * from these fields alone (no colour table of its own), so a wrong one shows a wrong watch without any error.
 */
class WatchRecordTest {
    @Test
    fun `a two-colour case gives colour and accent`() {
        assertEquals(
            listOf("Pebble Time 2", "disconnected", "", "", "#000000", "#ff0000", "rect", ""),
            fields(known(WatchColor.PebbleTime2BlackRed)),
        )
    }

    @Test
    fun `a one-colour case has no accent`() {
        assertEquals(listOf("#d4b36a", "", "rect"), fields(known(WatchColor.TimeSteelGold)).subList(4, 7))
    }

    @Test
    fun `Time Round and Round 2 cases are round`() {
        assertEquals("round", fields(known(WatchColor.TimeRoundRoseGold14))[6])
        assertEquals("round", fields(known(WatchColor.PebbleRound2Gold))[6])
    }

    @Test
    fun `a round watch is round whatever its colour says`() {
        for (color in listOf(null, WatchColor.Unknown, WatchColor.Pebble2DuoBlack)) {
            assertEquals("round", fields(known(color, platform = WatchHardwarePlatform.PEBBLE_SPALDING_PVT))[6], "color=$color")
            assertEquals("round", fields(known(color, platform = WatchHardwarePlatform.CORE_GETAFIX_DVT2))[6], "color=$color")
        }
        // And a rectangular one rect, though its colour code belongs to a Time Round.
        assertEquals("rect", fields(known(WatchColor.TimeRoundRoseGold14, platform = WatchHardwarePlatform.CORE_OBELIX_PVT))[6])
    }

    @Test
    fun `no colour or an unknown one leaves colour and accent empty`() {
        for (color in listOf(null, WatchColor.Unknown)) {
            assertEquals(listOf("", "", "rect", ""), fields(known(color)).subList(4, 8), "color=$color")
        }
    }

    @Test
    fun `a watch rebooting for an install says so`() {
        val install = connecting(FirmwareUpdateStatus.WaitingForReboot(found("v4.47.3"), FirmwareUpdateTrigger.Ui))
        assertEquals(listOf("connecting", "reboot:v4.47.3"), fields(install).let { listOf(it[1], it[7]) })
        val downgrade = connecting(
            FirmwareUpdateStatus.WaitingForReboot(found("v4.41.1"), FirmwareUpdateTrigger.Sideload, viaPrf = true),
        )
        assertEquals("prf:v4.41.1", fields(downgrade)[7])
        assertEquals(listOf("connecting", ""), fields(connecting(null)).let { listOf(it[1], it[7]) })
    }

    @Test
    fun `a nickname names the watch`() {
        assertEquals("Desk", fields(known(WatchColor.Time2Gold, nickname = "Desk"))[0])
    }

    private fun fields(d: io.rebble.libpebblecommon.connection.PebbleDevice) = watchRecord(d).split('\t')

    /** [platform] UNKNOWN: a watch whose hardware isn't known yet, so the colour's platform decides the shape. */
    private fun known(
        color: WatchColor?,
        nickname: String? = null,
        platform: WatchHardwarePlatform = WatchHardwarePlatform.UNKNOWN,
    ) = strictStub<KnownPebbleDevice> { method, _ ->
        when (method) {
            "getWatchType" -> platform
            "getName" -> "Pebble Time 2"
            "getNickname" -> nickname
            "displayName" -> nickname ?: "Pebble Time 2"
            "getColor" -> color
            else -> unexpected("KnownPebbleDevice", method)
        }
    }

    private fun connecting(rebooting: FirmwareUpdateStatus.WaitingForReboot?) = RealConnectingKnownPebbleDevice(
        knownDevice = known(WatchColor.PebbleTime2BlackRed),
        activeDevice = strictStub<ActiveDevice>(),
        negotiating = false,
        rebootingForFirmwareUpdate = rebooting,
    )

    private fun found(tag: String) = FirmwareUpdateCheckResult.FoundUpdate(
        version = FirmwareVersion.from(
            tag, isRecovery = false, gitHash = "", timestamp = Instant.DISTANT_PAST, isDualSlot = true, isSlot0 = true,
        )!!,
        url = "", notes = "", installsDirectly = false,
    )
}
