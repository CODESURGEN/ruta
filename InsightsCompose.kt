package dev.codesurgen.ruta

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

data class ChargeSessionRowUi(
    val session: ChargeSession,
    val live: Boolean,
    val title: String,
    val supporting: String,
    val rateText: String?,
    val contentDesc: String
)

data class RideSavingsRowUi(
    val rideId: Long,
    val title: String,
    val subtitle: String,
    val savedText: String
)

data class InsightsUiState(
    val selectedRangeIndex: Int = 1,
    val periodPhrase: String = "this week",
    val loading: Boolean = true,
    val empty: Boolean = false,
    val canConnect: Boolean = false,
    val sumDistanceVal: String = Amounts.NONE,
    val sumDistanceUnit: String? = "km",
    val sumRidesVal: String = Amounts.NONE,
    val sumChargesVal: String = Amounts.NONE,
    val sumEfficiencyVal: String = Amounts.NONE,
    val sumEfficiencyUnit: String? = "km/%",
    val sumEfficiencyNote: String? = null,
    val batteryVal: String = Amounts.NONE,
    val batteryUnit: String? = "%",
    val ridingTimeText: String = Amounts.NONE,
    val ridingTopText: String = Amounts.NONE,
    val ridingTopUnit: String? = "km/h",
    val rangeVal: String = Amounts.NONE,
    val rangeUnit: String? = "km",
    val rangeNote: String? = null,
    val showTemperature: Boolean = true,
    val tempVal: String = Amounts.NONE,
    val tempUnit: String? = "°C",
    val showHealth: Boolean = true,
    val healthVal: String = Amounts.NONE,
    val healthUnit: String? = "%",
    val showBalance: Boolean = true,
    val balanceVal: String = Amounts.NONE,
    val balanceUnit: String? = "%",
    val sessionCountText: String = "0",
    val sessionAddedVal: String = "0",
    val sessionAddedUnit: String = "%",
    val sessions: List<ChargeSessionRowUi> = emptyList(),
    val showSessionsToggle: Boolean = false,
    val allSessions: Boolean = false,
    val dataVersion: Int = 0,
    val savingsSummary: String = "",
    val rideSavings: List<RideSavingsRowUi> = emptyList()
)

class InsightsCallbacks(
    val onSelectRange: (Int) -> Unit,
    val onConnect: () -> Unit,
    val onExplainDistance: () -> Unit,
    val onExplainRides: () -> Unit,
    val onExplainEfficiency: () -> Unit,
    val onExplainCharges: () -> Unit,
    val onExplainBattery: () -> Unit,
    val onExplainDistanceChart: () -> Unit,
    val onExplainRange: () -> Unit,
    val onExplainTemperature: () -> Unit,
    val onExplainHealth: () -> Unit,
    val onExplainBalance: () -> Unit,
    val onExplainSession: (ChargeSession, Boolean) -> Unit,
    val onToggleAllSessions: () -> Unit,
    val onOpenSavingsSettings: () -> Unit,
    val onOpenRide: (Long) -> Unit
)

