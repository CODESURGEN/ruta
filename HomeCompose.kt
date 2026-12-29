package dev.codesurgen.ruta

import android.media.session.PlaybackState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

data class HomeUiState(
    val scooterName: String = "My scooter",
    val subtitle: String? = null,
    val demoLabel: String? = null,
    val linkPhase: LinkPhase = LinkPhase.IDLE,
    val connectionLabel: String = "Offline",
    val connectionAttention: Boolean = false,
    val reconnecting: Boolean = false,
    val sweepCounter: Int = 0,
    val totalSoc: Double? = null,
    val pack1Soc: Double? = null,
    val pack2Soc: Double? = null,
    val packCount: Int = 2,
    val rangeKm: Double? = null,
    val rangeEstimated: Boolean = true,
    val speedKmh: Double = 0.0,
    val moving: Boolean = false,
    val charging: Boolean = false,
    val batteryFresh: Boolean = false,
    val warningLabel: String? = null,
    val callState: CallState? = null,
    val callOnScooter: Boolean = false,
    val callDetail: String = "",
    val navSummary: HomeNavSummary? = null,
    val liveCard: HomeLiveCard? = null,
    val parked: HomeParkedCard? = null,
    val healthText: String = Amounts.NONE,
    val tempLabel: String = "Battery temp",
    val tempIcon: String = "device_thermostat",
    val tempValue: String = Amounts.NONE,
    val tempUnit: String? = null,
    val todayValue: String = Amounts.NONE,
    val todayUnit: String? = null,
    val fourthLabel: String = "Efficiency",
    val fourthIcon: String = "bolt",
    val fourthValue: String = Amounts.NONE,
    val fourthUnit: String? = null,
    val showHealth: Boolean = true,
    val showTemp: Boolean = true,
    val vehicleState: VehicleState? = null,
    val showIgnition: Boolean = true,
    val showHandleLock: Boolean = true,
    val showImmobilised: Boolean = true,
    val showSpeedLimit: Boolean = true,
    val media: MediaState? = null,
    val mediaOnScooter: Boolean = false,
    val lastRideTitle: String? = null,
    val lastRideSupporting: String? = null,
    val hasActiveScooter: Boolean = true
)

data class HomeNavSummary(
    val icon: String,
    val road: String,
    val supporting: String
)

data class HomeLiveCard(
    val isCharging: Boolean,
    val title: String,
    val gpsSearching: Boolean,
    val statAValue: String,
    val statAUnit: String?,
    val statBValue: String,
    val statBUnit: String?,
    val statCValue: String,
    val statCUnit: String?
)

data class HomeParkedCard(
    val headline: String,
    val supporting: String
)

data class HomeCallbacks(
    val onDemoChip: () -> Unit,
    val onScooterSheet: () -> Unit,
    val onAnswerCall: () -> Unit,
    val onEndCall: () -> Unit,
    val onOpenNavigate: () -> Unit,
    val onExplainBattery: () -> Unit,
    val onExplainPack1: () -> Unit,
    val onExplainPack2: () -> Unit,
    val onWarning: () -> Unit,
    val onExplainLive: () -> Unit,
    val onExplainParked: () -> Unit,
    val onWalkParked: () -> Unit,
    val onExplainHealth: () -> Unit,
    val onExplainTempOrOdo: () -> Unit,
    val onExplainToday: () -> Unit,
    val onExplainFourth: () -> Unit,
    val onExplainIgnition: () -> Unit,
    val onExplainLock: () -> Unit,
    val onExplainImmobilised: () -> Unit,
    val onExplainSpeedLimit: () -> Unit,
    val onMediaAction: (Int) -> Unit,
    val onOpenLastRide: () -> Unit,
    val onConnect: () -> Unit,
    val onOpenChargers: () -> Unit
)

