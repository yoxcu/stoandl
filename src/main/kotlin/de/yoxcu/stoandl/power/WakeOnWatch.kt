package de.yoxcu.stoandl.power

import de.yoxcu.stoandl.util.openPrivateSystemBus
import de.yoxcu.stoandl.util.unwrapVariant
import io.github.oshai.kotlinlogging.KotlinLogging
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

private val log = KotlinLogging.logger {}

/**
 * Lets a connected watch wake the suspended phone (BlueZ `Device1.WakeAllowed`), so a watch that drops out of
 * range reconnects while the phone sleeps instead of at its next long wake.
 *
 * On a kernel that keeps Bluetooth links across suspend (Mode B, [docs/deep-sleep.md]) the controller scans
 * while suspended only for devices flagged for remote wakeup. Unflagged, a watch that lost the link was never
 * looked for between wakes: on 2026-12-05 it came back in range at 08:20 and reconnected at 08:30, 10 s after
 * the power key, the phone's 1.5 s Wi-Fi wakes being too short to catch its advertising.
 *
 * Only on Mode B: a stock kernel drops every link at suspend, and a wake-flagged watch advertising right after
 * would wake the phone (or a laptop) at once, every suspend. There nothing is touched, so a flag the user set
 * stays as it is. Mainline BlueZ offers `WakeAllowed` only for devices with a wake-capable profile (HID); a
 * Pebble needs a BlueZ that allows it for bonded LE devices (the op6 build's op6-0003). Without one the set
 * fails, and that is logged at WARN once per run, since reconnects then wait for the phone to be awake.
 *
 * Set on every fresh connect, not only after a pair: a re-pair makes a new BlueZ device object with the flag
 * off, and a watch paired before this existed gets it too. It costs one property read per connect.
 */
internal class WakeOnWatch(private val access: WakeAllowedAccess = BluezWakeAllowed) {
    enum class Outcome { ALREADY, SET, FAILED }

    private val warned = AtomicBoolean(false)

    /** Flags [devicePath] (a BlueZ device object) for remote wakeup unless it already is. Blocking D-Bus. */
    fun ensure(devicePath: String): Outcome {
        if (access.get(devicePath) == true) return Outcome.ALREADY
        return try {
            access.set(devicePath)
            log.info { "Watch $devicePath may now wake the phone (BlueZ WakeAllowed): it reconnects while the phone sleeps" }
            Outcome.SET
        } catch (e: Exception) {
            val line = "Can't let the watch wake the phone: BlueZ refused WakeAllowed on $devicePath (${e.message}). " +
                "A watch that drops out of range reconnects only while the phone is awake; this needs a BlueZ that " +
                "allows WakeAllowed for bonded LE devices"
            if (warned.compareAndSet(false, true)) log.warn { line } else log.debug { line }
            Outcome.FAILED
        }
    }

    companion object {
        /** The op6 kernel's Mode B switch (`hci_qca`, bt-0005); read-only at runtime. */
        const val KEEP_LINKS_PARAM = "/sys/module/hci_uart/parameters/qca_keep_links_on_suspend"

        /** Whether the module parameter's text says links are kept across suspend; absent means no. */
        fun keepsLinksAcrossSuspend(param: String?): Boolean = when (param?.trim()) {
            "Y", "y", "1" -> true
            else -> false
        }

        /** A [WakeOnWatch] when this kernel keeps links across suspend, else null (logged at DEBUG). */
        fun forThisKernel(): WakeOnWatch? {
            val param = try { File(KEEP_LINKS_PARAM).readText() } catch (_: Exception) { null }
            if (keepsLinksAcrossSuspend(param)) return WakeOnWatch()
            log.debug { "Not letting the watch wake the phone: the kernel drops Bluetooth links at suspend ($KEEP_LINKS_PARAM: ${param?.trim() ?: "absent"})" }
            return null
        }
    }
}

/** Read and set a BlueZ device's `WakeAllowed`; an interface so the rule is testable without a bus. */
internal interface WakeAllowedAccess {
    /** The current value; null when it can't be read (no such property on this BlueZ, device gone). */
    fun get(devicePath: String): Boolean?
    /** Sets it to true; throws on refusal. */
    fun set(devicePath: String)
}

private object BluezWakeAllowed : WakeAllowedAccess {
    private const val BLUEZ = "org.bluez"
    private const val DEVICE1 = "org.bluez.Device1"

    override fun get(devicePath: String): Boolean? = try {
        withProps(devicePath) { unwrapVariant(it.Get<Any>(DEVICE1, "WakeAllowed")) as? Boolean }
    } catch (_: Exception) {
        null
    }

    override fun set(devicePath: String) =
        withProps(devicePath) { it.Set(DEVICE1, "WakeAllowed", Variant(true, "b")) }

    private fun <T> withProps(devicePath: String, block: (Properties) -> T): T {
        val conn = openPrivateSystemBus()
        try {
            return block(conn.getRemoteObject(BLUEZ, devicePath, Properties::class.java))
        } finally {
            try { conn.disconnect() } catch (_: Exception) {}
        }
    }
}
