package de.yoxcu.stoandl.testutil

import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * A private dbus-daemon for [body], which gets its address: a fake system service exports itself there and the
 * code under test connects with [connect]. Skipped (not failed) where dbus-daemon isn't installed. With
 * [activates] (a bus name to a file), the bus can D-Bus-activate that name, and its activation touches that file
 * (it never takes the name).
 */
fun withPrivateBus(activates: Pair<String, File>? = null, body: (address: String) -> Unit) {
    val daemon = listOf("/usr/bin/dbus-daemon", "/bin/dbus-daemon").map(::File).firstOrNull { it.canExecute() }
    assumeTrue(daemon != null, "dbus-daemon not installed")
    val dir = kotlin.io.path.createTempDirectory("stoandl-bus").toFile()
    // Only our own service directory, never the host's.
    val services = File(dir, "services").apply { mkdirs() }
    activates?.let { (name, marker) ->
        File(services, "$name.service").writeText("[D-BUS Service]\nName=$name\nExec=/bin/sh -c 'touch ${marker.path}'\n")
    }
    val config = File(dir, "bus.conf").apply {
        writeText(
            """<!DOCTYPE busconfig PUBLIC "-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN"
             "http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd">
            <busconfig>
              <type>session</type>
              <listen>unix:dir=${dir.path}</listen>
              <servicedir>${services.path}</servicedir>
              <policy context="default">
                <allow send_destination="*" eavesdrop="true"/>
                <allow eavesdrop="true"/>
                <allow own="*"/>
              </policy>
            </busconfig>""".trimIndent(),
        )
    }
    val proc = ProcessBuilder(daemon!!.path, "--config-file=${config.path}", "--nofork", "--print-address=1")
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
