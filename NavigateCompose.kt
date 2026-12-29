package dev.codesurgen.ruta

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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

data class NavigateUiState(
    val hasRoute: Boolean = false,
    val endedLongRoute: Boolean = false,
    val turn: Int? = null,
    val thenTurn: Int? = null,
    val distanceText: String = "",
    val distanceUnit: String = "",
    val road: String = "",
    val arrivalText: String = "—",
    val arrivalUnit: String? = null,
    val timeLeftText: String = "—",
    val timeLeftUnit: String? = null,
    val kmLeftText: String = "—",
    val kmLeftUnit: String? = null,
    val statusLabel: String = "Offline",
    val statusTone: Tone = Tone.NEUTRAL,
    val isLive: Boolean = false,
    val isTileVivid: Boolean = false,
    val isErrorStatus: Boolean = false,
    val heroContentDesc: String = "No route. Start navigation in Google Maps.",
    val rangeVerdict: RangeVerdict? = null,
    val showAccessRow: Boolean = false,
    val accessButtonLabel: String = "Allow",
    val showLocationRow: Boolean = false,
    val locationSupporting: String = "Needed",
    val locationButtonLabel: String = "Allow",
    val showScooterRow: Boolean = false,
    val scooterConnecting: Boolean = false,
    val showDisplaySwitch: Boolean = true,
    val directionsEnabled: Boolean = true,
    val showSetupRow: Boolean = false,
    val showSetupTopAction: Boolean = false,
    val showTroubleshootRow: Boolean = true,
    val troubleshootSupporting: String? = "Quick checks"
)

class NavigateCallbacks(
    val onExplainHero: () -> Unit,
    val onExplainRange: () -> Unit,
    val onOpenMaps: () -> Unit,
    val onToggleDirections: (Boolean) -> Unit,
    val onRequestAccess: () -> Unit,
    val onRequestLocation: () -> Unit,
    val onConnect: () -> Unit,
    val onShowSetup: () -> Unit,
    val onShowTroubleshoot: () -> Unit
)

