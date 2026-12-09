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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.NodeSortMode
import com.example.model.NodeStatus
import com.example.model.NodeStatusFilter
import com.example.model.NodeVerdict
import com.example.model.ProxyNode
import com.example.model.formatKbps
import com.example.model.formatMs
import com.example.ui.ScannerUiState
import com.example.ui.components.GlassPanel
import com.example.ui.theme.ChartEmerald
import com.example.ui.theme.ChartTeal
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.GoldBorder
import com.example.ui.theme.GoldBright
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
    onFilterQueryChange: (String) -> Unit,
    onSortModeChange: (NodeSortMode) -> Unit,
    onStatusFilterChange: (NodeStatusFilter) -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current

    val counts = remember(uiState.allNodes) {
        var verified = 0
        var alive = 0
        var failed = 0
        for (n in uiState.allNodes) {
            when (n.status) {
                NodeStatus.VERIFIED -> verified++
                NodeStatus.ALIVE -> alive++
                NodeStatus.DEAD, NodeStatus.BRAINDEAD, NodeStatus.SLOW, NodeStatus.ERROR, NodeStatus.UNVERIFIED -> failed++
                NodeStatus.PENDING -> Unit
            }
        }
        Triple(verified, alive, failed)
    }
    val verifiedCount = counts.first
    val aliveOnlyCount = counts.second
    val failedCount = counts.third
    val liveCount = verifiedCount + aliveOnlyCount

    val displayedNodes = remember(
        uiState.allNodes,
        uiState.nodeFilterQuery,
        uiState.nodeSortMode,
        uiState.nodeStatusFilter
    ) {
        val q = uiState.nodeFilterQuery.trim().lowercase()
        val filtered = uiState.allNodes.filter { n ->
            val statusMatches = when (uiState.nodeStatusFilter) {
                NodeStatusFilter.LIVE -> n.status == NodeStatus.VERIFIED || n.status == NodeStatus.ALIVE
                NodeStatusFilter.VERIFIED -> n.status == NodeStatus.VERIFIED
                NodeStatusFilter.ALL -> true
                NodeStatusFilter.FAILED -> n.status == NodeStatus.DEAD ||
                    n.status == NodeStatus.BRAINDEAD ||
                    n.status == NodeStatus.SLOW ||
                    n.status == NodeStatus.ERROR ||
                    n.status == NodeStatus.UNVERIFIED
            }
            if (!statusMatches) return@filter false
            if (q.isEmpty()) return@filter true
            n.name.lowercase().contains(q) ||
                n.address.lowercase().contains(q) ||
                n.protocol.lowercase().contains(q) ||
                n.displayTransport.lowercase().contains(q) ||
                n.note.lowercase().contains(q)
        }

        val statusRank: (ProxyNode) -> Int = { n ->
            when (n.status) {
                NodeStatus.VERIFIED -> 0
                NodeStatus.ALIVE -> 1
                NodeStatus.SLOW -> 2
                NodeStatus.PENDING -> 3
                NodeStatus.UNVERIFIED -> 4
                NodeStatus.BRAINDEAD -> 5
                NodeStatus.DEAD -> 6
                NodeStatus.ERROR -> 7
            }
        }

        when (uiState.nodeSortMode) {
            NodeSortMode.BEST -> filtered.sortedWith(
                compareBy<ProxyNode> { statusRank(it) }
                    .thenByDescending {
                        if (it.operationalScore > 0) it.operationalScore.toDouble() else it.qualityScore
                    }
                    .thenBy { it.latencyMs ?: it.tcpMs ?: Double.MAX_VALUE }
                    .thenByDescending { it.score }
            )
            NodeSortMode.PING -> filtered.sortedWith(
                compareBy<ProxyNode> { statusRank(it) }
                    .thenBy { it.latencyMs ?: it.tcpMs ?: Double.MAX_VALUE }
                    .thenByDescending { it.downloadKbps ?: -1.0 }
            )
            NodeSortMode.SPEED -> filtered.sortedWith(
                compareBy<ProxyNode> { statusRank(it) }
                    .thenByDescending { it.downloadKbps ?: -1.0 }
                    .thenByDescending { it.uploadKbps ?: -1.0 }
                    .thenBy { it.latencyMs ?: it.tcpMs ?: Double.MAX_VALUE }
            )
            NodeSortMode.JITTER -> filtered.sortedWith(
                compareBy<ProxyNode> { statusRank(it) }
                    .thenBy { it.jitterMs ?: Double.MAX_VALUE }
                    .thenBy { it.latencyMs ?: it.tcpMs ?: Double.MAX_VALUE }
            )
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            LiveSummaryRow(
                pingOk = liveCount,
                verified = verifiedCount,
                remaining = uiState.stats.remaining,
                isRunning = uiState.isBusy
            )
        }

        item {
            LatencyDistributionCard(nodes = uiState.allNodes)
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = uiState.nodeFilterQuery,
                    onValueChange = onFilterQueryChange,
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = "Filter by host, protocol, transport, or note…",
                            fontSize = 12.sp,
                            color = TextMuted.copy(alpha = 0.6f)
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = GoldAccent,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        if (uiState.nodeFilterQuery.isNotEmpty()) {
                            IconButton(onClick = { onFilterQueryChange("") }) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Clear filter",
                                    tint = TextMuted,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    },
                    textStyle = TextStyle(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        color = TextPrimary
                    ),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = SurfaceInput,
                        unfocusedContainerColor = SurfaceInput,
                        focusedBorderColor = GoldAccent,
                        unfocusedBorderColor = GoldBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                // Status Filter Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val filterItems = listOf(
                        NodeStatusFilter.LIVE to liveCount,
                        NodeStatusFilter.VERIFIED to verifiedCount,
                        NodeStatusFilter.ALL to uiState.allNodes.size,
                        NodeStatusFilter.FAILED to failedCount
                    )
                    filterItems.forEach { (filter, cnt) ->
                        val selected = uiState.nodeStatusFilter == filter
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = if (selected) GoldTint else SurfaceInput,
                            border = BorderStroke(1.dp, if (selected) GoldAccent else SubtleBorder),
                            modifier = Modifier.clickable { onStatusFilterChange(filter) }
                        ) {
                            Text(
                                text = "${filter.label} ($cnt)",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
                                fontSize = 10.sp,
                                color = if (selected) GoldBright else TextMuted,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                // Explicit Sort Mode Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "SORT:",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        color = TextDim
                    )
                    NodeSortMode.entries.forEach { mode ->
                        val selected = uiState.nodeSortMode == mode
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) StatusInfoBg else Color(0xFF0A0B0F),
                            border = BorderStroke(
                                1.dp,
                                if (selected) StatusInfo.copy(alpha = 0.65f) else SubtleBorder
                            ),
                            modifier = Modifier.clickable { onSortModeChange(mode) }
                        ) {
                            Text(
                                text = mode.label,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
                                fontSize = 10.sp,
                                color = if (selected) StatusInfo else TextMuted,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = uiState.nodeSortMode.description,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = TextMuted,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (displayedNodes.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = GoldTint,
                            border = BorderStroke(1.dp, GoldBorder),
                            modifier = Modifier.clickable {
                                val text = displayedNodes.mapNotNull { it.exportUri().takeIf { u -> u.isNotBlank() } }
                                    .distinct()
                                    .joinToString("\n")
                                if (text.isNotBlank()) {
                                    clipboard.setText(AnnotatedString(text))
                                    onNotify("Copied ${displayedNodes.size} listed nodes")
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = "Copy visible nodes",
                                    tint = GoldBright,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "COPY (${displayedNodes.size})",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    color = GoldBright
                                )
                            }
                        }
                    }
                }
            }
        }

        if (displayedNodes.isEmpty()) {
            item {
                GlassPanel(title = "Node Inspector") {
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
                            text = when {
                                uiState.allNodes.isEmpty() -> "No scan results yet. Tap START on the Splitter tab."
                                uiState.nodeStatusFilter == NodeStatusFilter.LIVE ->
                                    "No live/verified nodes in this view yet. Tap ALL above to inspect extracted candidates."
                                else -> "No nodes match the current filter."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextMuted
                        )
                    }
                }
            }
        } else {
            itemsIndexed(displayedNodes, key = { _, node -> node.signature }, contentType = { _, _ -> "node_card" }) { index, node ->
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
    pingOk: Int,
    verified: Int,
    remaining: Int,
    isRunning: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DashboardStatCard("PING OK", pingOk, false, Modifier.weight(1f))
        DashboardStatCard("VERIFIED", verified, true, Modifier.weight(1f))
        DashboardStatCard("IN QUEUE", remaining, false, Modifier.weight(1f), live = isRunning)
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
    val borderColor = when {
        live -> {
            val pulse by rememberInfiniteTransition(label = "cardPulse").animateFloat(
                initialValue = 0.35f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
                label = "cardPulseAlpha"
            )
            GoldAccent.copy(alpha = pulse)
        }
        accent -> GoldAccent
        else -> GoldBorder
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (accent) GoldTint else SurfaceInput)
            .border(if (live) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp)
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 9.sp,
            color = TextMuted,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value.toString(),
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 20.sp,
            color = if (accent) GoldBright else TextPrimary
        )
    }
}

