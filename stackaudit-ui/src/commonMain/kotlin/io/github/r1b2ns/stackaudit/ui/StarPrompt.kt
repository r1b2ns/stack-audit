package io.github.r1b2ns.stackaudit.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.r1b2ns.stackaudit.StackAudit

internal enum class StarTrigger(
    val key: String,
    val every: Int,
) {
    ViewerOpen("star.viewer_opens", 5),
    FlagChange("star.flag_changes", 2),
    LogShare("star.log_shares", 2),
}

internal interface ViewerSettings {
    fun get(key: String): String?

    fun set(
        key: String,
        value: String,
    )
}

internal object StackAuditViewerSettings : ViewerSettings {
    override fun get(key: String): String? = StackAudit.viewerSetting(key)

    override fun set(
        key: String,
        value: String,
    ) {
        StackAudit.saveViewerSetting(key, value)
    }
}

internal class StarPrompt(
    private val settings: ViewerSettings,
) {
    val starred: Boolean
        get() = settings.get(STARRED) == "true"

    val timesShown: Int
        get() = settings.get(SHOWN)?.toIntOrNull() ?: 0

    fun record(trigger: StarTrigger): Boolean {
        if (starred) return false
        val count = (settings.get(trigger.key)?.toIntOrNull() ?: 0) + 1
        settings.set(trigger.key, count.toString())
        return count % trigger.every == 0
    }

    fun markShown(): StarSheet {
        val shown = timesShown + 1
        settings.set(SHOWN, shown.toString())
        return StarSheet(offerStarred = shown > 1)
    }

    fun markStarred() {
        settings.set(STARRED, "true")
    }

    companion object {
        const val REPOSITORY = "https://github.com/r1b2ns/stack-audit"
        const val SHARE_TEXT = "StackAudit is a free, open-source debug inspector for Android, iOS, KMP and Flutter: network, storage, SQL, analytics and feature flags on the device, with secrets masked. $REPOSITORY"
        private const val STARRED = "star.starred"
        private const val SHOWN = "star.times_shown"
    }
}

internal data class StarSheet(
    val offerStarred: Boolean,
)

internal class PendingStar(
    val tab: Tab?,
)

internal object StarPromptCenter {
    var prompt: StarPrompt = StarPrompt(StackAuditViewerSettings)
    var pending by mutableStateOf<PendingStar?>(null)
        private set

    fun record(
        trigger: StarTrigger,
        tab: Tab?,
    ) {
        if (prompt.record(trigger)) pending = PendingStar(tab)
    }

    fun claim(
        candidate: PendingStar,
        fixedTab: Tab?,
    ): StarSheet? {
        if (pending !== candidate) return null
        if (fixedTab != null && candidate.tab != null && candidate.tab != fixedTab) return null
        pending = null
        return prompt.markShown()
    }
}

internal class StarFrame(
    val fill: Float,
    val scale: Float,
    val rays: Float,
    val rayDistance: Float,
)

internal fun starFrame(progress: Float): StarFrame {
    val p = progress.coerceIn(0f, 1f)
    val fill =
        when {
            p < 0.30f -> 0f
            p < 0.42f -> (p - 0.30f) / 0.12f
            p < 0.88f -> 1f
            else -> 1f - (p - 0.88f) / 0.12f
        }
    val scale =
        when {
            p < 0.30f -> 1f
            p < 0.42f -> 1f + 0.28f * (p - 0.30f) / 0.12f
            p < 0.52f -> 1.28f - 0.28f * (p - 0.42f) / 0.10f
            else -> 1f
        }
    val rays =
        when {
            p < 0.36f -> 0f
            p < 0.46f -> (p - 0.36f) / 0.10f
            p < 0.60f -> 1f - (p - 0.46f) / 0.14f
            else -> 0f
        }
    val rayDistance = if (p < 0.36f) 0f else ((p - 0.36f) / 0.24f).coerceAtMost(1f)
    return StarFrame(fill.coerceIn(0f, 1f), scale, rays.coerceIn(0f, 1f), rayDistance)
}