@Composable
fun InsightsScreenUi(
    state: InsightsUiState,
    callbacks: InsightsCallbacks,
    batteryChart: LineChart,
    distanceChart: BarChart,
    rangeChart: LineChart,
    temperatureChart: LineChart,
    healthChart: LineChart,
    balanceChart: LineChart,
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
        Text(
            text = "Insights",
            style = MaterialTheme.typography.headlineLarge,
            color = colors.onSurface,
            modifier = Modifier.padding(bottom = 12.dp)
        )

        RutaSegmentedControl(
            options = listOf("24h", "7d", "30d"),
            selectedIndex = state.selectedRangeIndex,
            onSelect = callbacks.onSelectRange
        )

        Spacer(Modifier.height(RutaSpacing.cardGap))

        if (state.empty) {
            RutaCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    RutaIcon(
                        name = "insights",
                        tint = colors.onSurfaceVariant,
                        size = 40.dp
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Nothing recorded in ${state.periodPhrase}",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface
                    )
                    if (state.canConnect) {
                        Spacer(Modifier.height(16.dp))
                        RutaTonalButton(
                            text = "Connect",
                            onClick = callbacks.onConnect,
                            icon = "electric_moped"
                        )
                    }
                }
            }
            return@Column
        }

        // Unified 4-column precision summary card
        RutaCard(
            radius = RutaRadius.tile,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SummaryCell(
                    label = "Distance",
                    value = state.sumDistanceVal,
                    unit = state.sumDistanceUnit,
                    note = null,
                    onClick = callbacks.onExplainDistance,
                    modifier = Modifier.weight(1f)
                )
                Box(Modifier.width(1.dp).height(32.dp).background(colors.outlineVariant))
                SummaryCell(
                    label = "Rides",
                    value = state.sumRidesVal,
                    unit = null,
                    note = null,
                    onClick = callbacks.onExplainRides,
                    modifier = Modifier.weight(1f)
                )
                Box(Modifier.width(1.dp).height(32.dp).background(colors.outlineVariant))
                SummaryCell(
                    label = "Efficiency",
                    value = state.sumEfficiencyVal,
                    unit = state.sumEfficiencyUnit,
                    note = state.sumEfficiencyNote,
                    onClick = callbacks.onExplainEfficiency,
                    modifier = Modifier.weight(1f)
                )
                Box(Modifier.width(1.dp).height(32.dp).background(colors.outlineVariant))
                SummaryCell(
                    label = "Charges",
                    value = state.sumChargesVal,
                    unit = null,
                    note = null,
                    onClick = callbacks.onExplainCharges,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(Modifier.height(RutaSpacing.cardGap))

        if (state.savingsSummary.isNotBlank()) {
            RutaListGroup {
                RutaListRow(
                    headline = "Estimated fuel savings",
                    supporting = state.savingsSummary,
                    icon = "bolt",
                    trailing = {
                        RutaTonalButton(
                            text = "Rates",
                            onClick = callbacks.onOpenSavingsSettings
                        )
                    },
                    onClick = callbacks.onOpenSavingsSettings
                )
            }
            Spacer(Modifier.height(RutaSpacing.cardGap))
        }

        // 1. Battery hero
        InsightsChartCard(
            title = "Battery",
            caption = state.periodPhrase,
            value = state.batteryVal,
            unit = state.batteryUnit,
            note = null,
            chart = batteryChart,
            chartHeightDp = 240,
            dataVersion = state.dataVersion,
            hero = true,
            onClick = callbacks.onExplainBattery
        )

        Spacer(Modifier.height(RutaSpacing.cardGap))

        // 2. Distance
        InsightsChartCard(
            title = "Distance",
            caption = state.periodPhrase,
            value = state.sumDistanceVal,
            unit = state.sumDistanceUnit,
            note = null,
            trailingSummary = "${state.ridingTimeText} · ${state.ridingTopText} ${state.ridingTopUnit.orEmpty()}".trim(),
            chart = distanceChart,
            chartHeightDp = 160,
            dataVersion = state.dataVersion,
            onClick = callbacks.onExplainDistanceChart
        )

        Spacer(Modifier.height(RutaSpacing.cardGap))

        // 3. Range trend
        InsightsChartCard(
            title = "Range",
            caption = state.periodPhrase,
            value = state.rangeVal,
            unit = state.rangeUnit,
            note = state.rangeNote,
            chart = rangeChart,
            chartHeightDp = 180,
            dataVersion = state.dataVersion,
            onClick = callbacks.onExplainRange
        )

        if (state.showTemperature) {
            Spacer(Modifier.height(RutaSpacing.cardGap))
            InsightsChartCard(
                title = "Temperature",
                caption = state.periodPhrase,
                value = state.tempVal,
                unit = state.tempUnit,
                note = null,
                chart = temperatureChart,
                chartHeightDp = 180,
                dataVersion = state.dataVersion,
                onClick = callbacks.onExplainTemperature
            )
        }

        if (state.showHealth) {
            Spacer(Modifier.height(RutaSpacing.cardGap))
            InsightsChartCard(
                title = "Health",
                caption = state.periodPhrase,
                value = state.healthVal,
                unit = state.healthUnit,
                note = null,
                chart = healthChart,
                chartHeightDp = 140,
                dataVersion = state.dataVersion,
                onClick = callbacks.onExplainHealth
            )
        }

        if (state.showBalance) {
            Spacer(Modifier.height(RutaSpacing.cardGap))
            InsightsChartCard(
                title = "Balance",
                caption = state.periodPhrase,
                value = state.balanceVal,
                unit = state.balanceUnit,
                note = null,
                chart = balanceChart,
                chartHeightDp = 140,
                dataVersion = state.dataVersion,
                onClick = callbacks.onExplainBalance
            )
        }

        Spacer(Modifier.height(RutaSpacing.sectionGap))

        // Charging sessions
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Charging",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface
            )
            if (state.sessions.isNotEmpty()) {
                Text(
                    text = "${state.sessionCountText} · +${state.sessionAddedVal}${state.sessionAddedUnit}",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        RutaListGroup {
            if (state.sessions.isEmpty()) {
                RutaListRow(
                    headline = "No sessions",
                    icon = "ev_station"
                )
            } else {
                state.sessions.forEachIndexed { idx, row ->
                    if (idx > 0) HorizontalDivider(color = colors.outlineVariant)
                    RutaListRow(
                        headline = row.title,
                        supporting = row.supporting,
                        icon = if (row.live) "bolt" else "ev_station",
                        iconContainerColor = if (row.live) colors.tertiaryContainer else colors.secondaryContainer,
                        iconTint = if (row.live) colors.onTertiaryContainer else colors.onSecondaryContainer,
                        trailing = row.rateText?.let { rate ->
                            {
                                Text(
                                    text = rate,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.onSurfaceVariant
                                )
                            }
                        },
                        onClick = { callbacks.onExplainSession(row.session, row.live) },
                        modifier = Modifier.semantics {
                            contentDescription = row.contentDesc
                        }
                    )
                }
            }
        }

        if (state.showSessionsToggle) {
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                RutaTextButton(
                    text = if (state.allSessions) "Show less" else "Show all",
                    onClick = callbacks.onToggleAllSessions
                )
            }
        }

        if (state.rideSavings.isNotEmpty()) {
            Spacer(Modifier.height(RutaSpacing.sectionGap))
            RutaSectionHeader(title = "Ride savings") {
                RutaTextButton("Rates", onClick = callbacks.onOpenSavingsSettings)
            }
            RutaListGroup {
                state.rideSavings.forEachIndexed { idx, row ->
                    if (idx > 0) HorizontalDivider(color = colors.outlineVariant)
                    RutaListRow(
                        headline = row.title,
                        supporting = row.subtitle,
                        icon = "route",
                        trailing = {
                            Text(
                                text = row.savedText,
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.primary
                            )
                        },
                        onClick = { callbacks.onOpenRide(row.rideId) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryCell(
    label: String,
    value: String,
    unit: String?,
    note: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalRutaColors.current
    Column(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(RutaRadius.tile))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurface,
                maxLines = 1
            )
            if (!unit.isNullOrEmpty() && value != Amounts.NONE) {
                Spacer(Modifier.width(2.dp))
                Text(
                    text = unit,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
            }
        }
        if (!note.isNullOrEmpty() && value != Amounts.NONE) {
            Text(
                text = note,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun InsightsChartCard(
    title: String,
    caption: String,
    value: String,
    unit: String?,
    note: String?,
    chart: TimeChart,
    chartHeightDp: Int,
    dataVersion: Int,
    trailingSummary: String? = null,
    hero: Boolean = false,
    onClick: () -> Unit
) {
    val colors = LocalRutaColors.current
    val themeKey = RutaThemeState.brand to RutaThemeState.mode
    RutaCard(
        modifier = Modifier.fillMaxWidth(),
        radius = if (hero) RutaRadius.hero else RutaRadius.card,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface
                )
                Text(
                    text = caption,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = value,
                        style = if (hero) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
                        color = colors.onSurface
                    )
                    if (!unit.isNullOrEmpty() && value != Amounts.NONE) {
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = unit,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }
                    if (!note.isNullOrEmpty() && value != Amounts.NONE) {
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = note,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }
                }
                if (!trailingSummary.isNullOrEmpty()) {
                    Text(
                        text = trailingSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        RutaAndroidView(
            factory = { chart },
            update = {
                @Suppress("UNUSED_VARIABLE")
                val v = dataVersion
                @Suppress("UNUSED_VARIABLE")
                val t = themeKey
                it.invalidate()
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeightDp.dp)
        )
    }
}
