package io.github.r1b2ns.stackaudit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.r1b2ns.stackaudit.AuditEventSummary
import io.github.r1b2ns.stackaudit.Category
import io.github.r1b2ns.stackaudit.DiskUsage
import io.github.r1b2ns.stackaudit.FrameStats
import io.github.r1b2ns.stackaudit.ResourceSample
import io.github.r1b2ns.stackaudit.StackAudit
import kotlinx.coroutines.launch

@Composable
internal fun MonitorScreen() {
    val navigator = LocalNavigator.current
    val live by remember { StackAudit.resources }.collectAsState(emptyList())
    val disk by remember { StackAudit.disk }.collectAsState(null)
    val frames by StackAudit.frames.collectAsState()
    val events by remember { StackAudit.events(Category.Resource, limit = 50) }.collectAsState(emptyList())
    var paused by remember { mutableStateOf(false) }
    var frozen by remember { mutableStateOf<List<ResourceSample>?>(null) }
    var window by remember { mutableStateOf(ResourceWindow.FiveMinutes) }
    var sharing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { StackAudit.measureDisk() }
    LaunchedEffect(paused) { frozen = if (paused) live else null }
    val all = frozen ?: live
    val latest = all.lastOrNull()
    val samples = if (latest == null) emptyList() else ResourceStats.window(all, window, latest.timestamp) { it.timestamp }
    TabScreen(
        "Monitor",
        trailing = {
            BarIcon(Icons.Share, enabled = latest != null && !sharing) {
                sharing = true
                scope.launch {
                    if (shareMonitor(window, samples, disk, frames, events)) navigator.starTrigger(StarTrigger.LogShare)
                    sharing = false
                }
            }
            BarText(if (paused) "Resume" else "Pause") { paused = !paused }
        },
    ) {
        if (latest == null) {
            WarningCard(
                title = "No Samples Yet",
                text = monitoringOffReason() ?: "The first sample arrives within a few seconds.",
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Segmented(ResourceWindow.entries, window, ResourceWindow::title, { window = it })
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricTile("CPU", ResourceStats.percent(latest?.cpuPercent), ResourceStats.cpuValues(samples), palette.accent, Modifier.weight(1f))
                MetricTile("Memory", ResourceStats.memory(latest?.memoryBytes), ResourceStats.memoryValues(samples), palette.purpleText, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricTile("App on Disk", ResourceStats.memory(disk?.appBytes), null, palette.orangeText, Modifier.weight(1f))
                MetricTile("Battery", latest?.power?.batteryLevel?.let { "$it%" } ?: "–", ResourceStats.batteryValues(samples), palette.greenText, Modifier.weight(1f))
            }
        }
        CpuSection(latest, samples)
        MemorySection(latest, samples)
        DiskSection(disk, samples)
        BatterySection(latest, samples, window)
        frames?.let { FramesSection(it) }
        EventsSection(events)
    }
}

private suspend fun shareMonitor(
    window: ResourceWindow,
    samples: List<ResourceSample>,
    disk: DiskUsage?,
    frames: FrameStats?,
    events: List<AuditEventSummary>,
): Boolean {
    val report = MonitorReport()
    if (samples.isEmpty()) return false
    val generatedAt = now()
    val snapshot =
        MonitorSnapshot(
            platform = resourcePlatform,
            deviceId = StackAudit.deviceId,
            settings = StackAudit.config?.resources,
            window = window,
            samples = samples,
            disk = disk,
            frames = frames,
            events = events.mapNotNull { StackAudit.event(it.id) },
            generatedAt = generatedAt,
        )
    shareFile(report.fileName(generatedAt), "application/json", report.json(snapshot))
    StackAudit.recordExport("Monitor · ${samples.size} samples · ${window.title}", samples.size.toLong())
    return true
}

private fun monitoringOffReason(): String? {
    val config = StackAudit.config ?: return "StackAudit is not started."
    if (!config.resources.enabled) return "Resource monitoring is turned off in the app's StackAudit configuration."
    if (resourcePlatform == ResourcePlatform.Jvm) return "Resource monitoring is not available on this platform."
    return null
}

@Composable
private fun CpuSection(
    latest: ResourceSample?,
    samples: List<ResourceSample>,
) {
    val values = ResourceStats.cpuValues(samples)
    CardSection(
        title = "CPU",
        footer = "Share of all cores used by this app, sampled every ${StackAudit.config?.resources?.interval ?: "2s"}. ${if (resourcePlatform == ResourcePlatform.Apple) "Read from getrusage and task_threads." else "Read from /proc/self/stat."}",
    ) {
        ChartBlock(values, palette.accent, ceiling = 100.0, unit = "%")
        CardDivider()
        LabeledRow("Now", ResourceStats.percent(latest?.cpuPercent))
        CardDivider()
        LabeledRow("Average", ResourceStats.percent(values.takeIf { it.isNotEmpty() }?.let(ResourceStats::average)))
        CardDivider()
        LabeledRow("Peak", ResourceStats.percent(values.takeIf { it.isNotEmpty() }?.let(ResourceStats::peak)))
        val all = latest?.threads.orEmpty()
        val total = all.sumOf { it.cpuPercent }
        ResourceStats.visibleThreads(all).forEach { thread ->
            CardDivider()
            ShareRow(thread.name, ResourceStats.percent(thread.cpuPercent), ResourceStats.share(thread.cpuPercent, total), palette.accent)
        }
    }
}

@Composable
private fun MemorySection(
    latest: ResourceSample?,
    samples: List<ResourceSample>,
) {
    val values = ResourceStats.memoryValues(samples)
    val apple = resourcePlatform == ResourcePlatform.Apple
    CardSection(
        title = "Memory",
        footer =
            if (apple) {
                "Footprint from task_info, the number iOS uses to end the app."
            } else {
                "Resident memory from /proc/self/statm."
            },
    ) {
        ChartBlock(values, palette.purpleText, ceiling = null, unit = " MB")
        CardDivider()
        LabeledRow(if (apple) "Footprint" else "Resident", ResourceStats.memory(latest?.memoryBytes))
        CardDivider()
        LabeledRow("Average", values.takeIf { it.isNotEmpty() }?.let { ResourceStats.memory((ResourceStats.average(it) * 1_000_000).toLong()) } ?: "–")
        CardDivider()
        LabeledRow("Peak", values.takeIf { it.isNotEmpty() }?.let { ResourceStats.memory((ResourceStats.peak(it) * 1_000_000).toLong()) } ?: "–")
    }
}

@Composable
private fun DiskSection(
    disk: DiskUsage?,
    samples: List<ResourceSample>,
) {
    val total = disk?.appBytes ?: 0
    val read = ResourceStats.rate(samples) { it.diskReadBytes }
    val written = ResourceStats.rate(samples) { it.diskWriteBytes }
    CardSection(
        title = "Disk",
        footer = "Folder sizes are measured every 5 minutes and when this tab opens.${if (resourcePlatform == ResourcePlatform.Apple) " iOS has no public per-app disk I/O counter." else " Reads and writes come from /proc/self/io."}",
    ) {
        if (disk == null) {
            Txt("Measuring…", Modifier.padding(16.dp), size = 15f, color = palette.secondary)
        } else {
            disk.folders.sortedByDescending { it.bytes }.forEachIndexed { index, part ->
                if (index > 0) CardDivider()
                ShareRow(part.name, Presentation.bytes(part.bytes), ResourceStats.share(part.bytes, total), palette.orangeText)
            }
            disk.freeBytes?.let {
                CardDivider()
                LabeledRow("Free on Device", Presentation.bytes(it))
            }
        }
        if (read != null || written != null) {
            CardDivider()
            LabeledRow("Reading", ResourceStats.perSecond(read))
            CardDivider()
            LabeledRow("Writing", ResourceStats.perSecond(written))
        }
    }
}

@Composable
private fun BatterySection(
    latest: ResourceSample?,
    samples: List<ResourceSample>,
    window: ResourceWindow,
) {
    val power = latest?.power
    CardSection(
        title = "Battery",
        footer = "Neither Android nor iOS reports battery use per app. These values are for the whole device; compare them with CPU, network and disk above.",
    ) {
        if (power == null) {
            Txt("No battery reading yet.", Modifier.padding(16.dp), size = 15f, color = palette.secondary)
            return@CardSection
        }
        LabeledRow("Level", power.batteryLevel?.let { "$it%" } ?: "Unknown")
        CardDivider()
        LabeledRow("Drop in ${window.title}", ResourceStats.batteryDrop(samples)?.let { "$it%" } ?: "–")
        CardDivider()
        LabeledRow("State", ResourceStats.title(power.charge))
        CardDivider()
        LabeledRow(if (resourcePlatform == ResourcePlatform.Apple) "Low Power Mode" else "Battery Saver", if (power.lowPower) "On" else "Off")
        CardDivider()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt("Thermal State", Modifier.weight(1f), size = 17f)
            Tag(ResourceStats.title(power.thermal), ResourceStats.thermalTone(power.thermal))
        }
    }
}