private val Gold = Color(0xFFF5B400)

@Composable
internal fun StarPromptSheet(
    sheet: StarSheet,
    onClose: () -> Unit,
    onContinue: () -> Unit,
    onStarred: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(palette.dim)
                .tap(onClick = onClose),
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(maxHeight / 2)
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .background(palette.card)
                .tap {}
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.width(36.dp).height(5.dp).clip(CircleShape).background(palette.gray4))
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(palette.fill)
                        .semantics {
                            contentDescription = "Close"
                            role = Role.Button
                        }.tap(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(Icons.Close, 14.dp, palette.secondary)
                }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                StarBurst()
                Spacer(Modifier.height(16.dp))
                Txt("Enjoying StackAudit?", size = 22f, weight = FontWeight.Bold, align = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Txt(
                    "If it saved you some debugging time, a star on GitHub helps other developers find it.",
                    Modifier.padding(horizontal = 8.dp),
                    size = 15f,
                    color = palette.secondary,
                    align = TextAlign.Center,
                    lineSpacing = 3f,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (sheet.offerStarred) SheetButton("Already starred", primary = false, Modifier.weight(1f), onStarred)
                SheetButton("Continue", primary = true, Modifier.weight(1f), onContinue)
            }
        }
    }
}

@Composable
private fun SheetButton(
    title: String,
    primary: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(50.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (primary) palette.accent else palette.blueFill)
            .semantics { role = Role.Button }
            .tap(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Txt(title, size = 17f, weight = FontWeight.SemiBold, color = if (primary) Color.White else palette.blueText, maxLines = 1)
    }
}

@Composable
private fun StarBurst() {
    val transition = rememberInfiniteTransition()
    val progress by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(3200, easing = LinearEasing), RepeatMode.Restart))
    val frame = starFrame(progress)
    val halo = if (palette.isDark) Color(0x38F5B400) else Color(0xFFFFF4D6)
    Column(
        Modifier.clearAndSetSemantics { contentDescription = "Star StackAudit on GitHub" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.size(100.dp)) {
            val center = Offset(size.width / 2, size.height / 2)
            drawCircle(halo, radius = size.minDimension / 2)
            val unit = size.minDimension / 100f
            if (frame.rays > 0f) {
                val start = (34f + 26f * frame.rayDistance) * unit
                val length = 12f * unit * (1f - 0.5f * frame.rayDistance)
                for (i in 0 until 6) {
                    rotate(i * 60f, center) {
                        drawLine(
                            Gold.copy(alpha = frame.rays),
                            Offset(center.x, center.y - start),
                            Offset(center.x, center.y - start - length),
                            strokeWidth = 4f * unit,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
            val star = starPath(center, 26f * unit)
            scale(frame.scale, center) {
                if (frame.fill > 0f) drawPath(star, Gold.copy(alpha = frame.fill))
                drawPath(star, Gold, style = Stroke(width = 2.6f * unit, join = StrokeJoin.Round))
            }
        }
        Spacer(Modifier.height(12.dp))
        val starred = frame.fill > 0.5f
        Row(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, palette.gray4, RoundedCornerShape(8.dp))
                .background(palette.background)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Glyph(if (starred) Icons.StarFill else Icons.Star, 14.dp, if (starred) Gold else palette.secondary)
            Txt(if (starred) "Starred" else "Star", size = 13f, weight = FontWeight.SemiBold)
        }
    }
}

private fun starPath(
    center: Offset,
    radius: Float,
): Path {
    val points =
        listOf(
            0f to -0.95f, 0.29f to -0.36f, 0.94f to -0.27f, 0.47f to 0.19f, 0.58f to 0.84f,
            0f to 0.53f, -0.58f to 0.84f, -0.47f to 0.19f, -0.94f to -0.27f, -0.29f to -0.36f,
        )
    return Path().apply {
        points.forEachIndexed { index, (x, y) ->
            val px = center.x + x * radius
            val py = center.y + y * radius
            if (index == 0) moveTo(px, py) else lineTo(px, py)
        }
        close()
    }
}
