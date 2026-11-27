package de.yoxcu.stoandl.firmware

import de.yoxcu.stoandl.config.StoandlConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/**
 * The firmware loop beside the fresh-connect check. A mistake installs twice in one window, never again after
 * a settings change, spins on a wait that ends a moment early, or misses a window that runs past midnight.
 * Driven through a fake clock: each wait moves it to the deadline (or just short of it).
 */
class FirmwareCheckLoopTest {
    private val config = MutableStateFlow(
        StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false)
            .copy(firmwareGithub = true, firmwareAutoUpdate = true, firmwareAutoUpdateWindow = "02:00-05:00"),
    )
    private val clock = AtomicLong()

    /** The deadline of every wait, and the clock at every check, in UTC. */
    private val waits = CopyOnWriteArrayList<LocalDateTime>()
    private val runs = CopyOnWriteArrayList<LocalDateTime>()

    @Test
    fun oncePerOpening() = runBlocking {
        val job = loop(start = day.withHour(3), waitsBeforeHang = 2)
        awaitWaits(3)
        job.cancelAndJoin()
        // Started inside the window: it runs at once, then each time the window opens.
        assertEquals(listOf(day.withHour(3), day.plusDays(1).withHour(2), day.plusDays(2).withHour(2)), runs)
        assertEquals(listOf(day.plusDays(1).withHour(2), day.plusDays(2).withHour(2), day.plusDays(3).withHour(2)), waits)
    }

    @Test
    fun aWaitThatEndsEarlyWaitsAgain() = runBlocking {
        val job = loop(start = day.withHour(1), waitsBeforeHang = 3, earlyMs = { n -> if (n == 0) 1_000 else 0 })
        awaitWaits(4)
        job.cancelAndJoin()
        assertEquals(listOf(day.withHour(2), day.plusDays(1).withHour(2)), runs)
        assertEquals(
            listOf(day.withHour(2), day.withHour(2), day.plusDays(1).withHour(2), day.plusDays(2).withHour(2)),
            waits,
            "one more wait for the same opening, no spin",
        )
    }

    @Test
    fun aWindowPastMidnight() = runBlocking {
        config.value = config.value.copy(firmwareAutoUpdateWindow = "23:00-02:00")
        var job = loop(start = day.withHour(22), waitsBeforeHang = 1)
        awaitWaits(2)
        job.cancelAndJoin()
        assertEquals(listOf(day.withHour(23)), runs)
        assertEquals(listOf(day.withHour(23), day.plusDays(1).withHour(23)), waits)

        // At 01:00 the window that opened yesterday at 23:00 holds: it runs at once.
        runs.clear()
        waits.clear()
        job = loop(start = day.withHour(1), waitsBeforeHang = 0)
        awaitWaits(1)
        job.cancelAndJoin()
        assertEquals(listOf(day.withHour(1)), runs)
        assertEquals(listOf(day.withHour(23)), waits)
    }

    @Test
    fun aSettingsChangeRePlans() = runBlocking {
        config.value = config.value.copy(firmwareAutoUpdate = false)
        val job = loop(start = day.withHour(3), waitsBeforeHang = 0)
        awaitWaits(1)
        assertEquals(listOf(day.plusDays(1).withHour(3)), waits, "auto off: the daily check")

        config.value = config.value.copy(firmwareNotify = !config.value.firmwareNotify)
        delay(200)
        assertEquals(1, waits.size, "another key doesn't re-plan")

        // Turned on inside the window: it runs now, then waits for tomorrow's opening.
        config.value = config.value.copy(firmwareAutoUpdate = true)
        awaitWaits(2)
        assertEquals(listOf(day.withHour(3)), runs)
        assertEquals(day.plusDays(1).withHour(2), waits.last())

        // A new end, the same opening: re-planned, not run again.
        config.value = config.value.copy(firmwareAutoUpdateWindow = "02:00-06:00")
        awaitWaits(3)
        delay(100)
        job.cancelAndJoin()
        assertEquals(1, runs.size)
    }

    @Test
    fun withoutAWindowItRunsDaily() = runBlocking {
        config.value = config.value.copy(firmwareAutoUpdateWindow = "")
        val job = loop(start = day.withHour(12), waitsBeforeHang = 2)
        awaitWaits(3)
        job.cancelAndJoin()
        // Not at once: the fresh-connect check covers that.
        assertEquals(listOf(day.plusDays(1).withHour(12), day.plusDays(2).withHour(12)), runs)
    }

    /** Start the loop at [start]. Each wait moves the clock to its deadline less [earlyMs] (by the wait's
     *  index), until [waitsBeforeHang] waits have passed; the one after that never ends. */
    private fun CoroutineScope.loop(start: LocalDateTime, waitsBeforeHang: Int, earlyMs: (Int) -> Long = { 0 }): Job {
        clock.set(ms(start))
        return launch {
            firmwareCheckLoop(
                config = config,
                intervalMs = 1.days.inWholeMilliseconds,
                nowMs = clock::get,
                waitUntil = { deadline ->
                    val n = waits.size
                    waits.add(at(deadline))
                    if (n >= waitsBeforeHang) awaitCancellation()
                    clock.set(deadline - earlyMs(n))
                },
                zone = { ZoneOffset.UTC },
            ) { runs.add(at(clock.get())) }
        }
    }

    private suspend fun awaitWaits(n: Int) = withTimeout(5.seconds) {
        while (waits.size < n) delay(10)
        delay(100)
        assertEquals(n, waits.size)
    }

    private companion object {
        val day: LocalDateTime = LocalDateTime.of(2026, 11, 27, 0, 0)

        fun ms(t: LocalDateTime) = t.toInstant(ZoneOffset.UTC).toEpochMilli()
        fun at(ms: Long): LocalDateTime = LocalDateTime.ofEpochSecond(ms / 1000, 0, ZoneOffset.UTC)
    }
}