@Composable
fun NavigateScreenUi(
    state: NavigateUiState,
    callbacks: NavigateCallbacks,
    modifier: Modifier = Modifier
) {
    val colors = LocalRutaColors.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val scroll = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(scroll)
            .padding(top = statusTop + 12.dp, bottom = navBottom + 96.dp)
            .padding(horizontal = RutaSpacing.screenMargin)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Navigate",
                style = MaterialTheme.typography.headlineLarge,
                color = colors.onSurface
            )
            if (state.showSetupTopAction) {
                IconButton(
                    onClick = callbacks.onShowSetup,
                    modifier = Modifier.size(48.dp)
                ) {
                    RutaIcon(
                        name = "info",
                        contentDescription = "Scooter display setup",
                        tint = colors.onSurfaceVariant,
                        size = 24.dp
                    )
                }
            }
        }

        GlassRoadCockpitHero(
            state = state,
            onClick = callbacks.onExplainHero
        )

        AnimatedVisibility(visible = state.rangeVerdict != null) {
            state.rangeVerdict?.let { verdict ->
                Column {
                    Spacer(Modifier.height(RutaSpacing.cardGap))
                    RangeVerdictChip(verdict = verdict, onClick = callbacks.onExplainRange)
                }
            }
        }

        Spacer(Modifier.height(RutaSpacing.cardGap))
        RutaPrimaryButton(
            text = "Open Maps",
            onClick = callbacks.onOpenMaps,
            icon = "map",
            modifier = Modifier.fillMaxWidth()
        )

        val hasControls = state.showDisplaySwitch || state.showAccessRow ||
            state.showLocationRow || state.showScooterRow ||
            state.showSetupRow || state.showTroubleshootRow
        if (hasControls) {
            Spacer(Modifier.height(RutaSpacing.sectionGap))
            RutaListGroup {
                var needsDivider = false
                if (state.showDisplaySwitch) {
                    RutaSwitchRow(
                        headline = "Scooter display",
                        supporting = "Turn arrow, distance and road",
                        icon = "electric_moped",
                        checked = state.directionsEnabled,
                        onCheckedChange = callbacks.onToggleDirections
                    )
                    needsDivider = true
                }
                if (state.showAccessRow) {
                    if (needsDivider) HorizontalDivider(color = colors.outlineVariant)
                    RutaListRow(
                        headline = "Notification access",
                        supporting = "Needed to read Maps directions",
                        supportingColor = colors.error,
                        icon = "notifications",
                        trailing = {
                            RutaTonalButton(
                                text = state.accessButtonLabel,
                                onClick = callbacks.onRequestAccess
                            )
                        },
                        onClick = callbacks.onRequestAccess
                    )
                    needsDivider = true
                }
                if (state.showLocationRow) {
                    if (needsDivider) HorizontalDivider(color = colors.outlineVariant)
                    RutaListRow(
                        headline = "Location",
                        supporting = state.locationSupporting,
                        supportingColor = colors.error,
                        icon = "location_on",
                        trailing = {
                            RutaTonalButton(
                                text = state.locationButtonLabel,
                                onClick = callbacks.onRequestLocation
                            )
                        },
                        onClick = callbacks.onRequestLocation
                    )
                    needsDivider = true
                }
                if (state.showScooterRow) {
                    if (needsDivider) HorizontalDivider(color = colors.outlineVariant)
                    RutaListRow(
                        headline = "Scooter",
                        supporting = if (state.scooterConnecting) "Connecting" else "Offline",
                        icon = if (state.scooterConnecting) "bluetooth_searching" else "bluetooth_disabled",
                        trailing = {
                            if (state.scooterConnecting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.5.dp,
                                    color = colors.primary
                                )
                            } else {
                                RutaTonalButton(
                                    text = "Connect",
                                    onClick = callbacks.onConnect
                                )
                            }
                        },
                        onClick = if (state.scooterConnecting) null else callbacks.onConnect
                    )
                    needsDivider = true
                }
                if (state.showSetupRow) {
                    if (needsDivider) HorizontalDivider(color = colors.outlineVariant)
                    RutaListRow(
                        headline = "Scooter display setup",
                        supporting = "Enable Navigation widget",
                        icon = "tune",
                        trailing = {
                            RutaIcon("chevron_right", tint = colors.onSurfaceVariant)
                        },
                        onClick = callbacks.onShowSetup
                    )
                    needsDivider = true
                }
                if (state.showTroubleshootRow) {
                    if (needsDivider) HorizontalDivider(color = colors.outlineVariant)
                    RutaListRow(
                        headline = "Directions not showing?",
                        supporting = state.troubleshootSupporting,
                        icon = "info",
                        trailing = {
                            RutaIcon("chevron_right", tint = colors.onSurfaceVariant)
                        },
                        onClick = callbacks.onShowTroubleshoot
                    )
                }
            }
        }
    }
}

