package dev.codesurgen.ruta

import android.content.Context
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

data class RidesUiState(
    val detailOpen: Boolean = false,
    val hintTitle: String? = null,
    val hintActionLabel: String? = null,
    val liveRide: RideState? = null,
    val weekDistanceVal: String = Amounts.NONE,
    val weekDistanceUnit: String = "km",
    val weekCountVal: String = Amounts.NONE,
    val weekCountUnit: String = "rides",
    val weekTopVal: String = Amounts.NONE,
    val weekTopUnit: String = "km/h",
    val showWeek: Boolean = false,
    val loading: Boolean = true,
    val error: Boolean = false,
    val empty: Boolean = false,
    val canConnect: Boolean = false,
    val hasOlder: Boolean = false,
    val selectedTagFilter: RideTag? = null,
    val dayGroups: List<RidesDayGroup> = emptyList(),
    val detail: RideDetailUiState? = null
)

data class RidesDayGroup(
    val title: String,
    val totalText: String,
    val items: List<RideRowUi>
)

data class RideRowUi(
    val ride: Ride,
    val title: String,
    val timeRange: String,
    val statsLine: String,
    val track: List<RidePoint>?,
    val tag: RideTag = RideTag.NONE
)

data class RideDetailUiState(
    val ride: Ride,
    val dateTitle: String,
    val timeSubtitle: String,
    val fromPlace: String,
    val fromTime: String,
    val toPlace: String,
    val toTime: String,
    val points: List<RidePoint>,
    val hasCoords: Boolean,
    val distanceVal: String, val distanceUnit: String?,
    val durationVal: String, val durationUnit: String?,
    val peakVal: String, val peakUnit: String?,
    val avgVal: String, val avgUnit: String?,
    val usedVal: String, val usedUnit: String?,
    val effVal: String, val effUnit: String?,
    val scrubLabel: String,
    val scrubTimestamp: Long?,
    val tag: RideTag = RideTag.NONE,
    val note: String = "",
    val costText: String = "",
    val savedText: String = ""
)

data class RidesCallbacks(
    val onFixHint: () -> Unit,
    val onWeekDistance: () -> Unit,
    val onWeekCount: () -> Unit,
    val onWeekTop: () -> Unit,
    val onSelectTagFilter: (RideTag?) -> Unit,
    val onOpenRide: (Ride) -> Unit,
    val onShowOlder: () -> Unit,
    val onRetry: () -> Unit,
    val onConnect: () -> Unit,
    val onCloseDetail: () -> Unit,
    val onShareRide: () -> Unit,
    val onDeleteRide: () -> Unit,
    val onOpenMaps: () -> Unit,
    val onTileClick: (Int) -> Unit,
    val onBindSpeedChart: (LineChart) -> Unit,
    val onSetRideTag: (RideTag) -> Unit,
    val onEditRideNote: () -> Unit
)

@Composable
fun RidesScreenUi(state: RidesUiState, cb: RidesCallbacks) {
    val colors = LocalRutaColors.current
    Crossfade(
        targetState = state.detailOpen && state.detail != null,
        animationSpec = if (Motion.enabled()) tween(210) else snap(),
        label = "ridesDetailSwitch"
    ) { showDetail ->
        if (showDetail && state.detail != null) {
            RideDetailUi(state.detail, cb, colors)
        } else {
            RidesListUi(state, cb, colors)
        }
    }
}

