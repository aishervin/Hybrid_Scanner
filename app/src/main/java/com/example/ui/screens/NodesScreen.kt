package com.example.ui.screens

import android.graphics.Paint
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.NodeStatus
import com.example.model.ProxyNode
import com.example.model.formatKbps
import com.example.model.formatMs
import com.example.ui.ScannerUiState
import com.example.ui.components.GlassPanel
import com.example.ui.theme.ChartEmerald
import com.example.ui.theme.ChartTeal
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.GoldBorder
import com.example.ui.theme.GoldTint
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.StatusGood
import com.example.ui.theme.StatusGoodBg
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusInfoBg
import com.example.ui.theme.SurfaceInput
import com.example.ui.theme.TextDim
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary

@Composable
fun NodesScreen(
    uiState: ScannerUiState,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current

    // Only live candidates are shown, ordered by real download speed and
    // then latency. Because it is derived from uiState.allNodes, every node
    // update re-sorts the list automatically (verified nodes jump to top).
    val liveNodes = remember(uiState.allNodes) {
        uiState.allNodes
            .filter { it.status == NodeStatus.VERIFIED || it.status == NodeStatus.ALIVE }
            .sortedWith(
                compareByDescending<ProxyNode> { it.downloadKbps ?: -1.0 }
                    .thenBy { it.latencyMs ?: Double.MAX_VALUE }
            )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            LiveSummaryRow(
                alive = uiState.allNodes.count { it.status == NodeStatus.ALIVE },
                verified = uiState.allNodes.count { it.status == NodeStatus.VERIFIED },
                remaining = uiState.stats.remaining,
                isRunning = uiState.isHybridRunning
            )
        }

        // The distribution chart stays exactly as it was — it is the useful part.
        item {
            LatencyDistributionCard(nodes = uiState.allNodes)
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "LIVE NODES",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 12.sp,
                    letterSpacing = 1.sp,
                    color = GoldAccent
                )
                Text(
                    text = "sorted by speed · ${liveNodes.size}",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = TextMuted
                )
            }
        }

        if (liveNodes.isEmpty()) {
            item {
                GlassPanel(title = "Live Nodes") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Radar,
                            contentDescription = null,
                            tint = GoldAccent.copy(alpha = 0.7f),
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = if (uiState.allNodes.isEmpty()) {
                                "No scan results yet. Run START or HYBRID SCAN first."
                            } else {
                                "No live nodes yet — waiting for the first stage to pass."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextMuted
                        )
                    }
                }
            }
        } else {
            itemsIndexed(liveNodes, key = { _, node -> node.signature }) { index, node ->
                NodeItemCard(
                    node = node,
                    rank = index + 1,
                    onCopyUri = {
                        val uri = node.exportUri()
                        if (uri.isNotBlank()) {
                            clipboard.setText(AnnotatedString(uri))
                            onNotify("Copied ${node.protocol.uppercase()} URI")
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun LiveSummaryRow(
    alive: Int,
    verified: Int,
    remaining: Int,
    isRunning: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DashboardStatCard("ALIVE", alive, false, Modifier.weight(1f))
        DashboardStatCard("VERIFIED", verified, true, Modifier.weight(1f))
        DashboardStatCard("REMAINING", remaining, false, Modifier.weight(1f), live = isRunning)
    }
}

@Composable
private fun DashboardStatCard(
    label: String,
    value: Int,
    accent: Boolean,
    modifier: Modifier = Modifier,
    live: Boolean = false
) {
    val pulse by rememberInfiniteTransition(label = "statPulse").animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "statPulseAlpha"
    )
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (accent) GoldTint else SurfaceInput.copy(alpha = 0.85f))
            .border(
                1.dp,
                when {
                    live -> GoldAccent.copy(alpha = pulse)
                    accent -> GoldAccent
                    else -> GoldBorder
                },
                RoundedCornerShape(14.dp)
            )
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 9.sp,
            color = TextMuted
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value.toString(),
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 20.sp,
            color = if (accent) GoldAccent else TextPrimary
        )
    }
}

