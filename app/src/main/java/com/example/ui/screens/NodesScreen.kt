package com.example.ui.screens

import android.graphics.Paint
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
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
import com.example.ui.theme.StatusBad
import com.example.ui.theme.StatusBadBg
import com.example.ui.theme.StatusGood
import com.example.ui.theme.StatusGoodBg
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusInfoBg
import com.example.ui.theme.StatusWarn
import com.example.ui.theme.StatusWarnBg
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.SurfaceInput
import com.example.ui.theme.TextDim
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary

@Composable
fun NodesScreen(
    uiState: ScannerUiState,
    onFilterChange: (String) -> Unit,
    onStatusFilterChange: (NodeStatus?) -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current

    val filteredNodes = remember(uiState.allNodes, uiState.nodeFilterQuery, uiState.nodeStatusFilter) {
        val q = uiState.nodeFilterQuery.trim().lowercase()
        uiState.allNodes.filter { node ->
            val matchesStatus = uiState.nodeStatusFilter == null || node.status == uiState.nodeStatusFilter
            val matchesQuery = q.isEmpty() ||
                node.name.lowercase().contains(q) ||
                node.address.lowercase().contains(q) ||
                node.protocol.lowercase().contains(q) ||
                node.status.label.contains(q)
            matchesStatus && matchesQuery
        }.sortedWith(
            compareBy<ProxyNode>(
                {
                    when (it.status) {
                        NodeStatus.VERIFIED -> 0
                        NodeStatus.ALIVE -> 1
                        NodeStatus.SLOW -> 2
                        NodeStatus.UNVERIFIED -> 3
                        NodeStatus.BRAINDEAD -> 4
                        NodeStatus.PENDING -> 5
                        NodeStatus.DEAD -> 6
                        NodeStatus.ERROR -> 7
                    }
                },
                { it.latencyMs ?: Double.MAX_VALUE }
            )
        )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Summary stat row matching SHΞN dashboard
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DashboardStatCard("PARSED", uiState.stats.total, false)
                DashboardStatCard("UNIQUE", uiState.stats.unique, false)
                DashboardStatCard("TCP ALIVE", uiState.stats.tcpAlive, false)
                DashboardStatCard("FAST", uiState.stats.lowLatency, false)
                DashboardStatCard("VERIFIED", uiState.stats.verified, true)
            }
        }

        // Latency Distribution Bar Chart
        item {
            LatencyDistributionCard(nodes = uiState.allNodes)
        }

        // Filter & Status Chips
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = uiState.nodeFilterQuery,
                    onValueChange = onFilterChange,
                    singleLine = true,
                    leadingIcon = {
                        Icon(Icons.Outlined.Search, contentDescription = null, tint = GoldAccent)
                    },
                    placeholder = {
                        Text("Filter by name, address, protocol, status…", fontSize = 12.sp, color = TextMuted.copy(alpha = 0.55f))
                    },
                    textStyle = TextStyle(fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = TextPrimary),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color(0xFF07080C),
                        unfocusedContainerColor = Color(0xFF07080C),
                        focusedBorderColor = GoldAccent,
                        unfocusedBorderColor = Color(0x28C9A227),
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("nodes_search_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusFilterPill("ALL (${uiState.allNodes.size})", uiState.nodeStatusFilter == null) {
                        onStatusFilterChange(null)
                    }
                    listOf(
                        NodeStatus.VERIFIED,
                        NodeStatus.ALIVE,
                        NodeStatus.SLOW,
                        NodeStatus.BRAINDEAD,
                        NodeStatus.DEAD
                    ).forEach { status ->
                        val count = uiState.allNodes.count { it.status == status }
                        if (count > 0 || uiState.nodeStatusFilter == status) {
                            StatusFilterPill("${status.label.uppercase()} ($count)", uiState.nodeStatusFilter == status) {
                                onStatusFilterChange(if (uiState.nodeStatusFilter == status) null else status)
                            }
                        }
                    }
                }
            }
        }

        if (filteredNodes.isEmpty()) {
            item {
                GlassPanel(title = "Nodes") {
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
                            text = if (uiState.allNodes.isEmpty()) "No scan results yet. Run START or HYBRID SCAN first." else "No matching nodes.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextMuted
                        )
                    }
                }
            }
        } else {
            items(filteredNodes, key = { it.signature }) { node ->
                NodeItemCard(
                    node = node,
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
private fun DashboardStatCard(label: String, value: Int, accent: Boolean) {
    Column(
        modifier = Modifier
            .width(102.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (accent) GoldTint else SurfaceInput.copy(alpha = 0.85f))
            .border(1.dp, if (accent) GoldAccent else GoldBorder, RoundedCornerShape(14.dp))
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
private fun StatusFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(99.dp),
        color = if (selected) GoldTint else SurfaceInput,
        border = BorderStroke(1.dp, if (selected) GoldAccent else SubtleBorder),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 10.sp,
            color = if (selected) GoldAccent else TextMuted,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun NodeItemCard(
    node: ProxyNode,
    onCopyUri: () -> Unit
) {
    val (stBg, stFg) = when (node.status) {
        NodeStatus.VERIFIED, NodeStatus.ALIVE -> StatusGoodBg to StatusGood
        NodeStatus.SLOW, NodeStatus.BRAINDEAD, NodeStatus.UNVERIFIED -> StatusWarnBg to StatusWarn
        NodeStatus.DEAD, NodeStatus.ERROR -> StatusBadBg to StatusBad
        NodeStatus.PENDING -> Color(0x148B9BAD) to TextMuted
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SurfaceInput.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, if (node.status == NodeStatus.VERIFIED) StatusGood.copy(alpha = 0.4f) else GoldBorder),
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