@Composable
private fun RidesListUi(state: RidesUiState, cb: RidesCallbacks, colors: RutaColors) {
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val scroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(scroll)
            .padding(top = statusTop + 12.dp, bottom = navBottom + 96.dp)
            .padding(horizontal = RutaSpacing.screenMargin),
        verticalArrangement = Arrangement.spacedBy(RutaSpacing.cardGap)
    ) {
        Text("Rides", style = MaterialTheme.typography.headlineMedium, color = colors.onSurface)

        if (state.hintTitle != null && state.hintActionLabel != null) {
            RutaListGroup {
                RutaListRow(
                    headline = state.hintTitle,
                    supporting = "Needed to record rides",
                    supportingColor = colors.error,
                    icon = "location_on",
                    trailing = { RutaTonalButton(state.hintActionLabel, onClick = cb.onFixHint) },
                    onClick = cb.onFixHint
                )
            }
        }

        // Live ride card (while riding)
        state.liveRide?.takeIf { it.riding }?.let { live ->
            LiveRideComposeCard(live, colors)
        }

        // This week precision summary strip
        if (state.showWeek) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RutaSectionHeader("This week")
                RutaCard(radius = RutaRadius.tile, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        WeekSummaryCell(state.weekDistanceVal, state.weekDistanceUnit, "Distance", Modifier.weight(1f), cb.onWeekDistance)
                        Box(Modifier.width(1.dp).height(34.dp).background(colors.outlineVariant))
                        WeekSummaryCell(state.weekCountVal, state.weekCountUnit, "Rides", Modifier.weight(1f), cb.onWeekCount)
                        Box(Modifier.width(1.dp).height(34.dp).background(colors.outlineVariant))
                        WeekSummaryCell(state.weekTopVal, state.weekTopUnit, "Top speed", Modifier.weight(1f), cb.onWeekTop)
                    }
                }
            }
        }

        when {
            state.loading && state.dayGroups.isEmpty() -> {
                repeat(3) {
                    RutaCard(radius = RutaRadius.tile) {
                        Box(Modifier.fillMaxWidth().height(56.dp).background(colors.surfaceContainerHigh, RoundedCornerShape(12.dp)))
                    }
                }
            }
            state.error && state.dayGroups.isEmpty() -> {
                RutaCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        RutaIcon("error", size = 32.dp, tint = colors.error)
                        Text("Couldn't load rides", style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
                        RutaTonalButton("Retry", icon = "refresh", onClick = cb.onRetry)
                    }
                }
            }
            state.empty && state.liveRide?.riding != true -> {
                RutaCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        RutaIcon("route", size = 36.dp, tint = colors.onSurfaceVariant)
                        Text("No rides yet", style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
                        if (state.canConnect) {
                            RutaTonalButton("Connect", icon = "electric_moped", onClick = cb.onConnect)
                        }
                    }
                }
            }
            else -> {
                var filterMenuOpen by remember { mutableStateOf(false) }
                Box {
                    RutaChip(
                        label = state.selectedTagFilter?.label ?: "All tags",
                        icon = "tune",
                        containerColor = if (state.selectedTagFilter != null) colors.secondaryContainer else colors.surfaceContainerHigh,
                        contentColor = if (state.selectedTagFilter != null) colors.onSecondaryContainer else colors.onSurface,
                        onClick = { filterMenuOpen = true }
                    )
                    DropdownMenu(
                        expanded = filterMenuOpen,
                        onDismissRequest = { filterMenuOpen = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("All tags") },
                            onClick = { filterMenuOpen = false; cb.onSelectTagFilter(null) }
                        )
                        RideTag.entries.filter { it != RideTag.NONE }.forEach { tag ->
                            DropdownMenuItem(
                                text = { Text(tag.label) },
                                onClick = { filterMenuOpen = false; cb.onSelectTagFilter(tag) }
                            )
                        }
                    }
                }
                val filteredGroups = if (state.selectedTagFilter == null) state.dayGroups
                else state.dayGroups.mapNotNull { grp ->
                    val matching = grp.items.filter { it.tag == state.selectedTagFilter }
                    if (matching.isEmpty()) null else grp.copy(items = matching)
                }
                filteredGroups.forEach { group ->
                    RutaSectionHeader(group.title) {
                        Text(group.totalText, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    }
                    RutaListGroup {
                        group.items.forEachIndexed { idx, item ->
                            if (idx > 0) HorizontalDivider(color = colors.outlineVariant)
                            RideComposeRow(item, colors) { cb.onOpenRide(item.ride) }
                        }
                    }
                }
                if (state.hasOlder) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        RutaTextButton("Show older", onClick = cb.onShowOlder)
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekSummaryCell(value: String, unit: String, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = LocalRutaColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = MaterialTheme.typography.headlineMedium, color = colors.onSurface)
            Spacer(Modifier.width(3.dp))
            Text(unit, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, modifier = Modifier.padding(bottom = 3.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun LiveRideComposeCard(live: RideState, colors: RutaColors) {
    val pulse = if (Motion.enabled()) {
        val inf = rememberInfiniteTransition(label = "liveDot")
        val a by inf.animateFloat(1f, 0.3f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "dotAlpha")
        a
    } else 1f
    val dist = Amounts.distance(live.distanceM)
    RutaCard(containerColor = colors.primaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).alpha(pulse).clip(CircleShape).background(colors.primary))
            Spacer(Modifier.width(8.dp))
            Text("Riding", style = MaterialTheme.typography.titleSmall, color = colors.onPrimaryContainer, modifier = Modifier.weight(1f))
            RutaIcon(
                "my_location",
                filled = live.gps == GpsStatus.FIX,
                size = 18.dp,
                tint = if (live.gps == GpsStatus.FIX) colors.onPrimaryContainer else colors.warning,
                contentDescription = if (live.gps == GpsStatus.FIX) "GPS fix" else "Searching for GPS"
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(dist.value, style = MaterialTheme.typography.displayMedium, color = colors.onPrimaryContainer)
                Spacer(Modifier.width(4.dp))
                Text(dist.unit, style = MaterialTheme.typography.titleMedium, color = colors.onPrimaryContainer, modifier = Modifier.padding(bottom = 6.dp))
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(live.speedKmh.roundToInt().toString(), style = MaterialTheme.typography.displayMedium, color = colors.primary)
                Spacer(Modifier.width(4.dp))
                Text("km/h", style = MaterialTheme.typography.titleMedium, color = colors.onPrimaryContainer, modifier = Modifier.padding(bottom = 6.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        val line = buildString {
            append(Fmt.timer(live.durationS))
            append(" · Top ").append(Amounts.speed(live.peakKmh).text)
            append(" · Avg ").append(Amounts.speed(live.avgKmh).text)
        }
        Text(line, style = MaterialTheme.typography.labelLarge, color = colors.onPrimaryContainer)
    }
}

@Composable
private fun RideComposeRow(item: RideRowUi, colors: RutaColors, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 80.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = RutaSpacing.m, vertical = RutaSpacing.m),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RouteThumbCanvas(item.track, item.ride, colors)
        Spacer(Modifier.width(RutaSpacing.l))
        Column(modifier = Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium, color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(item.timeRange, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1)
            Spacer(Modifier.height(4.dp))
            Text(item.statsLine, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun RouteThumbCanvas(track: List<RidePoint>?, ride: Ride, colors: RutaColors) {
    val density = LocalDensity.current
    val padPx = with(density) { 9.dp.toPx() }
    val sizePx = with(density) { 56.dp.toPx() }
    val pts = remember(track, ride.id) {
        when {
            track != null && track.size >= 2 -> track
            ride.startLat != 0.0 || ride.startLng != 0.0 -> listOf(
                RidePoint(ride.start, ride.startLat, ride.startLng, 0.0, 0.0, 0.0),
                RidePoint(ride.end, ride.endLat, ride.endLng, 0.0, ride.distanceM, 0.0)
            )
            else -> emptyList()
        }
    }
    val xy = remember(pts, sizePx) {
        if (pts.size < 2) FloatArray(0) else RideMath.project(pts, sizePx, sizePx, padPx)
    }

    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(RoundedCornerShape(RutaRadius.thumbnail))
            .background(colors.surfaceContainerHigh),
        contentAlignment = Alignment.Center
    ) {
        if (xy.size < 4) {
            RutaIcon("route", size = 22.dp, tint = colors.onSurfaceVariant)
        } else {
            Canvas(modifier = Modifier.matchParentSize()) {
                val path = Path().apply {
                    moveTo(xy[0], xy[1])
                    for (i in 1 until xy.size / 2) lineTo(xy[2 * i], xy[2 * i + 1])
                }
                val dashed = pts.size == 2 && track?.size != 2
                drawPath(
                    path = path,
                    color = colors.primary,
                    style = Stroke(
                        width = 2.5.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                        pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())) else null
                    )
                )
                drawCircle(colors.onSurfaceVariant, radius = 3.dp.toPx(), center = Offset(xy[0], xy[1]))
                drawCircle(colors.primary, radius = 3.5.dp.toPx(), center = Offset(xy[xy.size - 2], xy[xy.size - 1]))
            }
        }
    }
}

@Composable
private fun RideDetailUi(detail: RideDetailUiState, cb: RidesCallbacks, colors: RutaColors) {
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val scroll = rememberScrollState()
    var menuOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(scroll)
            .padding(top = statusTop + 8.dp, bottom = navBottom + 96.dp)
            .padding(horizontal = RutaSpacing.screenMargin),
        verticalArrangement = Arrangement.spacedBy(RutaSpacing.cardGap)
    ) {
        // Top bar: Back, date title, time subtitle, overflow (Delete)
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = cb.onCloseDetail, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                RutaIcon("arrow_back", tint = colors.onSurface, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(detail.dateTitle, style = MaterialTheme.typography.titleLarge, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail.timeSubtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                    RutaIcon("more_horiz", tint = colors.onSurfaceVariant, contentDescription = "More options")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Delete ride", color = colors.error) },
                        onClick = { menuOpen = false; cb.onDeleteRide() }
                    )
                }
            }
        }

        // Map card: 4 dp primary route on a 20 m dot grid + both place rows inside
        RutaCard(contentPadding = PaddingValues(0.dp)) {
            RideDetailMapCanvas(detail.points, detail.scrubTimestamp, colors)
            Column(modifier = Modifier.padding(RutaSpacing.cardPadding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RutaIcon("trip_origin", size = 18.dp, tint = colors.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Text(detail.fromPlace, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(8.dp))
                    Text(detail.fromTime, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RutaIcon("flag", filled = true, size = 18.dp, tint = colors.primary)
                    Spacer(Modifier.width(12.dp))
                    Text(detail.toPlace, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(8.dp))
                    Text(detail.toTime, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Time", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                            Text(listOfNotNull(detail.durationVal, detail.durationUnit).joinToString(" "), style = MaterialTheme.typography.titleSmall, color = colors.primary)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Distance", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                            Text(listOfNotNull(detail.distanceVal, detail.distanceUnit).joinToString(" "), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Battery", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                            Text(listOfNotNull(detail.usedVal, detail.usedUnit).joinToString(" "), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        }
                    }
                }
            }
        }

        // Open in Maps (tonal) + Share (outlined)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (detail.hasCoords) {
                RutaTonalButton("Open in Maps", icon = "map", modifier = Modifier.weight(1f), onClick = cb.onOpenMaps)
            }
            RutaOutlinedButton("Share", icon = "share", modifier = Modifier.weight(1f), onClick = cb.onShareRide)
        }

        // 2x3 Stat tiles
        Column(verticalArrangement = Arrangement.spacedBy(RutaSpacing.tileGap)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RutaSpacing.tileGap)) {
                RutaMetricTile("route", "Distance", detail.distanceVal, detail.distanceUnit, Modifier.weight(1f)) { cb.onTileClick(0) }
                RutaMetricTile("timer", "Duration", detail.durationVal, detail.durationUnit, Modifier.weight(1f)) { cb.onTileClick(1) }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RutaSpacing.tileGap)) {
                RutaMetricTile("speed", "Top speed", detail.peakVal, detail.peakUnit, Modifier.weight(1f)) { cb.onTileClick(2) }
                RutaMetricTile("avg_pace", "Average", detail.avgVal, detail.avgUnit, Modifier.weight(1f)) { cb.onTileClick(3) }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RutaSpacing.tileGap)) {
                RutaMetricTile("battery_5_bar", "Battery used", detail.usedVal, detail.usedUnit, Modifier.weight(1f)) { cb.onTileClick(4) }
                RutaMetricTile("bolt", "Efficiency", detail.effVal, detail.effUnit, Modifier.weight(1f)) { cb.onTileClick(5) }
            }
        }

        // Ride Tag (Dropdown) + Note + Savings
        var tagMenuOpen by remember { mutableStateOf(false) }
        RutaListGroup {
            Box {
                RutaListRow(
                    headline = "Ride tag",
                    supporting = detail.tag.label,
                    icon = "tune",
                    trailing = { RutaIcon("expand_more", tint = colors.onSurfaceVariant) },
                    onClick = { tagMenuOpen = true }
                )
                DropdownMenu(
                    expanded = tagMenuOpen,
                    onDismissRequest = { tagMenuOpen = false }
                ) {
                    RideTag.selectable.forEach { tag ->
                        DropdownMenuItem(
                            text = { Text(tag.label) },
                            onClick = {
                                tagMenuOpen = false
                                cb.onSetRideTag(tag)
                            }
                        )
                    }
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            RutaListRow(
                headline = "Note",
                supporting = detail.note.ifBlank { "Add a short note" },
                icon = "info",
                trailing = { RutaIcon("chevron_right", tint = colors.onSurfaceVariant) },
                onClick = cb.onEditRideNote
            )
            if (detail.savedText.isNotBlank()) {
                HorizontalDivider(color = colors.outlineVariant)
                RutaListRow(
                    headline = "Trip savings",
                    supporting = "${detail.costText} · Saved ${detail.savedText} vs petrol",
                    icon = "bolt"
                )
            }
        }

        // Speed chart
        RutaCard {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Speed", style = MaterialTheme.typography.titleMedium, color = colors.onSurface, modifier = Modifier.weight(1f))
                Text(detail.scrubLabel, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            }
            Spacer(Modifier.height(12.dp))
            RutaAndroidView(
                factory = { ctx ->
                    LineChart(ctx).apply {
                        heightDp = 200
                        includeZero = true
                        minSpan = 20.0
                        valueFormat = { Fmt.speed(it) }
                    }
                },
                modifier = Modifier.fillMaxWidth().height(200.dp),
                update = cb.onBindSpeedChart
            )
        }
    }
}

