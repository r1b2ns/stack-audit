package io.github.r1b2ns.stackaudit

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.r1b2ns.stackaudit.db.StackAuditDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

class StackAuditTest {
    private val now = 1_700_000_000_000L
    private val signer = TestSigner()

    private fun start(configure: StackAuditConfig.Builder.() -> Unit = {}) {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), StackAuditDatabase.Schema)
        StackAudit.start(StackAuditConfig.build(configure), driver, PlainCipher, Dispatchers.IO) { now }
    }

    @AfterTest
    fun tearDown() = runBlocking { StackAudit.stop() }

    @Test
    fun startRecordsStartedMarkerAndIgnoresSecondStart() =
        runBlocking<Unit> {
            start()
            start { access = Access.Hidden }
            StackAudit.flush()
            assertEquals(Access.Open, StackAudit.config?.access)
            assertEquals(listOf("StackAudit started"), StackAudit.events().first().map { it.title })
        }

    private class CountingProbe : ResourceProbe {
        override val cores: Int = 1
        var reads = 0

        override fun read(): ProbeReading = ProbeReading(cpuNanos = reads * 1_000_000L, memoryBytes = 100L + reads++)
    }

    private fun startWithProbe(
        probe: ResourceProbe,
        clock: () -> Long = { now },
        configure: StackAuditConfig.Builder.() -> Unit = {},
    ) {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), StackAuditDatabase.Schema)
        StackAudit.start(StackAuditConfig.build(configure), driver, PlainCipher, Dispatchers.IO, probe, clock)
    }

    @Test
    fun resourcesArePublishedWhileStartedAndClearedOnStop() =
        runBlocking<Unit> {
            assertTrue(StackAudit.resources.first().isEmpty())
            startWithProbe(CountingProbe())
            val samples = StackAudit.resources.first { it.isNotEmpty() }
            assertEquals(100L, samples.first().memoryBytes)
            StackAudit.stop()
            assertTrue(StackAudit.resources.first().isEmpty())
        }

    @Test
    fun resourcesStayOffWhenDisabled() =
        runBlocking<Unit> {
            val probe = CountingProbe()
            startWithProbe(probe) { resources = ResourceMonitoring(enabled = false) }
            StackAudit.flush()
            assertEquals(0, probe.reads)
            assertTrue(StackAudit.resources.first().isEmpty())
        }

    private class FakeWatcher {
        var emit: ((PressureSignal) -> Unit)? = null
        var stopped = false

        fun watch(onPressure: (PressureSignal) -> Unit): Watch {
            emit = onPressure
            return Watch { stopped = true }
        }
    }

    private class FixedProbe : ResourceProbe {
        override val cores: Int = 1

        override fun read(): ProbeReading = ProbeReading(null, 157_800_000)
    }

    @Test
    fun memoryPressureIsRecordedAsAResourceEvent() =
        runBlocking<Unit> {
            val watcher = FakeWatcher()
            val original = StackAudit.pressureWatcher
            StackAudit.pressureWatcher = watcher::watch
            try {
                startWithProbe(FixedProbe()) { resources = ResourceMonitoring(interval = 1.hours, history = 1.hours) }
                StackAudit.resources.first { it.isNotEmpty() }
                watcher.emit?.invoke(PressureSignal(PressureLevel.Low, "onTrimMemory(RUNNING_LOW)"))
                StackAudit.flush()
                val events = StackAudit.events(Category.Resource).first()
                assertEquals(listOf("Memory pressure (low) at 157.8 MB"), events.map { it.title })
                val payload = StackAudit.event(events.single().id)?.payload as ResourcePayload
                assertEquals("onTrimMemory(RUNNING_LOW)", payload.signal)
                assertEquals(157_800_000L, payload.memoryBytes)
                StackAudit.stop()
                assertTrue(watcher.stopped)
            } finally {
                StackAudit.pressureWatcher = original
            }
        }

    @Test
    fun memoryPressureRespectsTheRecordingToggle() =
        runBlocking<Unit> {
            val watcher = FakeWatcher()
            val original = StackAudit.pressureWatcher
            StackAudit.pressureWatcher = watcher::watch
            try {
                startWithProbe(FixedProbe())
                StackAudit.setRecording(Category.Resource, false)
                watcher.emit?.invoke(PressureSignal(PressureLevel.Critical, "onLowMemory"))
                StackAudit.flush()
                assertTrue(StackAudit.events(Category.Resource).first().isEmpty())
                StackAudit.setRecording(Category.Resource, true)
            } finally {
                StackAudit.pressureWatcher = original
            }
        }

    @Test
    fun noPressureWatchWhenMonitoringIsOff() =
        runBlocking<Unit> {
            val watcher = FakeWatcher()
            val original = StackAudit.pressureWatcher
            StackAudit.pressureWatcher = watcher::watch
            try {
                startWithProbe(FixedProbe()) { resources = ResourceMonitoring(enabled = false) }
                assertEquals(null, watcher.emit)
            } finally {
                StackAudit.pressureWatcher = original
            }
        }

    @Test
    fun samplingStartsOnlyOnceTheAppIsInTheForeground() =
        runBlocking<Unit> {
            var emit: ((Boolean) -> Unit)? = null
            var stopped = false
            val original = StackAudit.foregroundWatcher
            StackAudit.foregroundWatcher = { onChange ->
                emit = onChange
                ForegroundState(false, Watch { stopped = true })
            }
            try {
                val probe = CountingProbe()
                startWithProbe(probe)
                kotlinx.coroutines.delay(300)
                assertEquals(0, probe.reads)
                emit?.invoke(true)
                StackAudit.resources.first { it.isNotEmpty() }
                StackAudit.stop()
                assertTrue(stopped)
            } finally {
                StackAudit.foregroundWatcher = original
            }
        }

    @Test
    fun backgroundPauseCanBeTurnedOff() =
        runBlocking<Unit> {
            var asked = false
            val original = StackAudit.foregroundWatcher
            StackAudit.foregroundWatcher = {
                asked = true
                ForegroundState(false, Watch {})
            }
            try {
                startWithProbe(CountingProbe()) { resources = ResourceMonitoring(pauseInBackground = false) }
                StackAudit.resources.first { it.isNotEmpty() }
                assertFalse(asked)
            } finally {
                StackAudit.foregroundWatcher = original
            }
        }

    @Test
    fun diskIsMeasuredOnStartAndOnDemand() =
        runBlocking<Unit> {
            var walks = 0
            val probe =
                object : ResourceProbe {
                    override val cores: Int = 1

                    override fun read(): ProbeReading = ProbeReading(null, 1)

                    override fun disk(): DiskReading = DiskReading(listOf(FolderSize("cache", (++walks).toLong())), 10, 20)
                }
            assertEquals(null, StackAudit.measureDisk())
            startWithProbe(probe)
            assertEquals(1L, StackAudit.disk.first { it != null }?.appBytes)
            assertEquals(2L, StackAudit.measureDisk()?.appBytes)
            assertEquals(2L, StackAudit.disk.first()?.appBytes)
        }

    @Test
    fun thermalChangesAreRecordedAndProbesAreClosed() =
        runBlocking<Unit> {
            var closed = false
            val states = ArrayDeque(listOf(ThermalState.Nominal, ThermalState.Critical))
            val probe =
                object : ResourceProbe {
                    override val cores: Int = 1

                    override fun read(): ProbeReading = ProbeReading(null, 50_000_000)

                    override fun power(): PowerState = PowerState(70, ChargeState.Charging, true, states.removeFirstOrNull() ?: ThermalState.Critical)

                    override fun close() {
                        closed = true
                    }
                }
            var clock = now
            startWithProbe(probe, clock = { clock.also { clock += 20_000 } }) { resources = ResourceMonitoring(interval = 50.milliseconds, history = 1.hours) }
            val events = StackAudit.events(Category.Resource).first { it.isNotEmpty() }
            assertTrue(events.single().title.startsWith("Thermal state critical from nominal"))
            val power = StackAudit.resources.first { it.isNotEmpty() }.last().power
            assertEquals(70, power?.batteryLevel)
            assertEquals(ChargeState.Charging, power?.charge)
            assertTrue(power?.lowPower == true)
            StackAudit.stop()
            assertTrue(closed)
        }

    @Test
    fun frameBatchesAccumulateAndResetOnStart() =
        runBlocking<Unit> {
            StackAudit.recordFrames(FrameStats(10, 1, 0, 30))
            assertEquals(null, StackAudit.frames.value)
            start()
            StackAudit.recordFrames(FrameStats(100, 2, 1, 40))
            StackAudit.recordFrames(FrameStats(50, 1, 0, 25))
            StackAudit.recordFrames(FrameStats(0, 0, 0, 999))
            assertEquals(FrameStats(150, 3, 1, 40), StackAudit.frames.value)
            StackAudit.stop()
            start()
            assertEquals(null, StackAudit.frames.value)
        }

    @Test
    fun previousExitsAreRecordedOnceAcrossRestarts() =
        runBlocking<Unit> {
            val original = StackAudit.exitSource
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), StackAuditDatabase.Schema)
            val exits = mutableListOf(ExitRecord(now - 5_000, "LOW_MEMORY", "lmk", 300_000_000), ExitRecord(now - 9_000, "ANR"))
            StackAudit.exitSource = { exits.toList() }
            try {
                StackAudit.start(StackAuditConfig.build(), driver, PlainCipher, Dispatchers.IO) { now }
                val first = StackAudit.events(Category.Resource).first { it.size == 2 }
                assertEquals(listOf("Previous run ended: low memory at 300 MB", "Previous run ended: anr"), first.map { it.title })
                val payload = StackAudit.event(first.first().id)?.payload as ResourcePayload
                assertEquals("lmk", payload.detail)
                assertEquals(now - 5_000, payload.occurredAt)
                StackAudit.stop()
                exits += ExitRecord(now - 1_000, "CRASH")
                StackAudit.start(StackAuditConfig.build(), driver, PlainCipher, Dispatchers.IO) { now }
                val second = StackAudit.events(Category.Resource).first { it.size == 3 }
                assertEquals("Previous run ended: crash", second.first().title)
                StackAudit.recordPreviousExit(ExitRecord(now - 500, "HANG", "MetricKit hang"))
                StackAudit.flush()
                assertEquals(4, StackAudit.events(Category.Resource).first().size)
            } finally {
                StackAudit.exitSource = original
            }
        }

    @Test
    fun showRespectsAccessMode() =
        runBlocking<Unit> {
            start { access = Access.Hidden }
            var presented = false
            StackAudit.registerViewer { presented = true }
            assertFalse(StackAudit.show())
            StackAudit.stop()
            start()
            assertTrue(StackAudit.show())
            assertTrue(presented)
        }

    @Test
    fun recordIsIgnoredBeforeStart() =
        runBlocking<Unit> {
            assertFalse(StackAudit.isCapturing)
            StackAudit.record(
                HttpExchange("t", "GET", "https://a.test", emptyList(), null, null, 200, emptyList(), null, null, 0, 0),
            )
            assertTrue(StackAudit.events().first().isEmpty())
        }

    @Test
    fun handshakeOpensTheViewer() =
        runBlocking<Unit> {
            start { access = Access.Handshake(signer.publicKey) }
            var presented = false
            StackAudit.registerViewer { presented = true }
            assertFalse(StackAudit.show())
            assertFalse(StackAudit.handleLink("myapp://stackaudit/open?token=bad"))
            val token = signer.token(scope = listOf("read"), iat = now, exp = now + 60_000)
            assertTrue(StackAudit.handleLink("myapp://stackaudit/open?token=$token"))
            assertTrue(presented)
            assertFalse(StackAudit.allows(Scope.Flags))
            StackAudit.endSession()
            assertFalse(StackAudit.allows(Scope.Read))
            StackAudit.flush()
            val titles = StackAudit.events(Category.Audit).first().map { it.title }
            assertTrue(titles.any { it.startsWith("handshake rejected") }, titles.toString())
            assertTrue("handshake accepted: read" in titles, titles.toString())
        }

    @Test
    fun invalidPublicKeyFailsAtStart() {
        assertFailsWith<IllegalArgumentException> { start { access = Access.Handshake("nope") } }
    }

    @Test
    fun showAfterHandshakeRevealsOnlyWithSecretsScope() =
        runBlocking<Unit> {
            start {
                access = Access.Handshake(signer.publicKey)
                secrets = Secrets.ShowAfterHandshake()
            }
            StackAudit.record(
                HttpExchange(
                    "t", "POST", "https://a.test/login?token=abcdefghijklmnop", listOf(Header("Authorization", "Bearer abcdefghijkl1234")),
                    """{"password":"hunter2"}""".encodeToByteArray(), "application/json", 200, emptyList(), null, null, now, 1,
                ),
            )
            StackAudit.flush()
            val id = StackAudit.events(Category.Http).first().single().id
            val masked = StackAudit.event(id, revealSecrets = true)!!.payload as HttpPayload
            assertEquals("Bearer ••••1234", masked.requestHeaders.single().value)

            StackAudit.handshake(signer.token(scope = listOf("read", "read_secrets"), iat = now, exp = now + 60_000))
            val raw = StackAudit.event(id, revealSecrets = true)!!.payload as HttpPayload
            assertEquals("Bearer abcdefghijkl1234", raw.requestHeaders.single().value)
            assertEquals("https://a.test/login?token=abcdefghijklmnop", raw.url)
            assertEquals("""{"password":"hunter2"}""", StackAudit.body(raw.requestBody!!)!!.decodeToString())
            val stillMasked = StackAudit.event(id)!!.payload as HttpPayload
            assertEquals("Bearer ••••1234", stillMasked.requestHeaders.single().value)
        }
}
