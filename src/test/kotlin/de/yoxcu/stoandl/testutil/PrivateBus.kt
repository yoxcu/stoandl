package de.yoxcu.stoandl.testutil

import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * A private dbus-daemon for [body], which gets its address: a fake system service exports itself there and the
 * code under test connects with [connect]. Skipped (not failed) where dbus-daemon isn't installed.
 */
fun withPrivateBus(body: (address: String) -> Unit) {
    val daemon = listOf("/usr/bin/dbus-daemon", "/bin/dbus-daemon").map(::File).firstOrNull { it.canExecute() }
    assumeTrue(daemon != null, "dbus-daemon not installed")
    val dir = kotlin.io.path.createTempDirectory("stoandl-bus").toFile()
    val proc = ProcessBuilder(daemon!!.path, "--session", "--nofork", "--print-address=1", "--address=unix:dir=${dir.path}")
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    try {
        val address = proc.inputStream.bufferedReader().readLine()
        assumeTrue(!address.isNullOrBlank(), "dbus-daemon didn't start")
        body(address)
    } finally {
        proc.destroy()
        proc.waitFor(5, TimeUnit.SECONDS)
        dir.deleteRecursively()
    }
}

/** A private connection to the bus at [address]. */
fun connect(address: String): DBusConnection =
    DBusConnectionBuilder.forAddress(address).withShared(false).build() as DBusConnection
