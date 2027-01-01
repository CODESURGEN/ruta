package dev.codesurgen.ruta

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp

data class ScooterRowUi(
    val scooter: SavedScooter,
    val title: String,
    val subtitle: String,
    val brandSpec: BrandThemeSpec,
    val isActive: Boolean,
    val isConnected: Boolean,
    val isConnecting: Boolean,
    val usable: Boolean
)

data class MoreFeatureUi(
    val feature: Feature,
    val label: String,
    val icon: String,
    val checked: Boolean,
    val visible: Boolean,
    val subtitle: String? = null
)

data class MorePermissionUi(
    val permission: AppPermission,
    val title: String,
    val icon: String,
    val supporting: String,
    val isError: Boolean,
    val actionLabel: String?
)

data class MoreUiState(
    val scooters: List<ScooterRowUi> = emptyList(),
    val features: List<MoreFeatureUi> = emptyList(),
    val iconVariantLabel: String = "Ruta Lime",
    val themeModeIndex: Int = 0,
    val showAlertAccessRow: Boolean = false,
    val alertAccessButton: String = "Allow",
    val rangeAlert: Boolean = false,
    val chargeAlert: Boolean = false,
    val stoppedAlert: Boolean = false,
    val stoppedAlertSubtitle: String = "Before 80 %",
    val parkingAlert: Boolean = false,
    val messageAlert: Boolean = false,
    val showMessageAlert: Boolean = false,
    val chargeTargetIndex: Int = 0,
    val chargeTargetEnabled: Boolean = false,
    val permissionsMissingCount: Int = 0,
    val permissionsExpanded: Boolean = false,
    val permissions: List<MorePermissionUi> = emptyList(),
    val experimentalOn: Boolean = false,
    val iqubeClock: Boolean = false,
    val versionText: String = "1.1.0",
    val hasSourceRepo: Boolean = false,
    val sourceLabel: String = "",
    val notAffiliatedLines: List<String> = emptyList(),
    val sosSubtitle: String = "Add emergency contacts",
    val crashDetectionEnabled: Boolean = false,
    val theftWatchEnabled: Boolean = false,
    val geofenceSubtitle: String = "No active zones",
    val serviceSubtitle: String = "2 reminders active",
    val savingsSubtitle: String = "₹8/kWh · Petrol ₹102/L"
)

class MoreCallbacks(
    val onScooterClick: (SavedScooter) -> Unit,
    val onAddScooter: () -> Unit,
    val onTransferScooter: () -> Unit,
    val onToggleFeature: (Feature, Boolean) -> Unit,
    val onOpenIconPicker: () -> Unit,
    val onSelectThemeMode: (Int) -> Unit,
    val onAllowAlerts: () -> Unit,
    val onToggleAlert: (AlertKind, Boolean) -> Unit,
    val onSelectChargeTarget: (Int) -> Unit,
    val onTogglePermissions: () -> Unit,
    val onRequestPermission: (AppPermission) -> Unit,
    val onToggleExperimental: (Boolean) -> Unit,
    val onToggleIqubeClock: (Boolean) -> Unit,
    val onExportCsv: () -> Unit,
    val onOpenDiagnostics: () -> Unit,
    val onOpenSource: () -> Unit,
    val onOpenLicences: () -> Unit,
    val onOpenSos: () -> Unit,
    val onTriggerSos: () -> Unit,
    val onToggleCrashDetection: (Boolean) -> Unit,
    val onToggleTheftWatch: (Boolean) -> Unit,
    val onOpenOfficialApp: () -> Unit,
    val onOpenGeofences: () -> Unit,
    val onOpenServiceReminders: () -> Unit,
    val onOpenSavings: () -> Unit
)

