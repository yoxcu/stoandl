package de.yoxcu.stoandl.developer

import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.connection.ConnectedPebble
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import kotlinx.coroutines.runBlocking

private val log = KotlinLogging.logger {}

/**
 * Bridge libpebble3's developer connection so the Pebble SDK (`pebble install --phone <ip>` /
 * CloudPebble's "phone" mode) can install and live-debug watchapps through stoandl over BLE — the
 * same thing the official phone app's developer connection does.
 *
 * libpebble3 already implements the whole feature: every [ConnectedPebbleDevice] is a
 * `ConnectedPebble.DevConnection`, and `startDevConnection()` spins up a Ktor WebSocket server that
 * relays raw Pebble-protocol frames to/from the watch and handles `.pbw` installs + PKJS log
 * streaming. The transport picks the **LAN server (port 9000)** rather than the CloudPebble proxy
 * because stoandl pins `WatchConfig.lanDevConnection = true` (stoandl has no Rebble token, so the
 * proxy is useless). So this is pure wiring: drive the start/stop suspend calls and read the
 * `devConnectionActive` and `devConnectionError` state. libpebble3 keeps a started connection across the
 * watch's reconnects (its in-memory resumer re-arms it on each new link) until it is stopped, so a daemon
 * start is the only time `developer.autostart` has to start it. One whose start failed is not re-armed
 * (fork): the server never comes up on its own after a start that reported an error.
 *
 * Each method returns a status-prefixed string mirroring the other control classes: `ok:<...>`,
 * `notready:<msg>` (no watch), or `error:<msg>`.
 *
 * Security note: libpebble3's LAN server binds `0.0.0.0:9000` (all interfaces) with no auth, so
 * anyone on the network can install apps and relay protocol traffic to the watch while it's running.
 * It's therefore off by default and started explicitly (`stoandl developer start`, or the opt-in
 * `developer.autostart` config); the CLI prints the warning.
 */
class DeveloperControl(
    /** The connected watch's developer connection (a [ConnectedPebbleDevice]), or null without one. */
    private val device: () -> ConnectedPebble.DevConnection?,
) {
    /**
     * Start the LAN developer-connection server (port 9000). The server lives in the watch's
     * per-connection scope; libpebble3 re-arms it on each reconnect until [stop]. One that already runs
     * is left alone: a second start would launch a second server job next to it (restarting the
     * server under a connected SDK client, the first job left holding the port). The fork's start returns
     * once the server listens or its bind failed, so a taken port answers here. Returns `ok:9000`,
     * `notready:<msg>` (no watch), or `error:<msg>`.
     */
    fun start(): String {
        val dev = device() ?: return "notready:No watch connected"
        // An error means it isn't running, whatever devConnectionActive says: that one follows the server's
        // end a moment later.
        if (dev.devConnectionActive.value && dev.devConnectionError.value == null) return "ok:9000"
        return try {
            runBlocking { dev.startDevConnection() }
            dev.devConnectionError.value?.let {
                log.warn { "Developer connection failed: $it" }
                return "error:${it.lines().first()}"
            }
            log.info { "Developer connection started (LAN WebSocket server on 0.0.0.0:9000)" }
            "ok:9000"
        } catch (e: Exception) {
            log.warn(e) { "startDevConnection failed" }
            "error:${e.message ?: "failed to start developer connection"}"
        }
    }

    /** Stop the developer-connection server. Returns `ok:`, `notready:<msg>`, or `error:<msg>`. */
    fun stop(): String {
        val dev = device() ?: return "notready:No watch connected"
        return try {
            runBlocking { dev.stopDevConnection() }
            log.info { "Developer connection stopped" }
            "ok:"
        } catch (e: Exception) {
            log.warn(e) { "stopDevConnection failed" }
            "error:${e.message ?: "failed to stop developer connection"}"
        }
    }

    /** Report whether the server is running: `ok:active`, `ok:inactive`, `error:<msg>` when it isn't
     *  because its last start failed (libpebble3's `devConnectionError`, e.g. port 9000 taken; kept until
     *  the next start or stop), or `notready:<msg>`. The error comes first: `devConnectionActive` follows
     *  the server's end a moment later. */
    fun status(): String {
        val dev = device() ?: return "notready:No watch connected"
        dev.devConnectionError.value?.let { return "error:${it.lines().first()}" }
        return if (dev.devConnectionActive.value) "ok:active" else "ok:inactive"
    }
}
