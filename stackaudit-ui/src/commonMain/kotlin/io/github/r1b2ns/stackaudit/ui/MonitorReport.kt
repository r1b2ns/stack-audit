package io.github.r1b2ns.stackaudit.ui

import io.github.r1b2ns.stackaudit.AuditEvent
import io.github.r1b2ns.stackaudit.DiskUsage
import io.github.r1b2ns.stackaudit.FrameStats
import io.github.r1b2ns.stackaudit.PowerState
import io.github.r1b2ns.stackaudit.ResourceMonitoring
import io.github.r1b2ns.stackaudit.ResourcePayload
import io.github.r1b2ns.stackaudit.ResourceSample
import io.github.r1b2ns.stackaudit.ThreadUsage
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToLong

internal data class MonitorSnapshot(
    val platform: ResourcePlatform,
    val deviceId: String?,
    val settings: ResourceMonitoring?,
    val window: ResourceWindow,
    val samples: List<ResourceSample>,
    val disk: DiskUsage?,
    val frames: FrameStats?,
    val events: List<AuditEvent>,
    val generatedAt: Long,
)

internal class MonitorReport(
    private val exporter: Exporter = Exporter(),
) {
    @OptIn(ExperimentalSerializationApi::class)
    private val json =
        Json {
            prettyPrint = true
            prettyPrintIndent = "  "
        }

    fun fileName(generatedAt: Long): String = "StackAudit-Monitor-${exporter.fileStamp(generatedAt)}.json"

    fun json(snapshot: MonitorSnapshot): String = json.encodeToString(JsonElement.serializer(), build(snapshot))

    fun build(snapshot: MonitorSnapshot): JsonObject {
        val samples = snapshot.samples
        val latest = samples.lastOrNull()
        return obj(
            "format" to text("stackaudit-monitor"),
            "version" to number(VERSION),
            "generatedAt" to text(exporter.timestamp(snapshot.generatedAt)),
            "platform" to text(platformName(snapshot.platform)),
            "deviceId" to text(snapshot.deviceId),
            "sampling" to sampling(snapshot.settings),
            "window" to
                obj(
                    "label" to text(snapshot.window.title),
                    "from" to text(samples.firstOrNull()?.let { exporter.timestamp(it.timestamp) }),
                    "to" to text(latest?.let { exporter.timestamp(it.timestamp) }),
                    "samples" to number(samples.size),
                ),
            "summary" to summary(samples),
            "threads" to threads(latest?.threads.orEmpty()),
            "disk" to disk(snapshot.disk),
            "power" to power(latest?.power),
            "frames" to frames(snapshot.frames),
            "events" to JsonArray(snapshot.events.mapNotNull(::event)),
            "samples" to JsonArray(samples.map(::sample)),
        )
    }

    private fun sampling(settings: ResourceMonitoring?): JsonElement =
        settings?.let {
            obj(
                "enabled" to JsonPrimitive(it.enabled),
                "intervalMs" to number(it.interval.inWholeMilliseconds),
                "historyMs" to number(it.history.inWholeMilliseconds),
                "pauseInBackground" to JsonPrimitive(it.pauseInBackground),
                "diskIntervalMs" to number(it.diskInterval.inWholeMilliseconds),
            )
        } ?: JsonNull

    private fun summary(samples: List<ResourceSample>): JsonObject {
        val cpu = ResourceStats.cpuValues(samples)
        val memory = samples.mapNotNull { it.memoryBytes }
        return obj(
            "cpuPercent" to
                obj(
                    "now" to number(samples.lastOrNull()?.cpuPercent?.let(::round)),
                    "average" to number(cpu.takeIf { it.isNotEmpty() }?.let { round(ResourceStats.average(it)) }),
                    "peak" to number(cpu.takeIf { it.isNotEmpty() }?.let { round(ResourceStats.peak(it)) }),
                ),
            "memoryBytes" to
                obj(
                    "now" to number(samples.lastOrNull()?.memoryBytes),
                    "average" to number(memory.takeIf { it.isNotEmpty() }?.let { it.sum() / it.size }),
                    "peak" to number(memory.maxOrNull()),
                ),
            "diskReadBytesPerSecond" to number(ResourceStats.rate(samples) { it.diskReadBytes }),
            "diskWriteBytesPerSecond" to number(ResourceStats.rate(samples) { it.diskWriteBytes }),
            "batteryDropPercent" to number(ResourceStats.batteryDrop(samples)),
        )
    }

    private fun threads(threads: List<ThreadUsage>): JsonArray =
        JsonArray(threads.map { obj("name" to text(it.name), "cpuPercent" to number(round(it.cpuPercent))) })

    private fun disk(disk: DiskUsage?): JsonElement =
        disk?.let {
            obj(
                "measuredAt" to text(exporter.timestamp(it.timestamp)),
                "appBytes" to number(it.appBytes),
                "freeBytes" to number(it.freeBytes),
                "totalBytes" to number(it.totalBytes),
                "folders" to JsonArray(it.folders.map { folder -> obj("name" to text(folder.name), "bytes" to number(folder.bytes)) }),
            )
        } ?: JsonNull

    private fun power(power: PowerState?): JsonElement =
        power?.let {
            obj(
                "batteryLevel" to number(it.batteryLevel),
                "charge" to text(it.charge.name.lowercase()),
                "lowPower" to JsonPrimitive(it.lowPower),
                "thermal" to text(it.thermal.name.lowercase()),
            )
        } ?: JsonNull

    private fun frames(frames: FrameStats?): JsonElement =
        frames?.let {
            obj(
                "total" to number(it.total),
                "slowBuild" to number(it.slowBuild),
                "slowRaster" to number(it.slowRaster),
                "worstMs" to number(it.worstMs),
            )
        } ?: JsonNull

    private fun event(event: AuditEvent): JsonObject? {
        val payload = event.payload as? ResourcePayload ?: return null
        return obj(
            "time" to text(exporter.timestamp(event.timestamp)),
            "title" to text(event.title),
            "kind" to text(payload.kind.name),
            "level" to text(payload.level?.name?.lowercase()),
            "signal" to text(payload.signal),
            "memoryBytes" to number(payload.memoryBytes),
            "thermal" to text(payload.thermal?.name?.lowercase()),
            "previousThermal" to text(payload.previousThermal?.name?.lowercase()),
            "detail" to text(payload.detail),
            "occurredAt" to text(payload.occurredAt?.let(exporter::timestamp)),
        )
    }

    private fun sample(sample: ResourceSample): JsonObject =
        obj(
            "time" to text(exporter.timestamp(sample.timestamp)),
            "cpuPercent" to number(sample.cpuPercent?.let(::round)),
            "memoryBytes" to number(sample.memoryBytes),
            "diskReadBytes" to number(sample.diskReadBytes),
            "diskWriteBytes" to number(sample.diskWriteBytes),
            "batteryLevel" to number(sample.power?.batteryLevel),
            "charge" to text(sample.power?.charge?.name?.lowercase()),
            "lowPower" to (sample.power?.lowPower?.let(::JsonPrimitive) ?: JsonNull),
            "thermal" to text(sample.power?.thermal?.name?.lowercase()),
        )

    private fun platformName(platform: ResourcePlatform): String =
        when (platform) {
            ResourcePlatform.Android -> "android"
            ResourcePlatform.Apple -> "ios"
            ResourcePlatform.Jvm -> "jvm"
        }

    private fun round(value: Double): Double = (value * 10).roundToLong() / 10.0

    private fun obj(vararg fields: Pair<String, JsonElement>): JsonObject = JsonObject(linkedMapOf(*fields))

    private fun text(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

    private fun number(value: Number?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

    private companion object {
        const val VERSION = 1
    }
}