@Composable
fun HomeScreenUi(state: HomeUiState, cb: HomeCallbacks) {
    val colors = LocalRutaColors.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val scroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(scroll)
            .padding(top = statusTop + 8.dp, bottom = navBottom + 96.dp)
            .padding(horizontal = RutaSpacing.screenMargin),
        verticalArrangement = Arrangement.spacedBy(RutaSpacing.cardGap)
    ) {
        // Top bar: nickname, BLE name (+ Synced), Demo chip, Connection chip, overflow
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.scooterName,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!state.subtitle.isNullOrBlank()) {
                    Text(
                        text = state.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (state.demoLabel != null) {
                RutaDemoChip(state.demoLabel, onClick = cb.onDemoChip)
                Spacer(Modifier.width(4.dp))
            }
            val chipBg = when {
                state.connectionAttention -> colors.errorContainer
                state.linkPhase == LinkPhase.READY -> colors.primaryContainer
                else -> colors.surfaceContainerHigh
            }
            val chipFg = when {
                state.connectionAttention -> colors.onErrorContainer
                state.linkPhase == LinkPhase.READY -> colors.onPrimaryContainer
                else -> colors.onSurfaceVariant
            }
            val chipIcon = when (state.linkPhase) {
                LinkPhase.READY -> "bluetooth_connected"
                LinkPhase.CONNECTING -> "bluetooth_searching"
                LinkPhase.IDLE -> "bluetooth_disabled"
            }
            RutaChip(
                label = state.connectionLabel,
                icon = chipIcon,
                containerColor = chipBg,
                contentColor = chipFg,
                borderColor = null,
                onClick = cb.onScooterSheet
            )
            IconButton(
                onClick = cb.onScooterSheet,
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            ) {
                RutaIcon("more_horiz", tint = colors.onSurfaceVariant, contentDescription = "Scooter options")
            }
        }

        // Call banner (when active)
        state.callState?.takeIf { it.phase != CallPhase.IDLE }?.let { call ->
            RutaCard(containerColor = colors.primaryContainer) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(40.dp).clip(CircleShape).background(colors.onPrimaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        RutaIcon("phone_in_talk", filled = true, size = 20.dp, tint = colors.primaryContainer)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(call.display ?: "Unknown caller", style = MaterialTheme.typography.titleMedium, color = colors.onPrimaryContainer)
                        Text(state.callDetail, style = MaterialTheme.typography.bodyMedium, color = colors.onPrimaryContainer)
                    }
                    if (state.callOnScooter) {
                        RutaIcon("electric_moped", filled = true, size = 20.dp, tint = colors.onPrimaryContainer, contentDescription = "On scooter display")
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (call.inCall) {
                        RutaOutlinedButton(
                            text = if (call.phase == CallPhase.RINGING) "Decline" else "End",
                            icon = "call_end",
                            modifier = Modifier.weight(1f),
                            onClick = cb.onEndCall
                        )
                    }
                    if (call.phase == CallPhase.RINGING) {
                        RutaPrimaryButton(
                            text = "Answer",
                            icon = "call",
                            modifier = Modifier.weight(1f),
                            onClick = cb.onAnswerCall
                        )
                    }
                }
            }
        }

        // Active navigation handoff
        state.navSummary?.let { nav ->
            RutaListGroup {
                RutaListRow(
                    headline = nav.road,
                    supporting = nav.supporting,
                    icon = nav.icon,
                    iconFilled = true,
                    trailing = { RutaIcon("chevron_right", tint = colors.onSurfaceVariant) },
                    onClick = cb.onOpenNavigate
                )
            }
        }

        // Hero cluster: 240° arc gauge + range/speed + F/R balance
        HomeClusterHero(state, cb)

        // Range while moving + warning chip row (fixed 48 dp height)
        if (state.moving || state.warningLabel != null) {
            Row(
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.moving && state.rangeKm != null) {
                    val km = state.rangeKm.roundToInt()
                    RutaChip(
                        label = "$km km",
                        icon = "battery_5_bar",
                        containerColor = colors.surfaceContainerHigh,
                        contentColor = colors.onSurface,
                        onClick = cb.onExplainBattery
                    )
                }
                if (state.warningLabel != null) {
                    if (state.moving && state.rangeKm != null) Spacer(Modifier.width(8.dp))
                    RutaChip(
                        label = state.warningLabel,
                        icon = "warning",
                        containerColor = colors.warningContainer,
                        contentColor = colors.onWarningContainer,
                        borderColor = null,
                        onClick = cb.onWarning
                    )
                }
            }
        }

        // Dark Obsidian Action Dock (Connect / Nearby chargers)
        HomeObsidianDock(state = state, cb = cb)

        // Live ride / charging card
        state.liveCard?.let { live ->
            RutaCard(onClick = cb.onExplainLive) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RutaIcon(
                        if (live.isCharging) "ev_station" else "two_wheeler",
                        filled = true,
                        tint = if (live.isCharging) colors.charging else colors.primary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(live.title, style = MaterialTheme.typography.titleMedium, color = colors.onSurface, modifier = Modifier.weight(1f))
                    if (live.gpsSearching) {
                        RutaIcon("location_on", size = 18.dp, tint = colors.warning, contentDescription = "Searching for GPS")
                    }
                }
                Spacer(Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        LiveStatCell(live.statAValue, live.statAUnit, Modifier.weight(1f))
                        LiveStatCell(live.statBValue, live.statBUnit, Modifier.weight(1f))
                        LiveStatCell(live.statCValue, live.statCUnit, Modifier.weight(1f))
                    }
                }
            }
        }

        // Parked spot (while disconnected)
        state.parked?.let { parked ->
            RutaListGroup {
                RutaListRow(
                    headline = parked.headline,
                    supporting = parked.supporting,
                    icon = "pin_drop",
                    trailing = { RutaTonalButton("Walk", onClick = cb.onWalkParked) },
                    onClick = cb.onExplainParked
                )
            }
        }

        // 2x2 Metric tiles
        val dimmed = state.linkPhase != LinkPhase.READY || !state.batteryFresh
        Column(verticalArrangement = Arrangement.spacedBy(RutaSpacing.tileGap)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RutaSpacing.tileGap)) {
                if (state.showHealth) {
                    RutaMetricTile(
                        icon = "ecg_heart",
                        label = "Battery health",
                        value = state.healthText,
                        unit = if (state.healthText != Amounts.NONE) "%" else null,
                        dimmed = dimmed,
                        modifier = Modifier.weight(1f),
                        onClick = cb.onExplainHealth
                    )
                }
                if (state.showTemp) {
                    RutaMetricTile(
                        icon = state.tempIcon,
                        label = state.tempLabel,
                        value = state.tempValue,
                        unit = state.tempUnit,
                        dimmed = dimmed,
                        modifier = Modifier.weight(1f),
                        onClick = cb.onExplainTempOrOdo
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RutaSpacing.tileGap)) {
                RutaMetricTile(
                    icon = "route",
                    label = "Today",
                    value = state.todayValue,
                    unit = state.todayUnit,
                    modifier = Modifier.weight(1f),
                    onClick = cb.onExplainToday
                )
                RutaMetricTile(
                    icon = state.fourthIcon,
                    label = state.fourthLabel,
                    value = state.fourthValue,
                    unit = state.fourthUnit,
                    dimmed = dimmed && state.fourthLabel == "Efficiency",
                    modifier = Modifier.weight(1f),
                    onClick = cb.onExplainFourth
                )
            }
        }

        // Vehicle state row (when READY)
        state.vehicleState?.takeIf { state.linkPhase == LinkPhase.READY }?.let { vs ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.showIgnition) {
                    IconButton(onClick = cb.onExplainIgnition, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                        RutaIcon(
                            "power_settings_new",
                            filled = vs.ignitionOn,
                            tint = if (vs.ignitionOn) colors.primary else colors.onSurfaceVariant,
                            size = 20.dp,
                            contentDescription = if (vs.ignitionOn) "Ignition on" else "Ignition off"
                        )
                    }
                }
                if (state.showHandleLock) {
                    IconButton(onClick = cb.onExplainLock, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                        RutaIcon(
                            if (vs.handleLocked) "lock" else "lock_open",
                            tint = colors.onSurfaceVariant,
                            size = 20.dp,
                            contentDescription = if (vs.handleLocked) "Handle locked" else "Handle unlocked"
                        )
                    }
                }
                if (state.showImmobilised && vs.immobilised) {
                    RutaChip(
                        label = "Immobilised",
                        icon = "shield",
                        containerColor = colors.warningContainer,
                        contentColor = colors.onWarningContainer,
                        borderColor = null,
                        onClick = cb.onExplainImmobilised
                    )
                }
                if (state.showSpeedLimit && vs.speedLimit > 0) {
                    RutaChip(
                        label = "${vs.speedLimit} km/h",
                        icon = "speed",
                        containerColor = colors.secondaryContainer,
                        contentColor = colors.onSecondaryContainer,
                        borderColor = null,
                        onClick = cb.onExplainSpeedLimit
                    )
                }
            }
        }

        // Last ride chevron row
        if (state.lastRideTitle != null) {
            RutaListGroup {
                RutaListRow(
                    headline = state.lastRideTitle,
                    supporting = state.lastRideSupporting,
                    icon = "route",
                    trailing = { RutaIcon("chevron_right", tint = colors.onSurfaceVariant) },
                    onClick = cb.onOpenLastRide
                )
            }
        }

        // Now playing (only when playing or paused)
        state.media?.takeIf { it.playing || it.playbackState == PlaybackState.STATE_PAUSED }?.let { m ->
            RutaCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RutaIcon("music_note", tint = colors.primary)
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(m.title.ifBlank { "Music" }, style = MaterialTheme.typography.titleMedium, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (m.artist.isNotBlank()) {
                            Text(m.artist, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (state.mediaOnScooter) {
                        RutaIcon("electric_moped", filled = true, size = 18.dp, tint = colors.primary, contentDescription = "On scooter display")
                    }
                }
                if (m.durationMs > 0) {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { (m.positionMs.toFloat() / m.durationMs.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                        color = colors.primary,
                        trackColor = colors.surfaceContainerHighest
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RutaTonalButton("", icon = "skip_previous", modifier = Modifier.weight(1f)) { cb.onMediaAction(0) }
                    RutaTonalButton("", icon = if (m.playing) "pause" else "play_arrow", modifier = Modifier.weight(1f)) { cb.onMediaAction(1) }
                    RutaTonalButton("", icon = "skip_next", modifier = Modifier.weight(1f)) { cb.onMediaAction(2) }
                }
            }
        }
    }
}

@Composable
private fun HomeObsidianDock(state: HomeUiState, cb: HomeCallbacks) {
    val colors = LocalRutaColors.current
    val isOffline = state.linkPhase == LinkPhase.IDLE
    val dockBg = Color(0xFF0E141E)
    val dockSurface = Color(0xFF1A2332)
    val dockBorder = Color.White.copy(alpha = 0.12f)
    val rangeSummary = state.rangeKm?.let { "${it.roundToInt()} km range" } ?: "Ready to ride"
    val socSummary = state.totalSoc?.let { "${it.roundToInt()}%" } ?: Amounts.NONE

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = dockBg,
        border = BorderStroke(1.dp, dockBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isOffline) "Scooter link" else "Fast chargers",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White.copy(alpha = 0.72f)
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = if (isOffline) rangeSummary else socSummary,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                    if (!isOffline) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "· $rangeSummary",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.primary
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = dockSurface,
                    border = BorderStroke(1.dp, dockBorder),
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .clickable(onClick = cb.onOpenChargers)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        RutaIcon(
                            name = "ev_station",
                            filled = true,
                            tint = colors.primary,
                            size = 22.dp,
                            contentDescription = "Nearby chargers"
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = colors.primary,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = if (isOffline) cb.onConnect else cb.onOpenChargers)
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RutaIcon(
                            name = if (isOffline) "electric_moped" else "bolt",
                            filled = true,
                            tint = colors.onPrimary,
                            size = 20.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = when {
                                isOffline && state.hasActiveScooter -> "Connect"
                                isOffline -> "Add scooter"
                                else -> "Nearby chargers"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioScooterStage(
    accent: Color,
    isLive: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalRutaColors.current
    val framePath = remember { Path() }
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.58f

        // Soft studio glow behind scooter
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(
                    accent.copy(alpha = if (isLive) 0.24f else 0.10f),
                    Color.Transparent
                ),
                center = Offset(cx, cy - h * 0.08f),
                radius = w * 0.44f
            ),
            topLeft = Offset(cx - w * 0.44f, 0f),
            size = Size(w * 0.88f, h)
        )

        // Glowing studio podium ellipse
        val podiumW = w * 0.52f
        val podiumH = h * 0.22f
        val podiumTop = cy + h * 0.18f
        drawOval(
            brush = Brush.verticalGradient(
                0.0f to accent.copy(alpha = 0.10f),
                1.0f to accent.copy(alpha = 0.26f)
            ),
            topLeft = Offset(cx - podiumW * 0.5f, podiumTop),
            size = Size(podiumW, podiumH)
        )
        drawOval(
            color = accent.copy(alpha = if (isLive) 0.72f else 0.30f),
            topLeft = Offset(cx - podiumW * 0.5f, podiumTop),
            size = Size(podiumW, podiumH),
            style = Stroke(width = 1.6.dp.toPx())
        )

        // Side-profile sleek EV scooter silhouette on podium
        val wheelR = h * 0.13f
        val rearX = cx - w * 0.13f
        val frontX = cx + w * 0.14f
        val wheelY = podiumTop + podiumH * 0.34f - wheelR * 0.55f

        // Rear & front wheels
        drawCircle(color = Color(0xFF14181F), radius = wheelR, center = Offset(rearX, wheelY))
        drawCircle(color = accent.copy(alpha = 0.65f), radius = wheelR * 0.52f, center = Offset(rearX, wheelY), style = Stroke(2.dp.toPx()))
        drawCircle(color = Color(0xFF14181F), radius = wheelR, center = Offset(frontX, wheelY))
        drawCircle(color = accent.copy(alpha = 0.65f), radius = wheelR * 0.52f, center = Offset(frontX, wheelY), style = Stroke(2.dp.toPx()))

        // Deck + body + stem
        framePath.reset()
        framePath.moveTo(rearX - wheelR * 0.3f, wheelY - wheelR * 0.6f)
        framePath.lineTo(rearX + w * 0.05f, wheelY - h * 0.20f)
        framePath.lineTo(frontX - w * 0.05f, wheelY - h * 0.18f)
        framePath.lineTo(frontX - w * 0.07f, wheelY - h * 0.46f)
        drawPath(
            path = framePath,
            color = colors.onSurface.copy(alpha = 0.85f),
            style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
        )

        // Handlebar + glowing headlight dot
        val topStemX = frontX - w * 0.07f
        val topStemY = wheelY - h * 0.46f
        drawLine(
            color = colors.onSurface,
            start = Offset(topStemX - 8.dp.toPx(), topStemY),
            end = Offset(topStemX + 8.dp.toPx(), topStemY),
            strokeWidth = 3.5.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawCircle(
            color = accent,
            radius = 3.5.dp.toPx(),
            center = Offset(topStemX + 6.dp.toPx(), topStemY + 6.dp.toPx())
        )
    }
}

@Composable
private fun HomeClusterHero(state: HomeUiState, cb: HomeCallbacks) {
    val colors = LocalRutaColors.current
    val offline = state.linkPhase == LinkPhase.IDLE
    val contentAlpha = if (offline) 0.55f else 1f
    val targetFraction = ((state.totalSoc ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)

    val sweepAnim = remember { Animatable(1f) }
    LaunchedEffect(state.sweepCounter) {
        if (state.sweepCounter > 0 && Motion.enabled()) {
            sweepAnim.snapTo(0f)
            sweepAnim.animateTo(1f, tween(900, easing = FastOutSlowInEasing))
        } else {
            sweepAnim.snapTo(1f)
        }
    }

    val animatedFraction by animateFloatAsState(
        targetValue = if (sweepAnim.value < 0.99f) sweepAnim.value else targetFraction,
        animationSpec = if (Motion.enabled()) spring(stiffness = Motion.STIFFNESS, dampingRatio = Motion.DAMPING) else snap(),
        label = "socArc"
    )

    val arcColor = when {
        state.charging -> colors.charging
        state.totalSoc == null -> colors.outline
        else -> colors.batteryColor(state.totalSoc)
    }

    val spoken = buildString {
        if (state.moving) append("Speed ${state.speedKmh.roundToInt()} km/h. ")
        else if (state.rangeKm != null) append("Range ${state.rangeKm.roundToInt()} kilometres${if (state.rangeEstimated) ", estimated" else ""}. ")
        state.totalSoc?.let { append("Battery ${it.roundToInt()} percent.") }
    }.ifBlank { "Battery cluster" }

    RutaCard(
        radius = RutaRadius.hero,
        contentPadding = PaddingValues(RutaSpacing.cardPadding),
        modifier = Modifier.semantics { contentDescription = "$spoken Double-tap for details" },
        onClick = cb.onExplainBattery
    ) {
        StudioScooterStage(
            accent = arcColor,
            isLive = !offline,
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp)
                .alpha(contentAlpha)
        )
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier.fillMaxWidth().height(196.dp).alpha(contentAlpha),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(200.dp)) {
                val stroke = Stroke(width = 14.dp.toPx(), cap = StrokeCap.Round)
                val pad = 10.dp.toPx()
                val arcSize = Size(size.width - pad * 2, size.height - pad * 2)
                val topLeft = Offset(pad, pad)
                drawArc(
                    color = colors.surfaceContainerHighest,
                    startAngle = 150f,
                    sweepAngle = 240f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = stroke
                )
                if (animatedFraction > 0.005f) {
                    drawArc(
                        color = arcColor,
                        startAngle = 150f,
                        sweepAngle = 240f * animatedFraction,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = stroke
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val centerValue = when {
                    state.moving -> state.speedKmh.roundToInt().toString()
                    state.rangeKm != null -> state.rangeKm.roundToInt().toString()
                    else -> Amounts.NONE
                }
                val centerUnit = if (state.moving) "km/h" else if (state.rangeKm != null) "km" else ""
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = centerValue,
                        style = MaterialTheme.typography.displayLarge,
                        color = colors.onSurface
                    )
                    if (centerUnit.isNotEmpty()) {
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = centerUnit,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                }
                if (!state.moving && state.rangeKm != null && state.rangeEstimated) {
                    Text("est.", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
                val socText = state.totalSoc?.let { "${it.roundToInt()} %" } ?: Amounts.NONE
                Text(
                    text = if (state.charging) "$socText · Charging" else socText,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (state.charging) colors.charging else colors.onSurfaceVariant
                )
            }
        }

        if (state.packCount > 1 && (state.pack1Soc != null || state.pack2Soc != null)) {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth().alpha(contentAlpha),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PackBar("Front", state.pack1Soc, Modifier.weight(1f), cb.onExplainPack1)
                PackBar("Rear", state.pack2Soc, Modifier.weight(1f), cb.onExplainPack2)
            }
        }
    }
}

@Composable
private fun PackBar(label: String, soc: Double?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = LocalRutaColors.current
    val frac = ((soc ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            Text(soc?.let { "${it.roundToInt()} %" } ?: Amounts.NONE, style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
        }
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { frac },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = colors.batteryColor(soc),
            trackColor = colors.surfaceContainerHighest
        )
    }
}

@Composable
private fun LiveStatCell(value: String, unit: String?, modifier: Modifier = Modifier) {
    val colors = LocalRutaColors.current
    Row(modifier = modifier, verticalAlignment = Alignment.Bottom) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
        if (!unit.isNullOrBlank()) {
            Spacer(Modifier.width(4.dp))
            Text(unit, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, modifier = Modifier.padding(bottom = 2.dp))
        }
    }
}