@Composable
private fun LatencyDistributionCard(nodes: List<ProxyNode>) {
    val latencies = remember(nodes) { nodes.mapNotNull { it.latencyMs } }
    val buckets = remember(latencies) {
        listOf(
            "0–50" to latencies.count { it < 50.0 },
            "50–100" to latencies.count { it >= 50.0 && it < 100.0 },
            "100–200" to latencies.count { it >= 100.0 && it < 200.0 },
            "200–350" to latencies.count { it >= 200.0 && it < 350.0 },
            "350–500" to latencies.count { it >= 350.0 && it < 500.0 },
            "500+" to latencies.count { it >= 500.0 }
        )
    }
    val metaText = remember(latencies) {
        if (latencies.isEmpty()) {
            "no samples yet"
        } else {
            val avg = latencies.average().toInt()
            val best = latencies.min().toInt()
            "${latencies.size} samples · avg ${avg}ms · best ${best}ms"
        }
    }

    GlassPanel(
        title = "Latency Distribution",
        headerAction = {
            Text(
                text = metaText,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                color = TextMuted
            )
        }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(170.dp)
        ) {
            val peak = maxOf(1, buckets.maxOfOrNull { it.second } ?: 1)
            val left = 26.dp.toPx()
            val right = 8.dp.toPx()
            val top = 16.dp.toPx()
            val bottom = 26.dp.toPx()
            val plotW = (size.width - left - right).coerceAtLeast(10f)
            val plotH = (size.height - top - bottom).coerceAtLeast(10f)

            val axisPaint = Paint().apply {
                color = android.graphics.Color.parseColor("#8B8E98")
                textSize = 9.sp.toPx()
                isAntiAlias = true
                textAlign = Paint.Align.RIGHT
            }
            val labelPaint = Paint().apply {
                color = android.graphics.Color.parseColor("#8B8E98")
                textSize = 9.sp.toPx()
                isAntiAlias = true
                textAlign = Paint.Align.CENTER
            }
            val valuePaint = Paint().apply {
                color = android.graphics.Color.parseColor("#E0E0E0")
                textSize = 10.sp.toPx()
                isAntiAlias = true
                textAlign = Paint.Align.CENTER
            }

            for (i in 0..4) {
                val y = top + plotH * i / 4f
                drawLine(
                    color = Color(0x2E8B9BAD),
                    start = Offset(left, y),
                    end = Offset(size.width - right, y),
                    strokeWidth = 1f
                )
                val tick = ((peak * (4 - i)) / 4f).toInt().toString()
                drawContext.canvas.nativeCanvas.drawText(tick, left - 6.dp.toPx(), y + 3.dp.toPx(), axisPaint)
            }

            val slot = plotW / buckets.size
            val barW = minOf(38.dp.toPx(), slot * 0.56f)
            buckets.forEachIndexed { idx, (label, count) ->
                val h = (count.toFloat() / peak) * plotH
                val x = left + slot * idx + (slot - barW) / 2f
                val y = top + plotH - h
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(ChartEmerald, ChartTeal)),
                    topLeft = Offset(x, y),
                    size = Size(barW, maxOf(h, 2f)),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
                drawContext.canvas.nativeCanvas.drawText(
                    label,
                    x + barW / 2f,
                    size.height - 6.dp.toPx(),
                    labelPaint
                )
                if (count > 0) {
                    drawContext.canvas.nativeCanvas.drawText(
                        count.toString(),
                        x + barW / 2f,
                        y - 4.dp.toPx(),
                        valuePaint
                    )
                }
            }
        }
    }
}

@Composable
private fun NodeItemCard(
    node: ProxyNode,
    rank: Int,
    onCopyUri: () -> Unit
) {
    val (stBg, stFg) = when (node.status) {
        NodeStatus.VERIFIED -> StatusGoodBg to StatusGood
        else -> StatusInfoBg to StatusInfo
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SurfaceInput.copy(alpha = 0.9f),
        border = BorderStroke(
            1.dp,
            if (node.status == NodeStatus.VERIFIED) StatusGood.copy(alpha = 0.4f) else GoldBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCopyUri)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(GoldTint)
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "#$rank",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 10.sp,
                            color = GoldAccent
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(StatusInfoBg)
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = node.protocol.uppercase(),
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            color = StatusInfo
                        )
                    }
                    Text(
                        text = node.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(stBg)
                            .padding(horizontal = 9.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = node.status.label.uppercase(),
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.sp,
                            color = stFg
                        )
                    }
                    IconButton(
                        onClick = onCopyUri,
                        modifier = Modifier.minimumInteractiveComponentSize().size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = "Copy node URI",
                            tint = GoldAccent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Text(
                text = "${node.displayAddress} · ${node.displayTransport.uppercase()} · ${node.security.uppercase()}",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricTiny("TCP", node.tcpMs.formatMs())
                MetricTiny("PING", node.latencyMs.formatMs())
                MetricTiny("JITTER", node.jitterMs.formatMs())
                MetricTiny("DOWN", node.downloadKbps.formatKbps())
                MetricTiny("UP", node.uploadKbps.formatKbps())
            }

            if (node.note.isNotBlank()) {
                Text(
                    text = node.note,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = TextDim,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun MetricTiny(label: String, value: String) {
    Column {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 8.sp,
            color = TextDim
        )
        Text(
            text = value,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 10.sp,
            color = TextPrimary
        )
    }
}