@Composable
private fun FramesSection(frames: FrameStats) {
    CardSection(
        title = "Flutter Frames",
        footer = "A frame is slow when build or raster takes longer than the budget set in StackAuditOptions (16 ms by default).",
    ) {
        LabeledRow("Frames", frames.total.toString())
        CardDivider()
        LabeledRow("Slow Build (1.ui)", frames.slowBuild.toString())
        CardDivider()
        LabeledRow("Slow Raster (1.raster)", frames.slowRaster.toString())
        CardDivider()
        LabeledRow("Worst Frame", "${frames.worstMs} ms")
    }
}

@Composable
private fun EventsSection(events: List<AuditEventSummary>) {
    val navigator = LocalNavigator.current
    CardSection(
        title = "Events",
        footer = if (resourcePlatform == ResourcePlatform.Apple) "Memory warnings, thermal changes and MetricKit reports of crashes, hangs and exits." else "Memory pressure, thermal changes and previous exits from ApplicationExitInfo.",
    ) {
        if (events.isEmpty()) {
            Txt("No resource events since StackAudit started.", Modifier.padding(16.dp), size = 15f, color = palette.secondary)
        }
        events.forEachIndexed { index, event ->
            if (index > 0) CardDivider()
            Row(
                Modifier
                    .fillMaxWidth()
                    .tap { navigator.push(Route.Detail(event, "Monitor")) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val (_, color) = palette.tone(ResourceStats.pressureTone(event.title))
                Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                Txt(event.title, Modifier.weight(1f), size = 15f, maxLines = 2)
                Txt(Presentation.shortTime(event.timestamp), size = 13f, color = palette.secondary, maxLines = 1)
            }
        }
    }
}

@Composable
private fun MetricTile(
    title: String,
    value: String,
    values: List<Double>?,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(palette.card)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Txt(title, size = 13f, color = palette.secondary, maxLines = 1)
        Txt(value, size = 22f, weight = FontWeight.Bold, maxLines = 1)
        if (values != null && values.size > 1) {
            LineChart(values, color, Modifier.fillMaxWidth().height(28.dp), fill = false)
        } else {
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun ChartBlock(
    values: List<Double>,
    color: Color,
    ceiling: Double?,
    unit: String,
) {
    val top = ceiling ?: ((ResourceStats.peak(values) * 1.15).takeIf { it > 0 } ?: 1.0)
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Txt("${top.toLong()}$unit", size = 11f, color = palette.tertiary)
        LineChart(values, color, Modifier.fillMaxWidth().height(120.dp), ceiling = top)
    }
}

@Composable
private fun LineChart(
    values: List<Double>,
    color: Color,
    modifier: Modifier,
    ceiling: Double? = null,
    fill: Boolean = true,
) {
    val grid = palette.separator
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val top = ceiling ?: values.max()
        val bottom = if (ceiling == null) values.min() else 0.0
        val span = (top - bottom).takeIf { it > 0 } ?: 1.0
        val stepX = size.width / (values.size - 1)
        fun point(index: Int): Offset {
            val ratio = ((values[index] - bottom) / span).coerceIn(0.0, 1.0)
            return Offset(index * stepX, size.height - (ratio * size.height).toFloat())
        }
        if (fill) {
            listOf(0f, 0.5f, 1f).forEach { y ->
                drawLine(grid, Offset(0f, size.height * y), Offset(size.width, size.height * y), strokeWidth = 0.5.dp.toPx())
            }
        }
        val line = Path()
        values.indices.forEach { index ->
            val p = point(index)
            if (index == 0) line.moveTo(p.x, p.y) else line.lineTo(p.x, p.y)
        }
        if (fill) {
            val area = Path().apply {
                addPath(line)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(area, color.copy(alpha = 0.14f))
        }
        drawPath(line, color, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun ShareRow(
    label: String,
    value: String,
    share: Float,
    color: Color,
    barWidth: Dp = 64.dp,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Txt(label, Modifier.weight(1f), size = 15f, maxLines = 1)
        Box(Modifier.width(barWidth).height(6.dp).clip(CircleShape).background(palette.fill)) {
            Box(Modifier.width(barWidth * share.coerceIn(0f, 1f)).height(6.dp).clip(CircleShape).background(color))
        }
        Txt(value, Modifier.width(72.dp), size = 15f, color = palette.secondary, maxLines = 1, align = TextAlign.End)
    }
}
