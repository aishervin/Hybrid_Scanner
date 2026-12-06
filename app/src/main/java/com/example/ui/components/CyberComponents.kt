package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ScanPhaseStatus
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.GoldBorder
import com.example.ui.theme.GoldBright
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.StatusBad
import com.example.ui.theme.StatusBadBg
import com.example.ui.theme.StatusGood
import com.example.ui.theme.StatusGoodBg
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusInfoBg
import com.example.ui.theme.StatusWarn
import com.example.ui.theme.StatusWarnBg
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.SurfaceCardAlpha
import com.example.ui.theme.SurfaceHeader
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary

@Composable
fun AnimatedGridBackground(modifier: Modifier = Modifier) {
    Spacer(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .drawWithCache {
                val center = Offset(size.width * 0.5f, size.height * 0.05f)
                val radius = size.maxDimension * 0.45f
                val radial = Brush.radialGradient(
                    colors = listOf(Color(0x1DC9A227), Color.Transparent),
                    center = center,
                    radius = radius
                )
                val step = 40.dp.toPx()
                val gridPath = Path().apply {
                    var x = 0f
                    while (x < size.width) {
                        moveTo(x, 0f)
                        lineTo(x, size.height)
                        x += step
                    }
                    var y = 0f
                    while (y < size.height) {
                        moveTo(0f, y)
                        lineTo(size.width, y)
                        y += step
                    }
                }
                val lineColor = Color(0x09C9A227)
                onDrawBehind {
                    drawCircle(brush = radial, center = center, radius = radius)
                    drawPath(path = gridPath, color = lineColor, style = Stroke(width = 1f))
                }
            }
    )
}

@Composable
fun GlassPanel(
    title: String,
    modifier: Modifier = Modifier,
    leadingDot: Boolean = true,
    leadingContent: (@Composable () -> Unit)? = null,
    headerAction: (@Composable RowScope.() -> Unit)? = null,
    contentPadding: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = SurfaceCardAlpha,
        border = BorderStroke(1.dp, GoldBorder)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xCC0B0C10))
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    if (leadingContent != null) {
                        leadingContent()
                        Spacer(modifier = Modifier.width(10.dp))
                    } else if (leadingDot) {
                        Box(
                            modifier = Modifier
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        listOf(GoldBright, GoldAccent.copy(alpha = 0.55f))
                                    )
                                )
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                    }
                    Text(
                        text = title.uppercase(),
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        letterSpacing = 0.8.sp,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (headerAction != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, content = headerAction)
                }
            }
            HorizontalDivider(color = GoldBorder.copy(alpha = 0.25f), thickness = 1.dp)
            Column(
                modifier = if (contentPadding) {
                    Modifier.padding(horizontal = 16.dp, vertical = 18.dp)
                } else {
                    Modifier
                },
                content = content
            )
        }
    }
}

@Composable
fun StatusPill(status: ScanPhaseStatus, modifier: Modifier = Modifier) {
    val (bg, border, fg) = when (status) {
        ScanPhaseStatus.IDLE -> Triple(SurfaceHeader, SubtleBorder, TextMuted)
        ScanPhaseStatus.EXTRACTING, ScanPhaseStatus.SCANNING -> Triple(StatusInfoBg, StatusInfo.copy(alpha = 0.45f), StatusInfo)
        ScanPhaseStatus.DONE -> Triple(StatusGoodBg, StatusGood.copy(alpha = 0.45f), StatusGood)
        ScanPhaseStatus.ERROR -> Triple(StatusBadBg, StatusBad.copy(alpha = 0.45f), StatusBad)
        ScanPhaseStatus.INTERRUPTED -> Triple(StatusWarnBg, StatusWarn.copy(alpha = 0.45f), StatusWarn)
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(99.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(99.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(fg)
        )
        Text(
            text = status.label,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 10.sp,
            color = fg
        )
    }
}

@Composable
fun EngineBadge(xrayReady: Boolean, version: String, modifier: Modifier = Modifier) {
    val fg = if (xrayReady) StatusGood else StatusWarn
    val bg = if (xrayReady) StatusGoodBg else StatusWarnBg
    val label = if (xrayReady) {
        if (version.isNotBlank()) "XRAY: ${version.take(18)}" else "XRAY READY"
    } else {
        "ENGINE: CHECKING"
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(99.dp))
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.35f), RoundedCornerShape(99.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 10.sp,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