@Composable
private fun GlassRoadCockpitHero(
    state: NavigateUiState,
    onClick: () -> Unit
) {
    val colors = LocalRutaColors.current
    val animated = Motion.enabled()

    val tileBg by animateColorAsState(
        targetValue = if (state.isTileVivid) colors.primaryContainer else colors.surfaceContainerHigh,
        animationSpec = if (animated) tween(200) else snap(),
        label = "navTileBg"
    )
    val tileFg by animateColorAsState(
        targetValue = if (state.isTileVivid) colors.onPrimaryContainer else colors.onSurface,
        animationSpec = if (animated) tween(200) else snap(),
        label = "navTileFg"
    )

    val dotColor = when (state.statusTone) {
        Tone.PRIMARY -> colors.primary
        Tone.TERTIARY -> colors.tertiary
        Tone.WARNING -> colors.warning
        Tone.ERROR -> colors.error
        Tone.SECONDARY -> colors.onSecondaryContainer
        Tone.NEUTRAL -> colors.outline
    }
    val dotAlpha = if (state.isLive && animated) {
        val transition = rememberInfiniteTransition(label = "navDotPulse")
        val a by transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.35f,
            animationSpec = infiniteRepeatable(
                animation = tween(1200),
                repeatMode = RepeatMode.Reverse
            ),
            label = "navDotAlpha"
        )
        a
    } else 1f

    val lanePhase = if (state.hasRoute && state.isLive && animated) {
        val transition = rememberInfiniteTransition(label = "roadMotion")
        val p by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(900),
                repeatMode = RepeatMode.Restart
            ),
            label = "lanePhase"
        )
        p
    } else 0f

    val heroShape = RoundedCornerShape(RutaRadius.hero)
    val glassBorder = colors.onSurface.copy(alpha = 0.14f)
    val glassBg = colors.surface.copy(alpha = 0.72f)
    val glassCardBg = colors.surfaceContainerHigh.copy(alpha = 0.76f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(344.dp)
            .clip(heroShape)
            .border(1.dp, glassBorder, heroShape)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = state.heroContentDesc
            }
    ) {
        // 3D perspective road + minimalist scooter silhouette
        RoadScooterScene(
            hasRoute = state.hasRoute,
            isLive = state.isLive,
            turn = state.turn,
            lanePhase = lanePhase,
            modifier = Modifier.fillMaxSize()
        )

        // Top glassmorphic status + "Then" pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = glassBg,
                border = BorderStroke(1.dp, glassBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .alpha(dotAlpha)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = state.statusLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = when {
                            state.isLive -> colors.onSurface
                            state.isErrorStatus -> colors.error
                            else -> colors.onSurfaceVariant
                        }
                    )
                }
            }

            if (state.hasRoute && state.thenTurn != null) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = glassBg,
                    border = BorderStroke(1.dp, glassBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Then",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant
                        )
                        Spacer(Modifier.width(4.dp))
                        RutaIcon(
                            name = Icons.turnName(state.thenTurn),
                            tint = colors.onSurface,
                            size = 18.dp
                        )
                    }
                }
            }
        }

        // Center-top glassmorphic maneuver HUD (or idle prompt)
        Crossfade(
            targetState = state.hasRoute,
            animationSpec = if (animated) tween(200) else snap(),
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(top = 56.dp, start = 14.dp, end = 14.dp),
            label = "navGlassHud"
        ) { active ->
            if (active) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = glassCardBg,
                    border = BorderStroke(1.dp, glassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(58.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(tileBg),
                            contentAlignment = Alignment.Center
                        ) {
                            RutaIcon(
                                name = Icons.turnName(state.turn),
                                tint = tileFg,
                                size = 34.dp
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = state.distanceText.ifEmpty { "—" },
                                    style = MaterialTheme.typography.displayMedium,
                                    color = colors.onSurface
                                )
                                if (state.distanceUnit.isNotEmpty()) {
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = state.distanceUnit,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.onSurfaceVariant,
                                        modifier = Modifier.padding(bottom = 7.dp)
                                    )
                                }
                            }
                            if (state.road.isNotEmpty()) {
                                Text(
                                    text = state.road,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = glassCardBg,
                    border = BorderStroke(1.dp, glassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.secondaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            RutaIcon(
                                name = "navigation",
                                tint = colors.onSecondaryContainer,
                                size = 24.dp
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (state.endedLongRoute) "Route ended" else "No route yet",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.onSurface
                            )
                            Text(
                                text = "Open Google Maps to start",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Bottom glassmorphic telemetry dock (Arrival / Time / Distance left)
        if (state.hasRoute) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = colors.surface.copy(alpha = 0.80f),
                border = BorderStroke(1.dp, glassBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NavFact(
                        icon = "schedule",
                        value = state.arrivalText,
                        unit = state.arrivalUnit,
                        modifier = Modifier.weight(1f)
                    )
                    NavFact(
                        icon = "timer",
                        value = state.timeLeftText,
                        unit = state.timeLeftUnit,
                        modifier = Modifier.weight(1f)
                    )
                    NavFact(
                        icon = "route",
                        value = state.kmLeftText,
                        unit = state.kmLeftUnit,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun RoadScooterScene(
    hasRoute: Boolean,
    isLive: Boolean,
    turn: Int?,
    lanePhase: Float,
    modifier: Modifier = Modifier
) {
    val colors = LocalRutaColors.current
    val roadPath = remember { Path() }
    val routeRibbon = remember { Path() }
    val beamPath = remember { Path() }
    val bodyPath = remember { Path() }

    val turnDirection = when (turn) {
        NavTurn.LEFT, NavTurn.SLIGHT_LEFT, NavTurn.SHARP_LEFT,
        NavTurn.FORK_LEFT, NavTurn.KEEP_LEFT, NavTurn.RAMP_LEFT,
        NavTurn.ROUNDABOUT_LEFT, NavTurn.U_TURN_LEFT -> -1f
        NavTurn.RIGHT, NavTurn.SLIGHT_RIGHT, NavTurn.SHARP_RIGHT,
        NavTurn.FORK_RIGHT, NavTurn.KEEP_RIGHT, NavTurn.RAMP_RIGHT,
        NavTurn.ROUNDABOUT_RIGHT, NavTurn.U_TURN_RIGHT -> 1f
        else -> 0f
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val horizonY = h * 0.36f
        val cx = w * 0.5f

        // 1. Atmospheric backdrop + horizon glow
        drawRect(
            brush = Brush.verticalGradient(
                0.0f to colors.background,
                0.36f to colors.surfaceContainerHigh,
                1.0f to colors.surface
            )
        )
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(
                    colors.primary.copy(alpha = if (hasRoute) 0.22f else 0.08f),
                    Color.Transparent
                ),
                center = Offset(cx, horizonY),
                radius = w * 0.58f
            ),
            topLeft = Offset(cx - w * 0.58f, horizonY - h * 0.22f),
            size = Size(w * 1.16f, h * 0.44f)
        )

        // 2. 3D perspective road trapezoid
        val topHalfW = w * 0.08f
        val botHalfW = w * 0.46f
        roadPath.reset()
        roadPath.moveTo(cx - topHalfW, horizonY)
        roadPath.lineTo(cx + topHalfW, horizonY)
        roadPath.lineTo(cx + botHalfW, h)
        roadPath.lineTo(cx - botHalfW, h)
        roadPath.close()

        drawPath(
            path = roadPath,
            brush = Brush.verticalGradient(
                0.0f to colors.surfaceContainerHighest.copy(alpha = 0.72f),
                1.0f to colors.surfaceContainerHigh.copy(alpha = 0.96f),
                startY = horizonY,
                endY = h
            )
        )

        // Subtle perspective depth lines across road
        val gridSteps = 5
        for (i in 1..gridSteps) {
            val t = (i.toFloat() / gridSteps.toFloat())
            val y = horizonY + (h - horizonY) * (t * t)
            val half = topHalfW + (botHalfW - topHalfW) * (t * t)
            drawLine(
                color = colors.onSurface.copy(alpha = 0.06f),
                start = Offset(cx - half, y),
                end = Offset(cx + half, y),
                strokeWidth = 1.dp.toPx()
            )
        }

        // Glowing road edge rails
        val railColor = colors.primary.copy(alpha = if (hasRoute) 0.60f else 0.22f)
        drawLine(
            color = railColor,
            start = Offset(cx - topHalfW, horizonY),
            end = Offset(cx - botHalfW, h),
            strokeWidth = 2.dp.toPx()
        )
        drawLine(
            color = railColor,
            start = Offset(cx + topHalfW, horizonY),
            end = Offset(cx + botHalfW, h),
            strokeWidth = 2.dp.toPx()
        )

        // Perspective dashed center line
        val dashCount = 6
        for (i in 0 until dashCount) {
            val rawT0 = ((i + lanePhase) / dashCount.toFloat()) % 1f
            val rawT1 = ((i + 0.48f + lanePhase) / dashCount.toFloat())
            if (rawT1 <= 1f) {
                val y0 = horizonY + (h - horizonY) * (rawT0 * rawT0)
                val y1 = horizonY + (h - horizonY) * (rawT1 * rawT1)
                drawLine(
                    color = colors.onSurfaceVariant.copy(alpha = 0.28f * (0.3f + rawT0 * 0.7f)),
                    start = Offset(cx, y0),
                    end = Offset(cx, y1),
                    strokeWidth = (1.5f + rawT0 * 2.5f).dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }

        // 3. Active navigation route ribbon curving toward turn direction
        val scooterY = if (hasRoute) h * 0.64f else h * 0.70f
        if (hasRoute) {
            val targetX = cx + turnDirection * (w * 0.14f)
            routeRibbon.reset()
            routeRibbon.moveTo(cx, scooterY - 20.dp.toPx())
            routeRibbon.quadraticTo(
                cx,
                (scooterY + horizonY) * 0.5f,
                targetX,
                horizonY + 8.dp.toPx()
            )
            drawPath(
                path = routeRibbon,
                color = colors.primary.copy(alpha = if (isLive) 0.30f else 0.16f),
                style = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Round)
            )
            drawPath(
                path = routeRibbon,
                color = colors.primary.copy(alpha = if (isLive) 0.92f else 0.55f),
                style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
            )
        }

        // 4. Headlight cone on road
        beamPath.reset()
        beamPath.moveTo(cx - 10.dp.toPx(), scooterY - 12.dp.toPx())
        beamPath.lineTo(cx + 10.dp.toPx(), scooterY - 12.dp.toPx())
        beamPath.lineTo(cx + 42.dp.toPx(), horizonY + 26.dp.toPx())
        beamPath.lineTo(cx - 42.dp.toPx(), horizonY + 26.dp.toPx())
        beamPath.close()
        drawPath(
            path = beamPath,
            brush = Brush.verticalGradient(
                0.0f to Color.Transparent,
                1.0f to colors.primary.copy(alpha = if (hasRoute) 0.16f else 0.07f),
                startY = horizonY + 26.dp.toPx(),
                endY = scooterY - 12.dp.toPx()
            )
        )

        // 5. Minimalist 3D rear-perspective scooter silhouette
        val sScale = if (hasRoute) 0.95f else 1.08f
        val baseW = 48.dp.toPx() * sScale
        val baseH = 62.dp.toPx() * sScale

        // Ground shadow
        drawOval(
            color = Color.Black.copy(alpha = 0.42f),
            topLeft = Offset(cx - baseW * 0.65f, scooterY + baseH * 0.34f),
            size = Size(baseW * 1.3f, baseH * 0.24f)
        )

        // Rear tire
        drawRoundRect(
            color = Color(0xFF14171A),
            topLeft = Offset(cx - baseW * 0.17f, scooterY + baseH * 0.14f),
            size = Size(baseW * 0.34f, baseH * 0.30f),
            cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
        )

        // Sculpted rear fairing / body shell
        bodyPath.reset()
        bodyPath.moveTo(cx - baseW * 0.42f, scooterY + baseH * 0.12f)
        bodyPath.lineTo(cx - baseW * 0.34f, scooterY - baseH * 0.16f)
        bodyPath.lineTo(cx + baseW * 0.34f, scooterY - baseH * 0.16f)
        bodyPath.lineTo(cx + baseW * 0.42f, scooterY + baseH * 0.12f)
        bodyPath.quadraticTo(cx, scooterY + baseH * 0.24f, cx - baseW * 0.42f, scooterY + baseH * 0.12f)
        bodyPath.close()

        drawPath(
            path = bodyPath,
            brush = Brush.verticalGradient(
                0.0f to colors.onSurface.copy(alpha = 0.28f),
                1.0f to colors.surfaceContainerHighest
            )
        )
        drawPath(
            path = bodyPath,
            color = colors.onSurface.copy(alpha = 0.22f),
            style = Stroke(width = 1.dp.toPx())
        )

        // Seat & upper cowl
        drawRoundRect(
            color = Color(0xFF1D2228),
            topLeft = Offset(cx - baseW * 0.25f, scooterY - baseH * 0.30f),
            size = Size(baseW * 0.50f, baseH * 0.20f),
            cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
        )

        // Handlebar & mirrors
        val barY = scooterY - baseH * 0.38f
        drawLine(
            color = colors.onSurface.copy(alpha = 0.72f),
            start = Offset(cx - baseW * 0.48f, barY),
            end = Offset(cx + baseW * 0.48f, barY),
            strokeWidth = 3.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawOval(
            color = colors.surfaceContainerHighest,
            topLeft = Offset(cx - baseW * 0.58f, barY - 7.dp.toPx()),
            size = Size(10.dp.toPx(), 6.dp.toPx())
        )
        drawOval(
            color = colors.surfaceContainerHighest,
            topLeft = Offset(cx + baseW * 0.58f - 10.dp.toPx(), barY - 7.dp.toPx()),
            size = Size(10.dp.toPx(), 6.dp.toPx())
        )

        // Glowing LED tail-light bar
        val tailY = scooterY - baseH * 0.04f
        drawRoundRect(
            color = colors.error.copy(alpha = 0.38f),
            topLeft = Offset(cx - baseW * 0.28f, tailY - 4.dp.toPx()),
            size = Size(baseW * 0.56f, 10.dp.toPx()),
            cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
        )
        drawRoundRect(
            color = colors.error,
            topLeft = Offset(cx - baseW * 0.22f, tailY - 1.dp.toPx()),
            size = Size(baseW * 0.44f, 4.dp.toPx()),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        )
    }
}

@Composable
private fun NavFact(
    icon: String,
    value: String,
    unit: String?,
    modifier: Modifier = Modifier
) {
    val colors = LocalRutaColors.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        RutaIcon(
            name = icon,
            tint = colors.onSurfaceVariant,
            size = 18.dp
        )
        Spacer(Modifier.width(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface,
                maxLines = 1
            )
            if (!unit.isNullOrEmpty()) {
                Spacer(Modifier.width(3.dp))
                Text(
                    text = unit,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(bottom = 1.dp)
                )
            }
        }
    }
}

@Composable
private fun RangeVerdictChip(
    verdict: RangeVerdict,
    onClick: () -> Unit
) {
    val colors = LocalRutaColors.current
    val (bg, iconColor, textColor) = when (verdict.level) {
        RangeLevel.OK -> Triple(colors.surfaceContainerHigh, colors.primary, colors.onSurface)
        RangeLevel.TIGHT -> Triple(colors.tertiaryContainer, colors.onTertiaryContainer, colors.onTertiaryContainer)
        RangeLevel.SHORT -> Triple(colors.errorContainer, colors.onErrorContainer, colors.onErrorContainer)
    }
    val text = when (verdict.level) {
        RangeLevel.OK -> "${verdict.spareWholeKm} km spare"
        RangeLevel.TIGHT -> if (verdict.noSpare) "Tight · no spare" else "Tight · ${verdict.spareWholeKm} km spare"
        RangeLevel.SHORT -> "Short by ${verdict.shortWholeKm} km"
    }
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.CenterStart
    ) {
        Surface(
            shape = RoundedCornerShape(RutaRadius.chip),
            color = bg,
            border = BorderStroke(1.dp, colors.outlineVariant)
        ) {
            Row(
                modifier = Modifier
                    .height(32.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RutaIcon(
                    name = if (verdict.level == RangeLevel.SHORT) "battery_alert" else "battery_5_bar",
                    tint = iconColor,
                    size = 16.dp
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelLarge,
                    color = textColor
                )
            }
        }
    }
}