@Composable
private fun LatencyDistributionCard(nodes: List<ProxyNode>) {
    val sampled = remember(nodes) { nodes.filter { it.latencyMs != null } }
    val buckets = remember(sampled) {
        val ranges = listOf(
            "<150" to { v: Double -> v < 150.0 },
            "150-300" to { v: Double -> v in 150.0..299.99 },
            "300-600" to { v: Double -> v in 300.0..599.99 },
            "600-1.5s" to { v: Double -> v in 600.0..1499.99 },
            "1.5s+" to { v: Double -> v >= 1500.0 }
        )
        ranges.map { (label, pred) ->
            label to sampled.count { pred(it.latencyMs ?: 0.0) }
        }
    }

    GlassPanel(
        title = "Ping Distribution",
        headerAction = {
            Text(
                text = if (sampled.isEmpty()) "no samples" else "${sampled.size} sampled",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                color = TextMuted
            )
        }
    ) {
        val peak = maxOf(1, buckets.maxOf { it.second })
        val density = LocalDensity.current
        val axisPaint = remember(density) {
            Paint().apply {
                color = android.graphics.Color.parseColor("#8B8E98")
                textSize = with(density) { 9.sp.toPx() }
                isAntiAlias = true
                textAlign = Paint.Align.RIGHT
            }
        }
        val labelPaint = remember(density) {
            Paint().apply {
                color = android.graphics.Color.parseColor("#8B8E98")
                textSize = with(density) { 9.sp.toPx() }
                isAntiAlias = true
                textAlign = Paint.Align.CENTER
            }
        }
        val valuePaint = remember(density) {
            Paint().apply {
                color = android.graphics.Color.parseColor("#E0E0E0")
                textSize = with(density) { 10.sp.toPx() }
                isAntiAlias = true
                textAlign = Paint.Align.CENTER
            }
        }
        val barBrush = remember {
            Brush.verticalGradient(listOf(ChartEmerald, ChartTeal))
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(150.dp)) {
            val left = 26.dp.toPx()
            val right = 8.dp.toPx()
            val top = 16.dp.toPx()
            val bottom = 26.dp.toPx()
            val plotW = (size.width - left - right).coerceAtLeast(10f)
            val plotH = (size.height - top - bottom).coerceAtLeast(10f)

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
                    brush = barBrush,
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
    val verdict = node.effectiveVerdict
    val (stBg, stFg) = when (verdict) {
        NodeVerdict.OPERATIONAL -> StatusGoodBg to StatusGood
        NodeVerdict.UNSTABLE -> StatusWarnBg to StatusWarn
        NodeVerdict.PENDING -> SurfaceInput to TextMuted
        NodeVerdict.CHOKED, NodeVerdict.DEAD -> StatusBadBg to StatusBad
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SurfaceInput.copy(alpha = 0.9f),
        border = BorderStroke(
            1.dp,
            if (verdict == NodeVerdict.OPERATIONAL) StatusGood.copy(alpha = 0.4f) else GoldBorder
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
                            text = verdict.label.uppercase(),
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
                MetricTiny("SCORE", if (node.operationalScore > 0) node.operationalScore.toString() else "—")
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