@Composable
private fun RideDetailMapCanvas(points: List<RidePoint>, scrubTime: Long?, colors: RutaColors) {
    val density = LocalDensity.current
    val padPx = with(density) { 28.dp.toPx() }
    val heightPx = with(density) { 210.dp.toPx() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(210.dp)
            .clip(RoundedCornerShape(topStart = RutaRadius.card, topEnd = RutaRadius.card))
            .background(colors.surfaceContainerHigh),
        contentAlignment = Alignment.Center
    ) {
        if (points.size < 2) {
            RutaIcon("route", size = 36.dp, tint = colors.onSurfaceVariant)
        } else {
            Canvas(modifier = Modifier.matchParentSize()) {
                // 20 dp dot grid
                val step = 20.dp.toPx()
                val gridColor = colors.outlineVariant.copy(alpha = 0.55f)
                var gx = step
                while (gx < size.width) {
                    var gy = step
                    while (gy < size.height) {
                        drawCircle(gridColor, radius = 1.dp.toPx(), center = Offset(gx, gy))
                        gy += step
                    }
                    gx += step
                }
                val xy = RideMath.project(points, size.width, heightPx, padPx)
                if (xy.size >= 4) {
                    val path = Path().apply {
                        moveTo(xy[0], xy[1])
                        for (i in 1 until xy.size / 2) lineTo(xy[2 * i], xy[2 * i + 1])
                    }
                    drawPath(
                        path = path,
                        color = colors.primary,
                        style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    drawCircle(colors.onSurfaceVariant, radius = 5.dp.toPx(), center = Offset(xy[0], xy[1]))
                    drawCircle(colors.surfaceContainerHigh, radius = 7.dp.toPx(), center = Offset(xy[xy.size - 2], xy[xy.size - 1]))
                    drawCircle(colors.primary, radius = 5.dp.toPx(), center = Offset(xy[xy.size - 2], xy[xy.size - 1]))
                    if (scrubTime != null) {
                        val idx = points.indices.minByOrNull { kotlin.math.abs(points[it].time - scrubTime) } ?: 0
                        val mx = xy[2 * idx]
                        val my = xy[2 * idx + 1]
                        drawCircle(colors.onSurface, radius = 6.dp.toPx(), center = Offset(mx, my))
                        drawCircle(colors.tertiary, radius = 4.dp.toPx(), center = Offset(mx, my))
                    }
                }
            }
        }
    }
}
