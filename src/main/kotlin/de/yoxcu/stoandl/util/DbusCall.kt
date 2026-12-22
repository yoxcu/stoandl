package de.yoxcu.stoandl.util

import kotlinx.coroutines.runInterruptible
import org.freedesktop.dbus.DBusAsyncReply
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.Error as DBusError
import kotlin.time.Duration

/** The D-Bus error a call was answered with, by its [name]. */
internal class DbusCallError(val name: String, message: String?) : Exception(message)

/** [method] on [obj], waiting up to [timeout]: its reply, or null without one in time; a D-Bus error throws
 *  [DbusCallError]. Read from the reply message, not through a proxy: dbus-java keeps an error's name only for
 *  the few it has a class for, never a service's own, so a proxy's exception can't tell which one it was. */
internal suspend fun callWithReply(
    conn: DBusConnection, obj: DBusInterface, method: String, timeout: Duration, vararg args: Any,
): DBusAsyncReply<*>? {
    val reply = try {
        conn.callMethodAsync(obj, method, *args)
    } catch (e: DBusExecutionException) {
        throw DbusCallError(e.javaClass.name, e.message)
    }
    val deadline = System.nanoTime() + timeout.inWholeNanoseconds
    val answer = runInterruptible {
        while (!reply.call.hasReply()) {
            val left = (deadline - System.nanoTime()) / 1_000_000
            if (left <= 0) return@runInterruptible null
            // getReply swallows an interrupt (it re-sets the flag), so a cancellation is checked here.
            if (Thread.interrupted()) throw InterruptedException()
            reply.call.getReply(left)
        }
        reply.call.getReply()
    } ?: return null
    if (answer is DBusError) throw DbusCallError(answer.name.orEmpty(), answer.exception.message)
    return reply
}
