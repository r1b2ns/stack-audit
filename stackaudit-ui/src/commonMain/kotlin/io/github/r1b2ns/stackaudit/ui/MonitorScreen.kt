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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import kotlinx.coroutines.delay

private const val TickMillis = 2_000L

@Composable
internal fun MonitorScreen() {
    val feed = remember { PrototypeResourceFeed(resourcePlatform, start = now(), interval = TickMillis) }
    var snapshot by remember { mutableStateOf(feed.snapshot()) }
    var paused by remember { mutableStateOf(false) }
    var window by remember { mutableStateOf(ResourceWindow.FiveMinutes) }
    LaunchedEffect(paused) {
        while (!paused) {
            delay(TickMillis)
            snapshot = feed.next(now())
        }
    }
    val latest = snapshot.latest ?: return
    val samples = ResourceStats.window(snapshot.samples, window, latest.timestamp)
    TabScreen(
        "Monitor",
        trailing = { BarText(if (paused) "Resume" else "Pause") { paused = !paused } },
    ) {
        WarningCard(
            title = "Prototype",
            text = "These numbers are simulated so the layout can be reviewed. Real samples come from the app process once the collector is built.",
        )
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Segmented(ResourceWindow.entries, window, ResourceWindow::title, { window = it })
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricTile("CPU", ResourceStats.percent(latest.cpuPercent), ResourceStats.cpuValues(samples), palette.accent, Modifier.weight(1f))
                MetricTile("Memory", Presentation.bytes(latest.memoryBytes), ResourceStats.memoryValues(samples), palette.purpleText, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricTile("App on Disk", Presentation.bytes(snapshot.appDiskBytes), null, palette.orangeText, Modifier.weight(1f))
                MetricTile("Battery", "${latest.batteryLevel}%", samples.map { it.batteryLevel.toDouble() }, palette.greenText, Modifier.weight(1f))
            }
        }
        CpuSection(snapshot, samples)
        MemorySection(snapshot, samples)
        DiskSection(snapshot, samples)
        BatterySection(snapshot, samples, window)
        snapshot.frames?.let { FramesSection(it) }
        AlertsSection(snapshot.alerts)
    }
}

@Composable
private fun CpuSection(
    snapshot: ResourceSnapshot,
    samples: List<ResourceSample>,
) {
    val values = ResourceStats.cpuValues(samples)
    CardSection(
        title = "CPU",
        footer = "Share of all cores used by this app. ${if (snapshot.platform == ResourcePlatform.Apple) "Read from task_threads." else "Read from /proc/self/stat."}",
    ) {
        ChartBlock(values, palette.accent, ceiling = 100.0, unit = "%")
        CardDivider()
        LabeledRow("Average", ResourceStats.percent(ResourceStats.average(values)))
        CardDivider()
        LabeledRow("Peak", ResourceStats.percent(ResourceStats.peak(values)))
        val total = snapshot.threads.sumOf { it.value }
        snapshot.threads.forEach { thread ->
            CardDivider()
            ShareRow(thread.label, ResourceStats.percent(thread.value), if (total <= 0) 0f else (thread.value / total).toFloat(), palette.accent)
        }
    }
}

@Composable
private fun MemorySection(
    snapshot: ResourceSnapshot,
    samples: List<ResourceSample>,
) {
    val latest = snapshot.latest ?: return
    val values = ResourceStats.memoryValues(samples)
    CardSection(
        title = "Memory",
        footer =
            if (snapshot.platform == ResourcePlatform.Apple) {
                "Footprint is the number iOS uses to end the app. The limit comes from os_proc_available_memory."
            } else {
                "Resident memory from /proc/self/statm. The breakdown comes from Debug.MemoryInfo, read every few minutes."
            },
    ) {
        ChartBlock(values, palette.purpleText, ceiling = null, unit = " MB")
        CardDivider()
        LabeledRow(if (snapshot.platform == ResourcePlatform.Apple) "Footprint" else "Resident", Presentation.bytes(latest.memoryBytes))
        snapshot.memoryHeadroom?.let {
            CardDivider()
            LabeledRow(it.label, Presentation.bytes(it.bytes))
        }
        snapshot.memoryParts.forEach { part ->
            CardDivider()
            ShareRow(part.label, Presentation.bytes(part.bytes), ResourceStats.share(part.bytes, latest.memoryBytes), palette.purpleText)
        }
    }
}

@Composable
private fun DiskSection(
    snapshot: ResourceSnapshot,
    samples: List<ResourceSample>,
) {
    val total = snapshot.appDiskBytes
    CardSection(
        title = "Disk",
        footer = "Folder sizes are measured every 5 minutes and when this tab opens.",
    ) {
        snapshot.diskParts.forEachIndexed { index, part ->
            if (index > 0) CardDivider()
            ShareRow(part.label, Presentation.bytes(part.bytes), ResourceStats.share(part.bytes, total), palette.orangeText)
        }
        CardDivider()
        LabeledRow("Free on Device", Presentation.bytes(snapshot.deviceFree))
        CardDivider()
        LabeledRow("Reading", ResourceStats.perSecond(ResourceStats.rate(samples) { it.diskReadBytes }))
        CardDivider()
        LabeledRow("Writing", ResourceStats.perSecond(ResourceStats.rate(samples) { it.diskWriteBytes }))
    }
}

@Composable
private fun BatterySection(
    snapshot: ResourceSnapshot,
    samples: List<ResourceSample>,
    window: ResourceWindow,
) {
    val latest = snapshot.latest ?: return
    CardSection(
        title = "Battery",
        footer = "Neither Android nor iOS reports battery use per app. These values are for the whole device; compare them with CPU, network and disk above.",
    ) {
        LabeledRow("Level", "${latest.batteryLevel}%")
        CardDivider()
        LabeledRow("Drop in ${window.title}", "${ResourceStats.batteryDrop(samples)}%")
        CardDivider()
        LabeledRow("State", snapshot.charge.title)
        CardDivider()
        LabeledRow(if (snapshot.platform == ResourcePlatform.Apple) "Low Power Mode" else "Battery Saver", if (snapshot.lowPower) "On" else "Off")
        CardDivider()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt("Thermal State", Modifier.weight(1f), size = 17f)
            Tag(snapshot.thermal.title, snapshot.thermal.tone)
        }
    }
}

@Composable
private fun FramesSection(frames: FrameStats) {
    CardSection(
        title = "Flutter Frames",
        footer = "Shown only in Flutter apps. A frame is slow when build or raster takes longer than 16 ms.",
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
private fun AlertsSection(alerts: List<ResourceAlert>) {
    if (alerts.isEmpty()) return
    CardSection(title = "Events") {
        alerts.forEachIndexed { index, alert ->
            if (index > 0) CardDivider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val (_, color) = palette.tone(alert.tone)
                Box(Modifier.padding(top = 7.dp).size(8.dp).clip(CircleShape).background(color))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Txt(alert.title, size = 15f, weight = FontWeight.SemiBold)
                    Txt(alert.detail, size = 13f, color = palette.secondary)
                }
                Txt(Presentation.shortTime(alert.timestamp), size = 13f, color = palette.secondary, maxLines = 1)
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