@Composable
fun MoreScreenUi(
    state: MoreUiState,
    callbacks: MoreCallbacks,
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
            text = "More",
            style = MaterialTheme.typography.headlineLarge,
            color = colors.onSurface,
            modifier = Modifier.padding(bottom = 12.dp)
        )

        // Scooters (My scooters)
        RutaSectionHeader(title = "My scooters")
        RutaListGroup {
            state.scooters.forEach { row ->
                RutaListRow(
                    headline = row.title,
                    supporting = row.subtitle,
                    leadingContent = {
                        BrandLogoBadge(spec = row.brandSpec, size = 40.dp)
                    },
                    trailing = {
                        when {
                            row.isConnecting -> CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = colors.primary
                            )
                            row.isConnected -> RutaIcon(
                                name = "check_circle",
                                filled = true,
                                tint = colors.primary,
                                size = 22.dp
                            )
                            row.isActive -> RutaIcon(
                                name = "check",
                                tint = colors.onSurfaceVariant,
                                size = 20.dp
                            )
                        }
                    },
                    enabled = true,
                    onClick = { callbacks.onScooterClick(row.scooter) },
                    modifier = Modifier.alpha(if (row.usable) 1f else 0.55f)
                )
                HorizontalDivider(color = colors.outlineVariant)
            }
            RutaListRow(
                headline = "Add scooter",
                icon = "add",
                trailing = { RutaIcon("chevron_right", tint = colors.onSurfaceVariant) },
                onClick = callbacks.onAddScooter
            )
            HorizontalDivider(color = colors.outlineVariant)
            RutaListRow(
                headline = "Export or import",
                supporting = "Transfer connection JSON",
                icon = "share",
                trailing = { RutaIcon("chevron_right", tint = colors.onSurfaceVariant) },
                onClick = callbacks.onTransferScooter
            )
        }

        // Riding / Features
        val visibleFeatures = state.features.filter { it.visible }
        if (visibleFeatures.isNotEmpty()) {
            Spacer(Modifier.height(RutaSpacing.sectionGap))
            RutaSectionHeader(title = "Riding")
            RutaListGroup {
                visibleFeatures.forEachIndexed { idx, feat ->
                    if (idx > 0) HorizontalDivider(color = colors.outlineVariant)
                    RutaSwitchRow(
                        headline = feat.label,
                        supporting = feat.subtitle,
                        icon = feat.icon,
                        checked = feat.checked,
                        onCheckedChange = { callbacks.onToggleFeature(feat.feature, it) }
                    )
                }
            }
        }

        // Appearance (App icon + Light/Dark/System)
        Spacer(Modifier.height(RutaSpacing.sectionGap))
        RutaSectionHeader(title = "Appearance")
        RutaListGroup {
            RutaListRow(
                headline = "App icon",
                supporting = state.iconVariantLabel,
                icon = "electric_moped",
                trailing = { RutaIcon("chevron_right", tint = colors.onSurfaceVariant) },
                onClick = callbacks.onOpenIconPicker
            )
            HorizontalDivider(color = colors.outlineVariant)
            Column(modifier = Modifier.padding(horizontal = RutaSpacing.l, vertical = RutaSpacing.m)) {
                Text(
                    text = "Theme",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface
                )
                Spacer(Modifier.height(8.dp))
                RutaSegmentedControl(
                    options = listOf("Dark", "Light", "System"),
                    selectedIndex = state.themeModeIndex,
                    onSelect = callbacks.onSelectThemeMode
                )
            }
        }

        // Alerts
        Spacer(Modifier.height(RutaSpacing.sectionGap))
        RutaSectionHeader(title = "Alerts")
        RutaListGroup {
            if (state.showAlertAccessRow) {
                RutaListRow(
                    headline = "Notifications off",
                    icon = "notifications",
                    trailing = {
                        RutaTonalButton(
                            text = state.alertAccessButton,
                            onClick = callbacks.onAllowAlerts
                        )
                    },
                    onClick = callbacks.onAllowAlerts
                )
                HorizontalDivider(color = colors.outlineVariant)
            }
            RutaSwitchRow(
                headline = "Range warning",
                supporting = "While navigating",
                icon = "battery_alert",
                checked = state.rangeAlert,
                onCheckedChange = { callbacks.onToggleAlert(AlertKind.RANGE, it) }
            )
            HorizontalDivider(color = colors.outlineVariant)
            RutaSwitchRow(
                headline = "Charge alert",
                supporting = "Notify at",
                icon = "battery_charging_full",
                checked = state.chargeAlert,
                onCheckedChange = { callbacks.onToggleAlert(AlertKind.CHARGE_TARGET, it) }
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RutaSpacing.l, vertical = RutaSpacing.s)
            ) {
                RutaSegmentedControl(
                    options = Alerts.TARGETS.map { "$it %" },
                    selectedIndex = state.chargeTargetIndex,
                    onSelect = callbacks.onSelectChargeTarget,
                    enabled = state.chargeTargetEnabled
                )
            }
            HorizontalDivider(color = colors.outlineVariant)
            RutaSwitchRow(
                headline = "Charging stopped",
                supporting = state.stoppedAlertSubtitle,
                icon = "ev_station",
                checked = state.stoppedAlert,
                onCheckedChange = { callbacks.onToggleAlert(AlertKind.CHARGE_STOPPED, it) }
            )
            HorizontalDivider(color = colors.outlineVariant)
            RutaSwitchRow(
                headline = "Remember where I park",
                icon = "pin_drop",
                checked = state.parkingAlert,
                onCheckedChange = { callbacks.onToggleAlert(AlertKind.PARKING, it) }
            )
            if (state.showMessageAlert) {
                HorizontalDivider(color = colors.outlineVariant)
                RutaSwitchRow(
                    headline = "Show who messaged",
                    supporting = "On the scooter display",
                    icon = "chat",
                    checked = state.messageAlert,
                    onCheckedChange = { callbacks.onToggleAlert(AlertKind.MESSAGE_SENDER, it) }
                )
            }
        }

        // Safety & security (SOS, Fall detection, Immobilisation watch, Geo-fencing)
        Spacer(Modifier.height(RutaSpacing.sectionGap))
        RutaSectionHeader(title = "Safety & security")
        RutaListGroup {
            RutaListRow(
                headline = "SOS emergency",
                supporting = state.sosSubtitle,
                icon = "warning",
                iconContainerColor = colors.errorContainer,
                iconTint = colors.onErrorContainer,
                trailing = {
                    RutaTonalButton(
                        text = "Send SOS",
                        onClick = callbacks.onTriggerSos
                    )
                },
                onClick = callbacks.onOpenSos
            )
            HorizontalDivider(color = colors.outlineVariant)
            RutaSwitchRow(
                headline = "Fall & crash detection",
                supporting = "15 s countdown before SOS while riding",
                icon = "shield",
                checked = state.crashDetectionEnabled,
                onCheckedChange = callbacks.onToggleCrashDetection
            )
            HorizontalDivider(color = colors.outlineVariant)
            RutaSwitchRow(
                headline = "Immobilisation watch",
                supporting = "Alert if parked scooter state changes",
                icon = "lock",
                checked = state.theftWatchEnabled,
                onCheckedChange = callbacks.onToggleTheftWatch
            )
            HorizontalDivider(color = colors.outlineVariant)
            RutaListRow(
                headline = "Remote immobilisation",
                supporting = "Open official scooter app",
                icon = "electric_moped",
                trailing = { RutaIcon("chevron_right", tint = colors.onSurfaceVariant) },
                onClick = callbacks.onOpenOfficialApp
            )
            HorizontalDivider(color = colors.outlineVariant)
            RutaListRow(
                headline = "Geo-fencing",
                supporting = state.geofenceSubtitle,
                icon = "pin_drop",
                trailing = { RutaIcon("chevron_right", tint = colors.onSurfaceVariant) },
                onClick = callbacks.onOpenGeofences
            )
        }

        // Maintenance & savings
        Spacer(Modifier.height(RutaSpacing.sectionGap))
        RutaSectionHeader(title = "Maintenance & savings")
        RutaListGroup {
            RutaListRow(
                headline = "Service reminders",
                supporting = state.serviceSubtitle,
                icon = "tune",
                trailing = { RutaIcon("chevron_right", tint = colors.onSurfaceVariant) },
                onClick = callbacks.onOpenServiceReminders
            )
            HorizontalDivider(color = colors.outlineVariant)
            RutaListRow(
                headline = "Electricity & fuel savings",
                supporting = state.savingsSubtitle,
                icon = "bolt",
                trailing = { RutaIcon("chevron_right", tint = colors.onSurfaceVariant) },
                onClick = callbacks.onOpenSavings
            )
        }

        // Permissions
        Spacer(Modifier.height(RutaSpacing.sectionGap))
        RutaSectionHeader(title = "Permissions")
        RutaListGroup {
            val expanded = state.permissionsExpanded || state.permissionsMissingCount > 0
            RutaListRow(
                headline = if (state.permissionsMissingCount == 0) "All permissions" else "Permissions",
                supporting = if (state.permissionsMissingCount == 0) "Granted" else "${state.permissionsMissingCount} need attention",
                supportingColor = if (state.permissionsMissingCount == 0) colors.onSurfaceVariant else colors.error,
                icon = "shield",
                trailing = {
                    RutaIcon(
                        name = if (expanded) "expand_less" else "expand_more",
                        contentDescription = if (expanded) "Hide permissions" else "Show permissions",
                        tint = colors.onSurfaceVariant
                    )
                },
                onClick = callbacks.onTogglePermissions
            )
            if (expanded) {
                state.permissions.forEach { perm ->
                    HorizontalDivider(color = colors.outlineVariant)
                    RutaListRow(
                        headline = perm.title,
                        supporting = perm.supporting,
                        supportingColor = if (perm.isError) colors.error else colors.onSurfaceVariant,
                        icon = perm.icon,
                        trailing = if (perm.actionLabel != null) {
                            {
                                RutaTonalButton(
                                    text = perm.actionLabel,
                                    onClick = { callbacks.onRequestPermission(perm.permission) }
                                )
                            }
                        } else {
                            {
                                RutaIcon("check_circle", filled = true, tint = colors.primary, size = 20.dp)
                            }
                        },
                        onClick = if (perm.actionLabel != null) {
                            { callbacks.onRequestPermission(perm.permission) }
                        } else null
                    )
                }
            }
        }

        // Experimental
        Spacer(Modifier.height(RutaSpacing.sectionGap))
        RutaSectionHeader(title = "Experimental")
        RutaListGroup {
            RutaSwitchRow(
                headline = "TVS iQube support",
                supporting = "Experimental preview",
                icon = "electric_moped",
                checked = state.experimentalOn,
                onCheckedChange = callbacks.onToggleExperimental
            )
            if (state.experimentalOn) {
                HorizontalDivider(color = colors.outlineVariant)
                RutaSwitchRow(
                    headline = "Scooter clock",
                    supporting = "iQube · only if it needs it to send data",
                    icon = "schedule",
                    checked = state.iqubeClock,
                    onCheckedChange = callbacks.onToggleIqubeClock
                )
            }
        }

        // Data
        Spacer(Modifier.height(RutaSpacing.sectionGap))
        RutaSectionHeader(title = "Data")
        RutaListGroup {
            RutaListRow(
                headline = "Export CSV",
                icon = "download",
                onClick = callbacks.onExportCsv
            )
            HorizontalDivider(color = colors.outlineVariant)
            RutaListRow(
                headline = "Diagnostics",
                icon = "bug_report",
                trailing = { RutaIcon("chevron_right", tint = colors.onSurfaceVariant) },
                onClick = callbacks.onOpenDiagnostics
            )
        }

        // About
        Spacer(Modifier.height(RutaSpacing.sectionGap))
        RutaSectionHeader(title = "About")
        RutaListGroup {
            RutaListRow(
                headline = "Ruta",
                supporting = state.versionText,
                leadingContent = {
                    RutaBrandMark(size = 40.dp)
                }
            )
            if (state.hasSourceRepo) {
                HorizontalDivider(color = colors.outlineVariant)
                RutaListRow(
                    headline = "Open source",
                    supporting = state.sourceLabel,
                    icon = "link",
                    onClick = callbacks.onOpenSource
                )
            }
            HorizontalDivider(color = colors.outlineVariant)
            RutaListRow(
                headline = "Licences",
                icon = "info",
                trailing = { RutaIcon("chevron_right", tint = colors.onSurfaceVariant) },
                onClick = callbacks.onOpenLicences
            )
        }

        if (state.notAffiliatedLines.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = state.notAffiliatedLines.joinToString("\n"),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = RutaSpacing.l)
            )
        }
    }
}
