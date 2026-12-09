package io.github.r1b2ns.stackaudit.ui

import io.github.r1b2ns.stackaudit.AuditEvent
import io.github.r1b2ns.stackaudit.Category
import io.github.r1b2ns.stackaudit.ChargeState
import io.github.r1b2ns.stackaudit.DiskUsage
import io.github.r1b2ns.stackaudit.FolderSize
import io.github.r1b2ns.stackaudit.FrameStats
import io.github.r1b2ns.stackaudit.MetaKind
import io.github.r1b2ns.stackaudit.MetaPayload
import io.github.r1b2ns.stackaudit.PowerState
import io.github.r1b2ns.stackaudit.PressureLevel
import io.github.r1b2ns.stackaudit.ResourceEventKind
import io.github.r1b2ns.stackaudit.ResourceMonitoring
import io.github.r1b2ns.stackaudit.ResourcePayload
import io.github.r1b2ns.stackaudit.ResourceSample
import io.github.r1b2ns.stackaudit.ThermalState
import io.github.r1b2ns.stackaudit.ThreadUsage
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MonitorReportTest {
    private val base = 1_700_000_000_000
    private val report = MonitorReport(Exporter(zone = TimeZone.UTC))

    private fun sample(
        offset: Long,
        cpu: Double?,
        memory: Long?,
        read: Long? = null,
        write: Long? = null,
        battery: Int? = null,
    ) = ResourceSample(
        timestamp = base + offset,
        cpuPercent = cpu,
        memoryBytes = memory,
        threads = listOf(ThreadUsage("main", 12.34), ThreadUsage("Other", 1.0)),
        diskReadBytes = read,
        diskWriteBytes = write,
        power = battery?.let { PowerState(it, ChargeState.Unplugged, lowPower = false, thermal = ThermalState.Fair) },
    )

    private fun event(
        id: String,
        payload: io.github.r1b2ns.stackaudit.AuditPayload,
        title: String,
    ) = AuditEvent(id, base + 500, null, Category.Resource, "memory", null, title, payload, null, "h$id")

    private fun snapshot(
        samples: List<ResourceSample> =
            listOf(
                sample(0, 10.0, 100_000_000, read = 0, write = 1_000, battery = 80),
                sample(1_000, 30.0, 300_000_000, read = 2_000, write = 3_000, battery = 79),
            ),
        events: List<AuditEvent> = emptyList(),
        frames: FrameStats? = null,
        disk: DiskUsage? = null,
    ) = MonitorSnapshot(
        platform = ResourcePlatform.Android,
        deviceId = "device-1",
        settings = ResourceMonitoring(),
        window = ResourceWindow.FiveMinutes,
        samples = samples,
        disk = disk,
        frames = frames,
        events = events,
        generatedAt = base + 2_000,
    )

    private fun parse(snapshot: MonitorSnapshot): JsonObject = Json.parseToJsonElement(report.json(snapshot)).jsonObject

    @Test
    fun headerDescribesTheReport() {
        val json = parse(snapshot())
        assertEquals("stackaudit-monitor", json["format"]!!.jsonPrimitive.content)
        assertEquals(1L, json["version"]!!.jsonPrimitive.long)
        assertEquals("android", json["platform"]!!.jsonPrimitive.content)
        assertEquals("device-1", json["deviceId"]!!.jsonPrimitive.content)
        assertEquals("2023-11-14T22:13:22.000Z", json["generatedAt"]!!.jsonPrimitive.content)
        val window = json["window"]!!.jsonObject
        assertEquals("5 min", window["label"]!!.jsonPrimitive.content)
        assertEquals("2023-11-14T22:13:20.000Z", window["from"]!!.jsonPrimitive.content)
        assertEquals("2023-11-14T22:13:21.000Z", window["to"]!!.jsonPrimitive.content)
        assertEquals(2L, window["samples"]!!.jsonPrimitive.long)
        val sampling = json["sampling"]!!.jsonObject
        assertEquals(2_000L, sampling["intervalMs"]!!.jsonPrimitive.long)
        assertEquals(900_000L, sampling["historyMs"]!!.jsonPrimitive.long)
    }

    @Test
    fun summaryHasAveragesPeaksAndRates() {
        val summary = parse(snapshot())["summary"]!!.jsonObject
        val cpu = summary["cpuPercent"]!!.jsonObject
        assertEquals(30.0, cpu["now"]!!.jsonPrimitive.double)
        assertEquals(20.0, cpu["average"]!!.jsonPrimitive.double)
        assertEquals(30.0, cpu["peak"]!!.jsonPrimitive.double)
        val memory = summary["memoryBytes"]!!.jsonObject
        assertEquals(300_000_000L, memory["now"]!!.jsonPrimitive.long)
        assertEquals(200_000_000L, memory["average"]!!.jsonPrimitive.long)
        assertEquals(300_000_000L, memory["peak"]!!.jsonPrimitive.long)
        assertEquals(2_000L, summary["diskReadBytesPerSecond"]!!.jsonPrimitive.long)
        assertEquals(2_000L, summary["diskWriteBytesPerSecond"]!!.jsonPrimitive.long)
        assertEquals(1L, summary["batteryDropPercent"]!!.jsonPrimitive.long)
    }

    @Test
    fun samplesThreadsAndPowerComeFromTheWindow() {
        val json = parse(snapshot())
        val samples = json["samples"]!!.jsonArray
        assertEquals(2, samples.size)
        val last = samples.last().jsonObject
        assertEquals("2023-11-14T22:13:21.000Z", last["time"]!!.jsonPrimitive.content)
        assertEquals(79L, last["batteryLevel"]!!.jsonPrimitive.long)
        assertEquals("unplugged", last["charge"]!!.jsonPrimitive.content)
        assertEquals("fair", last["thermal"]!!.jsonPrimitive.content)
        val threads = json["threads"]!!.jsonArray
        assertEquals("main", threads.first().jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals(12.3, threads.first().jsonObject["cpuPercent"]!!.jsonPrimitive.double)
        val power = json["power"]!!.jsonObject
        assertEquals(79L, power["batteryLevel"]!!.jsonPrimitive.long)
        assertEquals("false", power["lowPower"]!!.jsonPrimitive.content)
    }

    @Test
    fun missingValuesAreNull() {
        val json = parse(snapshot(samples = listOf(sample(0, null, null))))
        val summary = json["summary"]!!.jsonObject
        assertEquals(JsonNull, summary["cpuPercent"]!!.jsonObject["average"])
        assertEquals(JsonNull, summary["memoryBytes"]!!.jsonObject["peak"])
        assertEquals(JsonNull, summary["diskReadBytesPerSecond"])
        assertEquals(JsonNull, json["power"])
        assertEquals(JsonNull, json["disk"])
        assertEquals(JsonNull, json["frames"])
    }

    @Test
    fun diskAndFramesAreIncluded() {
        val disk = DiskUsage(base, listOf(FolderSize("files", 1_000), FolderSize("cache", 500)), freeBytes = 9_000, totalBytes = 20_000)
        val json = parse(snapshot(disk = disk, frames = FrameStats(120, 3, 2, 48)))
        val diskJson = json["disk"]!!.jsonObject
        assertEquals(1_500L, diskJson["appBytes"]!!.jsonPrimitive.long)
        assertEquals(9_000L, diskJson["freeBytes"]!!.jsonPrimitive.long)
        assertEquals("cache", diskJson["folders"]!!.jsonArray[1].jsonObject["name"]!!.jsonPrimitive.content)
        val frames = json["frames"]!!.jsonObject
        assertEquals(120L, frames["total"]!!.jsonPrimitive.long)
        assertEquals(48L, frames["worstMs"]!!.jsonPrimitive.long)
    }

    @Test
    fun onlyResourceEventsAreListed() {
        val pressure =
            event(
                "1",
                ResourcePayload(ResourceEventKind.MemoryPressure, level = PressureLevel.Critical, signal = "TRIM_MEMORY_COMPLETE", memoryBytes = 170_000_000),
                "Memory pressure (critical) at 170 MB",
            )
        val exit =
            event(
                "2",
                ResourcePayload(ResourceEventKind.PreviousExit, signal = "low_memory", detail = "killed", occurredAt = base - 60_000),
                "Previous run ended: low memory",
            )
        val meta = event("3", MetaPayload(MetaKind.Started, "started"), "StackAudit started")
        val events = parse(snapshot(events = listOf(pressure, exit, meta)))["events"]!!.jsonArray
        assertEquals(2, events.size)
        val first = events[0].jsonObject
        assertEquals("MemoryPressure", first["kind"]!!.jsonPrimitive.content)
        assertEquals("critical", first["level"]!!.jsonPrimitive.content)
        assertEquals(170_000_000L, first["memoryBytes"]!!.jsonPrimitive.long)
        val second = events[1].jsonObject
        assertEquals("killed", second["detail"]!!.jsonPrimitive.content)
        assertEquals("2023-11-14T22:12:20.000Z", second["occurredAt"]!!.jsonPrimitive.content)
    }

    @Test
    fun fileNameUsesTheTimestamp() {
        val name = report.fileName(base)
        assertTrue(name.startsWith("StackAudit-Monitor-") && name.endsWith(".json"), name)
    }
}
