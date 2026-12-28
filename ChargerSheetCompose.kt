package dev.codesurgen.ruta

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

data class ChargerSheetUiState(
    val filter: ChargerFilter = ChargerFilter.ALL,
    val loading: Boolean = false,
    val hasLocation: Boolean = true,
    val demoMode: Boolean = false,
    val currentSoc: Double? = null,
    val errorMessage: String? = null,
    val estimates: List<ChargerEstimate> = emptyList(),
    val nearestFast: ChargerEstimate? = null
)

@Composable
fun ChargerSheetUi(
    state: ChargerSheetUiState,
    onSelectFilter: (ChargerFilter) -> Unit,
    onNavigateTo: (ChargerStation) -> Unit,
    onSearchInMaps: () -> Unit,
    onRefresh: () -> Unit,
    onAllowLocation: () -> Unit
) {
    val colors = LocalRutaColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Filter chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (filter in ChargerFilter.entries) {
                val selected = filter == state.filter
                RutaChip(
                    label = filter.label,
                    icon = when (filter) {
                        ChargerFilter.ALL -> "ev_station"
                        ChargerFilter.VIDA -> "bolt"
                        ChargerFilter.ATHER -> "electric_moped"
                        ChargerFilter.COMMUNITY -> "group"
                    },
                    containerColor = if (selected) colors.primaryContainer else colors.surfaceContainerHigh,
                    contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
                    borderColor = if (selected) null else colors.outlineVariant,
                    onClick = { onSelectFilter(filter) }
                )
            }
        }

        if (!state.hasLocation && !state.demoMode) {
            RutaCard {
                Text(
                    "Location needed",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Allow Location so Ruta can find nearby chargers and estimate battery %, time, and distance.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                RutaPrimaryButton(
                    text = "Allow location",
                    icon = "location_on",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onAllowLocation
                )
            }
            return
        }

        if (state.loading) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = colors.primary,
                trackColor = colors.surfaceContainerHighest
            )
            Text(
                "Finding nearby chargers…",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }

        // Nearest fast charger quick card
        state.nearestFast?.let { fast ->
            RutaCard(
                containerColor = colors.primaryContainer,
                contentPadding = PaddingValues(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RutaIcon(
                        if (fast.station.isFast) "bolt" else "ev_station",
                        filled = true,
                        tint = colors.onPrimaryContainer
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (fast.station.isFast) "Nearest fast charger" else "Nearest charger",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onPrimaryContainer
                        )
                        Text(
                            fast.station.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        fast.station.network.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onPrimaryContainer
                    )
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ChargerMetric(
                        label = "Distance",
                        value = formatDistanceKm(fast.distanceKm),
                        color = colors.onPrimaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    ChargerMetric(
                        label = "Time",
                        value = "${fast.etaMinutes} min",
                        color = colors.onPrimaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    ChargerMetric(
                        label = "Battery",
                        value = formatBatterySummary(fast),
                        color = if (fast.reachable) colors.onPrimaryContainer else colors.error,
                        modifier = Modifier.weight(1.3f)
                    )
                }

                Spacer(Modifier.height(12.dp))

                RutaPrimaryButton(
                    text = if (fast.station.isFast) "Navigate to fast charger" else "Navigate",
                    icon = "navigation",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onNavigateTo(fast.station) }
                )
            }
        }

        if (!state.loading && state.errorMessage != null && state.estimates.isEmpty()) {
            RutaCard {
                Text(
                    "Couldn't load charger list",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    state.errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RutaTonalButton(
                        text = "Retry",
                        icon = "refresh",
                        modifier = Modifier.weight(1f),
                        onClick = onRefresh
                    )
                    RutaPrimaryButton(
                        text = "Search in Maps",
                        icon = "map",
                        modifier = Modifier.weight(1f),
                        onClick = onSearchInMaps
                    )
                }
            }
        } else if (!state.loading && state.estimates.isEmpty()) {
            RutaCard {
                Text(
                    "No ${state.filter.label.lowercase()} found nearby",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Try another filter or search directly in Google Maps.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                RutaPrimaryButton(
                    text = "Search in Maps",
                    icon = "map",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onSearchInMaps
                )
            }
        } else if (state.estimates.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                state.estimates.take(12).forEachIndexed { index, item ->
                    if (index > 0) {
                        HorizontalDivider(color = colors.outlineVariant)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 64.dp)
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    item.station.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (item.station.isFast) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "FAST",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.primary
                                    )
                                }
                            }
                            val meta = listOfNotNull(
                                item.station.network.label,
                                item.station.connectorSummary,
                                item.station.address
                            ).joinToString(" · ")
                            if (meta.isNotBlank()) {
                                Text(
                                    meta,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "${formatDistanceKm(item.distanceKm)} · ${item.etaMinutes} min · ${formatBatterySummary(item)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (item.reachable) colors.primary else colors.error,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        RutaTonalButton(
                            text = "Go",
                            icon = "navigation",
                            onClick = { onNavigateTo(item.station) }
                        )
                    }
                }
            }
            if (!state.demoMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RutaOutlinedButton(
                        text = "Refresh",
                        icon = "refresh",
                        modifier = Modifier.weight(1f),
                        onClick = onRefresh
                    )
                    RutaOutlinedButton(
                        text = "Open Maps",
                        icon = "map",
                        modifier = Modifier.weight(1f),
                        onClick = onSearchInMaps
                    )
                }
            }
        }
    }
}

@Composable
private fun ChargerMetric(
    label: String,
    value: String,
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = color.copy(alpha = 0.8f))
        Text(value, style = MaterialTheme.typography.titleSmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun formatDistanceKm(km: Double): String =
    if (km < 1.0) "${(km * 1000).roundToInt()} m" else "${Fmt.decimal(km)} km"

private fun formatBatterySummary(item: ChargerEstimate): String {
    val used = item.batteryUsedPercent.roundToInt().coerceAtLeast(1)
    val arrival = item.arrivalSocPercent
    return when {
        arrival == null -> "~$used% used"
        arrival < 0.0 -> "Short (~$used%)"
        else -> "~$used% · ${arrival.roundToInt()}% left"
    }
}
