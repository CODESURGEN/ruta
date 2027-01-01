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

        Crossfade(
            targetState = state.hasRoute,
            animationSpec = if (Motion.enabled()) tween(200) else snap(),
            label = "navHero"
        ) { active ->
            if (active) {
                CockpitActiveHero(state, callbacks.onExplainHero)
            } else {
                CockpitIdleHero(state.endedLongRoute, callbacks.onExplainHero)
            }
        }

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
private fun CockpitActiveHero(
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

    RutaCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = state.heroContentDesc
            },
        radius = RutaRadius.hero,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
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
            if (state.thenTurn != null) {
                Surface(
                    shape = RoundedCornerShape(RutaRadius.chip),
                    color = colors.surfaceContainerHigh,
                    border = BorderStroke(1.dp, colors.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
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
                            size = 16.dp
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .clip(RoundedCornerShape(RutaRadius.tile))
                    .background(tileBg)
                    .border(1.dp, colors.outlineVariant, RoundedCornerShape(RutaRadius.tile)),
                contentAlignment = Alignment.Center
            ) {
                RutaIcon(
                    name = Icons.turnName(state.turn),
                    tint = tileFg,
                    size = 46.dp
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = state.distanceText.ifEmpty { "—" },
                        style = MaterialTheme.typography.displayMedium,
                        color = colors.onSurface
                    )
                    if (state.distanceUnit.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = state.distanceUnit,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                }
                if (state.road.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = state.road,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        HorizontalDivider(color = colors.outlineVariant)
        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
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

@Composable
private fun CockpitIdleHero(
    endedLongRoute: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalRutaColors.current
    RutaCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = if (endedLongRoute) "Route ended. Open Google Maps to start." else "No route yet. Open Google Maps to start."
            },
        radius = RutaRadius.hero,
        onClick = onClick
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(RutaRadius.tile))
                    .background(colors.surfaceContainerHigh)
                    .border(1.dp, colors.outlineVariant, RoundedCornerShape(RutaRadius.tile)),
                contentAlignment = Alignment.Center
            ) {
                RutaIcon(
                    name = "navigation",
                    tint = colors.onSurfaceVariant,
                    size = 28.dp
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = if (endedLongRoute) "Route ended" else "No route yet",
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurface
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Open Google Maps to start",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }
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
